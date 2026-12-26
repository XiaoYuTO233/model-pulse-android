package com.yeah.modelpulse.data.remote

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.yeah.modelpulse.data.resolve.DatePrecision
import com.yeah.modelpulse.data.resolve.Modality
import com.yeah.modelpulse.data.resolve.ObservationRules
import com.yeah.modelpulse.data.resolve.RawObservation
import com.yeah.modelpulse.data.resolve.SourceId
import java.io.IOException
import java.io.Reader
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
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
 * - 保留 HF 元数据，并标记独立模型、加速权重及衍生仓库；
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
        val warnings = mutableListOf<String>()

        val allObs = supervisorScope {
            organizations.map { org ->
                async {
                    semaphore.withPermit {
                        org to runCatching {
                            val rawUrl = "$base/api/models?author=$org&sort=createdAt&direction=-1&limit=$limitPerOrg"
                            val url = applyProxyPrefix(rawUrl, context.customProxyPrefix)
                            val req = Request.Builder()
                                .url(url)
                                .header("Accept", "application/json")
                                .build()
                            val call = client.newCall(req)
                            call.timeout().timeout(ORG_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                            call.execute().use { resp ->
                                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} ($org)")
                                resp.body.charStream().use { parseArrayStream(it, org, context.nowMs) }
                            }
                        }
                    }
                }
            }.awaitAll()
        }.flatMap { (org, result) ->
            result.fold(
                onSuccess = {
                    succeededOrgs++
                    it
                },
                onFailure = {
                    if (it is CancellationException) throw it
                    warnings += "$org: ${it.message ?: it.javaClass.simpleName}"
                    emptyList()
                },
            )
        }

        if (succeededOrgs == 0 && organizations.isNotEmpty()) {
            throw IOException(warnings.joinToString("; "))
        }

        FeedFetchResult.Success(observations = allObs, warnings = warnings)
    }

    internal fun parseArrayStream(reader: Reader, authorOrg: String, nowMs: Long): List<RawObservation> {
        val out = mutableListOf<RawObservation>()
        JsonReader(reader).use { jr ->
            jr.strictness = Strictness.LENIENT
            if (jr.peek() != JsonToken.BEGIN_ARRAY) {
                throw IOException("Expected HF model array ($authorOrg)")
            }
            jr.beginArray()
            while (jr.hasNext()) {
                if (jr.peek() == JsonToken.BEGIN_OBJECT) {
                    parseModelObject(jr, authorOrg, nowMs)?.let(out::add)
                } else {
                    jr.skipValue()
                }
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
        val architectures = mutableSetOf<String>()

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
                "tags" -> jr.readStringArray(tags, lowercase = false)
                "config" -> if (jr.peek() == JsonToken.BEGIN_OBJECT) {
                    jr.beginObject()
                    while (jr.hasNext()) {
                        if (jr.nextName() == "architectures") jr.readStringArray(architectures, lowercase = false) else jr.skipValue()
                    }
                    jr.endObject()
                } else jr.skipValue()
                else -> jr.skipValue()
            }
        }
        jr.endObject()

        val id = repoId?.takeIf(String::isNotBlank) ?: return null
        if (isPrivate || !id.substringBefore('/').equals(authorOrg, ignoreCase = true) || '/' !in id) return null

        val repoName = id.substringAfter('/')
        val artifactKind = ObservationRules.classifyHf(id, pipelineTag, tags, architectures)
        val evidence = buildList {
            pipelineTag?.let { add("pipeline=$it") }
            if (tags.isNotEmpty()) add("tags=${tags.sorted().joinToString(",")}")
            if (architectures.isNotEmpty()) add("architectures=${architectures.sorted().joinToString(",")}")
        }.joinToString("\n").takeIf(String::isNotBlank)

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
            if (pipelineTag == "audio-text-to-text" || tags.any { it.equals("audio", ignoreCase = true) }) add("audio")
            if (tags.any { it.equals("reasoning", ignoreCase = true) } || "thinking" in repoName.lowercase()) add("reasoning")
        }

        val vendorHint = id.substringBefore('/', authorOrg)
        val hash = "$id|$createdAt|$evidence".hashCode().toString()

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
            artifactKind = artifactKind,
            artifactEvidence = evidence,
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
        private const val ORG_CALL_TIMEOUT_SECONDS = 4L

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

    }
}
