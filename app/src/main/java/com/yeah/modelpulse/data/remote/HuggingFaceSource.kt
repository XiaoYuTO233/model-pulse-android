package com.yeah.modelpulse.data.remote

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.yeah.modelpulse.data.resolve.DatePrecision
import com.yeah.modelpulse.data.resolve.Modality
import com.yeah.modelpulse.data.resolve.RawObservation
import com.yeah.modelpulse.data.resolve.SourceId
import java.io.IOException
import java.io.Reader
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Hugging Face 官方组织接口数据源（开源权重补盲）。
 * - 使用 Semaphore(4) 并发限流拉取各官方组织最新仓库；
 * - 优先使用 HF tags（base_model:quantized/finetune/adapter/merge）过滤衍生仓库，再用正则兜底；
 * - 支持 hf-mirror.com 国内镜像切换。
 */
class HuggingFaceSource(
    private val client: OkHttpClient,
    private val organizations: List<String> = DEFAULT_ORGS,
    private val directBaseUrl: String = DEFAULT_BASE_URL,
    private val mirrorBaseUrl: String = MIRROR_BASE_URL,
    private val limitPerOrg: Int = 20,
) : ModelFeedSource {

    override val id: String = SourceId.HF
    override val displayName: String = "Hugging Face"

    override suspend fun fetch(context: FeedFetchContext): FeedFetchResult = withContext(Dispatchers.IO) {
        val base = (if (context.useMirror) mirrorBaseUrl else directBaseUrl).trimEnd('/')
        val semaphore = Semaphore(MAX_CONCURRENCY)
        var succeededOrgs = 0
        var lastError: Throwable? = null

        val allObs = supervisorScope {
            organizations.map { org ->
                async {
                    semaphore.withPermit {
                        runCatching {
                            val rawUrl = "$base/api/models?author=$org&sort=createdAt&direction=-1&limit=$limitPerOrg"
                            val url = applyProxyPrefix(rawUrl, context.customProxyPrefix)
                            val req = Request.Builder()
                                .url(url)
                                .header("Accept", "application/json")
                                .build()
                            client.newCall(req).execute().use { resp ->
                                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} ($org)")
                                resp.body.charStream().use { parseArrayStream(it, org, context.nowMs) }
                            }
                        }
                    }
                }
            }.awaitAll()
        }.flatMap { result ->
            result.fold(
                onSuccess = {
                    succeededOrgs++
                    it
                },
                onFailure = {
                    lastError = it
                    emptyList()
                },
            )
        }

        if (succeededOrgs == 0 && organizations.isNotEmpty()) {
            throw lastError ?: IOException("All HF org requests failed")
        }

        FeedFetchResult.Success(observations = allObs)
    }

    internal fun parseArrayStream(reader: Reader, authorOrg: String, nowMs: Long): List<RawObservation> {
        val out = mutableListOf<RawObservation>()
        JsonReader(reader).use { jr ->
            jr.strictness = Strictness.LENIENT
            if (jr.peek() != JsonToken.BEGIN_ARRAY) {
                jr.skipValue()
                return emptyList()
            }
            jr.beginArray()
            while (jr.hasNext()) {
                parseModelObject(jr, authorOrg, nowMs)?.let(out::add)
            }
            jr.endArray()
        }
        return out
    }

    private fun parseModelObject(jr: JsonReader, authorOrg: String, nowMs: Long): RawObservation? {
        var repoId: String? = null
        var createdAt: String? = null
        var pipelineTag: String? = null
        var isPrivate = false
        val tags = mutableSetOf<String>()

        jr.beginObject()
        while (jr.hasNext()) {
            when (jr.nextName()) {
                "id", "modelId" -> {
                    val v = jr.nextStringOrNull()
                    if (repoId == null && !v.isNullOrBlank()) repoId = v
                }
                "createdAt" -> createdAt = jr.nextStringOrNull()
                "pipeline_tag" -> pipelineTag = jr.nextStringOrNull()?.lowercase()
                "private" -> isPrivate = jr.nextBooleanOrNull() == true
                "tags" -> jr.readStringArray(tags)
                else -> jr.skipValue()
            }
        }
        jr.endObject()

        val id = repoId?.takeIf(String::isNotBlank) ?: return null
        if (isPrivate) return null

        // 过滤非生成/基础模型 pipeline（保留未标注 pipeline_tag 的新仓库，避免误杀刚上传的模型）
        if (pipelineTag != null && pipelineTag !in ALLOWED_PIPELINE_TAGS) return null

        // 优先用 HF 结构化 tags 过滤量化/微调/适配器/融合衍生仓库
        if (tags.any { tag -> DERIVATIVE_TAG_PREFIXES.any { prefix -> tag.startsWith(prefix) } }) {
            return null
        }

        // 正则兜底过滤量化与格式衍生后缀
        val repoName = id.substringAfter('/')
        if (DERIVATIVE_NAME_REGEX.containsMatchIn(repoName)) return null

        val weightsReleasedAt = parseIsoInstantMs(createdAt)
        val modality = when (pipelineTag) {
            "text-to-image", "image-to-image" -> Modality.IMAGE
            "text-to-video", "image-to-video" -> Modality.VIDEO
            "text-to-speech", "automatic-speech-recognition", "text-to-audio" -> Modality.AUDIO
            "feature-extraction" -> Modality.EMBEDDING
            "image-text-to-text", "any-to-any", "audio-text-to-text" -> Modality.MULTIMODAL
            else -> Modality.LLM
        }

        val capabilities = buildSet {
            if (pipelineTag == "image-text-to-text" || pipelineTag == "any-to-any") add("vision")
            if (pipelineTag == "audio-text-to-text" || "audio" in tags) add("audio")
            if ("reasoning" in tags || "thinking" in repoName.lowercase()) add("reasoning")
        }

        val vendorHint = id.substringBefore('/', authorOrg)
        val hash = "$id|$createdAt|$pipelineTag".hashCode().toString()

        return RawObservation(
            source = SourceId.HF,
            rawId = id,
            vendorHint = vendorHint,
            rawName = repoName,
            hfRepoId = id,
            weightsReleasedAt = weightsReleasedAt,
            datePrecision = DatePrecision.SECOND,
            capabilities = capabilities,
            modality = modality,
            isOpenWeight = true,
            sourceUrl = "https://huggingface.co/$id",
            payloadHash = hash,
            firstSeenAt = nowMs,
            lastSeenAt = nowMs,
        )
    }

    private fun parseIsoInstantMs(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        return runCatching { Instant.parse(iso.trim()).toEpochMilli() }.getOrNull()
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://huggingface.co"
        const val MIRROR_BASE_URL = "https://hf-mirror.com"
        private const val MAX_CONCURRENCY = 4

        val DEFAULT_ORGS = listOf(
            "Qwen",
            "deepseek-ai",
            "meta-llama",
            "meta-models",
            "mistralai",
            "zai-org",
            "THUDM",
            "tencent",
            "stepfun-ai",
            "MiniMaxAI",
            "moonshotai",
            "01-ai",
            "baichuan-inc",
            "allenai",
            "nvidia",
            "microsoft",
            "google",
            "ByteDance-Seed",
        )

        private val DERIVATIVE_TAG_PREFIXES = listOf(
            "base_model:quantized:",
            "base_model:finetune:",
            "base_model:adapter:",
            "base_model:merge:",
        )

        private val DERIVATIVE_NAME_REGEX = Regex(
            """(?i)(?:^|[-_.])(gguf|awq|gptq|fp8|fp4|nvfp4|int4|int8|nf4|mlx|bnb|exl2|4bit|8bit|onnx|tflite|coreml)(?:$|[-_.])""",
        )

        private val ALLOWED_PIPELINE_TAGS = setOf(
            "text-generation",
            "image-text-to-text",
            "any-to-any",
            "audio-text-to-text",
            "text-to-image",
            "image-to-image",
            "text-to-video",
            "image-to-video",
            "text-to-speech",
            "text-to-audio",
            "automatic-speech-recognition",
            "feature-extraction",
        )
    }
}
