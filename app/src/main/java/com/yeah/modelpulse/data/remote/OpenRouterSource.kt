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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * OpenRouter 公开模型 API 数据源。
 * 过滤掉 openrouter 命名空间下的路由类条目，保留 `canonical_slug`、`hugging_face_id`、`is_open_weight` 与定价。
 */
class OpenRouterSource(
    private val client: OkHttpClient,
    private val endpoint: String = DEFAULT_ENDPOINT,
) : ModelFeedSource {

    override val id: String = SourceId.OPENROUTER
    override val displayName: String = "OpenRouter"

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
                if (jr.nextName() == "data" && jr.peek() == JsonToken.BEGIN_ARRAY) {
                    jr.beginArray()
                    while (jr.hasNext()) {
                        parseModelObject(jr, nowMs)?.let(out::add)
                    }
                    jr.endArray()
                } else {
                    jr.skipValue()
                }
            }
            jr.endObject()
        }
        return out
    }

    private fun parseModelObject(jr: JsonReader, nowMs: Long): RawObservation? {
        var id: String? = null
        var canonicalSlug: String? = null
        var hfId: String? = null
        var isOpenWeight: Boolean? = null
        var name: String? = null
        var createdSec: Long? = null
        var description: String? = null
        var contextLength: Int? = null
        var inputPricePerM: Double? = null
        var outputPricePerM: Double? = null
        val inputModalities = mutableSetOf<String>()
        val outputModalities = mutableSetOf<String>()
        val capabilities = mutableSetOf<String>()

        jr.beginObject()
        while (jr.hasNext()) {
            when (jr.nextName()) {
                "id" -> id = jr.nextStringOrNull()
                "canonical_slug" -> canonicalSlug = jr.nextStringOrNull()
                "hugging_face_id" -> hfId = jr.nextStringOrNull()?.takeIf(String::isNotBlank)
                "is_open_weight" -> isOpenWeight = jr.nextBooleanOrNull()
                "name" -> name = jr.nextStringOrNull()
                "created" -> createdSec = jr.nextLongOrNull()
                "description" -> description = jr.nextStringOrNull()
                "context_length" -> contextLength = jr.nextIntOrNull()
                "architecture" -> {
                    if (jr.peek() == JsonToken.BEGIN_OBJECT) {
                        jr.beginObject()
                        while (jr.hasNext()) {
                            when (jr.nextName()) {
                                "input_modalities" -> jr.readStringArray(inputModalities)
                                "output_modalities" -> jr.readStringArray(outputModalities)
                                else -> jr.skipValue()
                            }
                        }
                        jr.endObject()
                    } else {
                        jr.skipValue()
                    }
                }
                "pricing" -> {
                    if (jr.peek() == JsonToken.BEGIN_OBJECT) {
                        jr.beginObject()
                        while (jr.hasNext()) {
                            when (jr.nextName()) {
                                "prompt" -> inputPricePerM = jr.nextDoubleOrNull()?.let { it * 1_000_000.0 }
                                "completion" -> outputPricePerM = jr.nextDoubleOrNull()?.let { it * 1_000_000.0 }
                                else -> jr.skipValue()
                            }
                        }
                        jr.endObject()
                    } else {
                        jr.skipValue()
                    }
                }
                "supported_parameters" -> {
                    val params = mutableSetOf<String>()
                    jr.readStringArray(params)
                    if ("tools" in params || "tool_choice" in params) capabilities += "tools"
                    if ("reasoning" in params || "include_reasoning" in params) capabilities += "reasoning"
                }
                else -> jr.skipValue()
            }
        }
        jr.endObject()

        val rawId = id?.takeIf(String::isNotBlank) ?: return null
        val vendorHint = rawId.substringBefore('/', "")
        // 过滤 OpenRouter 自身路由类条目
        if (vendorHint.equals("openrouter", ignoreCase = true)) return null

        if ("image" in inputModalities) capabilities += "vision"
        if ("audio" in inputModalities) capabilities += "audio"

        val modality = inferModality(inputModalities, outputModalities)
        val apiAvailableAt = createdSec?.takeIf { it > 0 }?.times(1000L)
        val payloadHash = "$rawId|$canonicalSlug|$createdSec|$contextLength|$inputPricePerM|$outputPricePerM|$hfId"
            .hashCode().toString()

        return RawObservation(
            source = SourceId.OPENROUTER,
            rawId = rawId,
            vendorHint = vendorHint,
            rawName = name?.takeIf(String::isNotBlank) ?: rawId,
            canonicalSlugHint = canonicalSlug,
            hfRepoId = hfId,
            apiAvailableAt = apiAvailableAt,
            datePrecision = DatePrecision.SECOND,
            contextLength = contextLength,
            inputPricePerM = inputPricePerM,
            outputPricePerM = outputPricePerM,
            capabilities = capabilities,
            modality = modality,
            isOpenWeight = isOpenWeight,
            sourceUrl = "https://openrouter.ai/$rawId",
            description = description,
            payloadHash = payloadHash,
            firstSeenAt = nowMs,
            lastSeenAt = nowMs,
        )
    }

    private fun inferModality(inputs: Set<String>, outputs: Set<String>): String = when {
        "video" in outputs -> Modality.VIDEO
        "image" in outputs -> Modality.IMAGE
        "audio" in outputs && "text" !in outputs -> Modality.AUDIO
        "image" in inputs || "video" in inputs || "audio" in inputs -> Modality.MULTIMODAL
        else -> Modality.LLM
    }

    companion object {
        const val DEFAULT_ENDPOINT = "https://openrouter.ai/api/v1/models"
    }
}

internal fun JsonReader.nextStringOrNull(): String? =
    if (peek() == JsonToken.NULL) {
        nextNull()
        null
    } else if (peek() == JsonToken.STRING || peek() == JsonToken.NUMBER || peek() == JsonToken.BOOLEAN) {
        nextString()
    } else {
        skipValue()
        null
    }

internal fun JsonReader.nextBooleanOrNull(): Boolean? =
    if (peek() == JsonToken.BOOLEAN) {
        nextBoolean()
    } else {
        skipValue()
        null
    }

internal fun JsonReader.nextLongOrNull(): Long? =
    if (peek() == JsonToken.NUMBER) {
        nextLong()
    } else if (peek() == JsonToken.STRING) {
        nextString().toLongOrNull()
    } else {
        skipValue()
        null
    }

internal fun JsonReader.nextIntOrNull(): Int? =
    if (peek() == JsonToken.NUMBER) {
        nextDouble().toInt()
    } else if (peek() == JsonToken.STRING) {
        nextString().toIntOrNull()
    } else {
        skipValue()
        null
    }

internal fun JsonReader.nextDoubleOrNull(): Double? =
    if (peek() == JsonToken.NUMBER) {
        nextDouble()
    } else if (peek() == JsonToken.STRING) {
        nextString().toDoubleOrNull()
    } else {
        skipValue()
        null
    }

internal fun JsonReader.readStringArray(out: MutableSet<String>, lowercase: Boolean = true) {
    if (peek() != JsonToken.BEGIN_ARRAY) {
        skipValue()
        return
    }
    beginArray()
    while (hasNext()) {
        nextStringOrNull()?.let { out.add(if (lowercase) it.lowercase() else it) }
    }
    endArray()
}
