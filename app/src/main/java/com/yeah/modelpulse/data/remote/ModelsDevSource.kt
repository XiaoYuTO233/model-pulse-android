package com.yeah.modelpulse.data.remote

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.yeah.modelpulse.data.resolve.DatePrecision
import com.yeah.modelpulse.data.resolve.Modality
import com.yeah.modelpulse.data.resolve.ObservationRules
import com.yeah.modelpulse.data.resolve.ProviderAliasMap
import com.yeah.modelpulse.data.resolve.RawObservation
import com.yeah.modelpulse.data.resolve.SourceId
import java.io.IOException
import java.io.Reader
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * models.dev 开源模型数据库（约 7.5 MB）。
 * 流式解析：仅展开服务白名单；每条记录独立解析开发者与型号。
 * `amazon-bedrock` 仅保留以 `amazon.` 开头的模型；支持 ETag / 304。
 */
class ModelsDevSource(
    private val client: OkHttpClient,
    private val endpoint: String = DEFAULT_ENDPOINT,
) : ModelFeedSource {

    override val id: String = SourceId.MODELS_DEV
    override val displayName: String = "models.dev"

    override suspend fun fetch(context: FeedFetchContext): FeedFetchResult = withContext(Dispatchers.IO) {
        val url = applyProxyPrefix(endpoint, context.customProxyPrefix)
        val reqBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
        context.etag?.let { reqBuilder.header("If-None-Match", it) }

        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (resp.code == 304) return@withContext FeedFetchResult.NotModified
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val observations = resp.body.charStream().use { parseStream(it, context.nowMs) }
            FeedFetchResult.Success(
                observations = observations,
                newEtag = resp.header("ETag"),
            )
        }
    }

    internal fun parseStream(reader: Reader, nowMs: Long): List<RawObservation> {
        val out = mutableListOf<RawObservation>()
        JsonReader(reader).use { jr ->
            jr.strictness = Strictness.LENIENT
            jr.beginObject()
            while (jr.hasNext()) {
                val providerKey = jr.nextName()
                if (providerKey !in ProviderAliasMap.modelsDevServiceKeys || jr.peek() != JsonToken.BEGIN_OBJECT) {
                    jr.skipValue()
                    continue
                }
                parseProviderObject(jr, providerKey, nowMs, out)
            }
            jr.endObject()
        }
        return out
    }

    private fun parseProviderObject(
        jr: JsonReader,
        providerKey: String,
        nowMs: Long,
        out: MutableList<RawObservation>,
    ) {
        var docUrl: String? = null
        val pending = mutableListOf<RawObservation>()

        jr.beginObject()
        while (jr.hasNext()) {
            when (jr.nextName()) {
                "doc" -> docUrl = jr.nextStringOrNull()
                "models" -> {
                    if (jr.peek() == JsonToken.BEGIN_OBJECT) {
                        jr.beginObject()
                        while (jr.hasNext()) {
                            val modelKey = jr.nextName()
                            if (jr.peek() != JsonToken.BEGIN_OBJECT) {
                                jr.skipValue()
                                continue
                            }
                            if (providerKey == "amazon-bedrock" && !modelKey.startsWith("amazon.", ignoreCase = true)) {
                                jr.skipValue()
                                continue
                            }
                            parseModelObject(jr, providerKey, modelKey, nowMs)?.let(pending::add)
                        }
                        jr.endObject()
                    } else {
                        jr.skipValue()
                    }
                }
                else -> jr.skipValue()
            }
        }
        jr.endObject()

        if (docUrl != null) {
            pending.forEach { obs -> out += obs.copy(sourceUrl = obs.sourceUrl ?: docUrl) }
        } else {
            out.addAll(pending)
        }
    }

    private fun parseModelObject(
        jr: JsonReader,
        providerKey: String,
        modelKey: String,
        nowMs: Long,
    ): RawObservation? {
        var id: String? = null
        var name: String? = null
        var family: String? = null
        var canonicalModelId: String? = null
        var description: String? = null
        var reasoning = false
        var toolCall = false
        var openWeights: Boolean? = null
        var releaseDate: String? = null
        var contextLimit: Int? = null
        var inputCost: Double? = null
        var outputCost: Double? = null
        val inputModalities = mutableSetOf<String>()
        val outputModalities = mutableSetOf<String>()

        jr.beginObject()
        while (jr.hasNext()) {
            when (jr.nextName()) {
                "id" -> id = jr.nextStringOrNull()
                "name" -> name = jr.nextStringOrNull()
                "family" -> family = jr.nextStringOrNull()
                "canonical_model_id" -> canonicalModelId = jr.nextStringOrNull()
                "description" -> description = jr.nextStringOrNull()
                "reasoning" -> reasoning = jr.nextBooleanOrNull() == true
                "tool_call" -> toolCall = jr.nextBooleanOrNull() == true
                "open_weights" -> openWeights = jr.nextBooleanOrNull()
                "release_date" -> releaseDate = jr.nextStringOrNull()
                "limit" -> {
                    if (jr.peek() == JsonToken.BEGIN_OBJECT) {
                        jr.beginObject()
                        while (jr.hasNext()) {
                            when (jr.nextName()) {
                                "context" -> contextLimit = jr.nextIntOrNull()
                                else -> jr.skipValue()
                            }
                        }
                        jr.endObject()
                    } else {
                        jr.skipValue()
                    }
                }
                "cost" -> {
                    if (jr.peek() == JsonToken.BEGIN_OBJECT) {
                        jr.beginObject()
                        while (jr.hasNext()) {
                            when (jr.nextName()) {
                                "input" -> inputCost = jr.nextDoubleOrNull()
                                "output" -> outputCost = jr.nextDoubleOrNull()
                                else -> jr.skipValue()
                            }
                        }
                        jr.endObject()
                    } else {
                        jr.skipValue()
                    }
                }
                "modalities" -> {
                    if (jr.peek() == JsonToken.BEGIN_OBJECT) {
                        jr.beginObject()
                        while (jr.hasNext()) {
                            when (jr.nextName()) {
                                "input" -> jr.readStringArray(inputModalities)
                                "output" -> jr.readStringArray(outputModalities)
                                else -> jr.skipValue()
                            }
                        }
                        jr.endObject()
                    } else {
                        jr.skipValue()
                    }
                }
                else -> jr.skipValue()
            }
        }
        jr.endObject()

        val rawModelId = id?.takeIf(String::isNotBlank) ?: modelKey
        // 同厂商在 alibaba & alibaba-cn 等镜像 key 下会有重复 rawId，拼上 providerKey 保证观测层主键唯一
        val uniqueRawId = "$providerKey/$rawModelId"

        val capabilities = buildSet {
            if (reasoning) add("reasoning")
            if (toolCall) add("tools")
            if ("image" in inputModalities) add("vision")
            if ("audio" in inputModalities) add("audio")
        }

        val modality = when {
            "video" in outputModalities -> Modality.VIDEO
            "image" in outputModalities -> Modality.IMAGE
            "audio" in outputModalities && "text" !in outputModalities -> Modality.AUDIO
            "image" in inputModalities || "video" in inputModalities || "audio" in inputModalities -> Modality.MULTIMODAL
            else -> Modality.LLM
        }

        // 保留源记录日期；融合层根据归属判断是否进入厂商发布时间线。
        val serviceReleaseAt = parseIsoDateMs(releaseDate)
        val payloadHash = "$uniqueRawId|$name|$releaseDate|$contextLimit|$inputCost|$outputCost|$openWeights|$family|$canonicalModelId|$capabilities"
            .hashCode().toString()

        val observation = RawObservation(
            source = SourceId.MODELS_DEV,
            rawId = uniqueRawId,
            vendorHint = providerKey,
            rawName = name?.takeIf(String::isNotBlank) ?: rawModelId,
            familyHint = family,
            canonicalModelId = canonicalModelId,
            announcedAt = serviceReleaseAt,
            datePrecision = DatePrecision.DAY,
            contextLength = contextLimit,
            inputPricePerM = inputCost,
            outputPricePerM = outputCost,
            capabilities = capabilities,
            modality = modality,
            isOpenWeight = openWeights,
            description = description,
            payloadHash = payloadHash,
            firstSeenAt = nowMs,
            lastSeenAt = nowMs,
        )
        return observation.copy(vendorHint = ObservationRules.vendor(observation))
    }

    private fun parseIsoDateMs(dateStr: String?): Long? {
        if (dateStr.isNullOrBlank()) return null
        val trimmed = dateStr.trim().take(10)
        return runCatching {
            LocalDate.parse(trimmed).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }.getOrNull()
    }

    companion object {
        const val DEFAULT_ENDPOINT = "https://models.dev/api.json"
    }
}
