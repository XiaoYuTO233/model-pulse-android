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
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * CYBIRD-D/AI-Model-LLM-Timeline 补充数据源。
 * 提供官方公告链接、官宣日期、开源权重日期与 HF 链接；支持 jsDelivr 国内镜像与 ETag 304。
 */
class LlmTimelineSource(
    private val client: OkHttpClient,
    private val directEndpoint: String = DEFAULT_ENDPOINT,
    private val mirrorEndpoint: String = MIRROR_ENDPOINT,
) : ModelFeedSource {

    override val id: String = SourceId.TIMELINE
    override val displayName: String = "LLM-Timeline"

    override suspend fun fetch(context: FeedFetchContext): FeedFetchResult = withContext(Dispatchers.IO) {
        val baseUrl = if (context.useMirror) mirrorEndpoint else directEndpoint
        val url = applyProxyPrefix(baseUrl, context.customProxyPrefix)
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
                if (jr.nextName() == "events" && jr.peek() == JsonToken.BEGIN_ARRAY) {
                    jr.beginArray()
                    while (jr.hasNext()) {
                        parseEvent(jr, nowMs, out)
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

    private fun parseEvent(jr: JsonReader, nowMs: Long, out: MutableList<RawObservation>) {
        var eventId: String? = null
        var company: String? = null
        var date: String? = null
        var title: String? = null
        val models = mutableListOf<String>()
        var availability: String? = null
        val rawCaps = mutableSetOf<String>()
        var sourceUrl: String? = null
        var verification: String? = null
        var eventType: String? = null
        var weightSource: String? = null
        var weightReleaseDate: String? = null

        jr.beginObject()
        while (jr.hasNext()) {
            when (jr.nextName()) {
                "id" -> eventId = jr.nextStringOrNull()
                "company" -> company = jr.nextStringOrNull()
                "date" -> date = jr.nextStringOrNull()
                "title" -> title = jr.nextStringOrNull()
                "models" -> {
                    if (jr.peek() == JsonToken.BEGIN_ARRAY) {
                        jr.beginArray()
                        while (jr.hasNext()) {
                            jr.nextStringOrNull()?.trim()?.takeIf(String::isNotEmpty)?.let(models::add)
                        }
                        jr.endArray()
                    } else {
                        jr.skipValue()
                    }
                }
                "availability" -> availability = jr.nextStringOrNull()
                "capabilities" -> jr.readStringArray(rawCaps)
                "source" -> sourceUrl = jr.nextStringOrNull()?.takeIf(String::isNotBlank)
                "verification" -> verification = jr.nextStringOrNull()
                "event_type" -> eventType = jr.nextStringOrNull()
                "weight_source" -> weightSource = jr.nextStringOrNull()?.takeIf(String::isNotBlank)
                "weight_release_date" -> weightReleaseDate = jr.nextStringOrNull()
                else -> jr.skipValue()
            }
        }
        jr.endObject()

        val id = eventId?.takeIf(String::isNotBlank) ?: return
        val vendorHint = company?.takeIf(String::isNotBlank) ?: return
        val modelNames = if (models.isNotEmpty()) models else listOfNotNull(title?.takeIf(String::isNotBlank))
        if (modelNames.isEmpty()) return

        val eventDateMs = parseIsoDateMs(date)
        val weightDateMs = parseIsoDateMs(weightReleaseDate)
        val isApiEvent = eventType in setOf("api_release", "general_availability", "api_snapshot")
        val announcedAt = if (!isApiEvent) eventDateMs else null
        val apiAvailableAt = if (isApiEvent) eventDateMs else null
        val isOpenWeight = when (availability?.lowercase()) {
            "open", "open-weight", "open_weight" -> true
            "closed" -> false
            else -> if (weightSource != null || weightDateMs != null) true else null
        }
        val isVerified = !verification.equals("unverified", ignoreCase = true)

        // 仅当事件对应单一模型时，把 weight_source 里的 HF 仓库 ID 绑定到该模型，防止多模型事件误连边
        val singleHfRepoId = if (modelNames.size == 1) extractHfRepoId(weightSource) else null

        val caps = buildSet {
            rawCaps.forEach { c ->
                when {
                    "reason" in c -> add("reasoning")
                    "code" in c || "coding" in c -> add("coding")
                    "math" in c -> add("math")
                    "vision" in c || "multimodal" in c -> add("vision")
                    "tool" in c || "agent" in c -> add("tools")
                    "audio" in c || "speech" in c -> add("audio")
                }
            }
        }
        val modality = when {
            rawCaps.any { "video" in it } -> Modality.VIDEO
            rawCaps.any { "image" in it && "gen" in it } -> Modality.IMAGE
            rawCaps.any { "multimodal" in it || "vision" in it } -> Modality.MULTIMODAL
            else -> Modality.LLM
        }

        modelNames.forEachIndexed { idx, modelName ->
            val rawId = "$id#$idx"
            val hash = "$rawId|$vendorHint|$modelName|$date|$weightReleaseDate|$sourceUrl|$eventType"
                .hashCode().toString()
            out += RawObservation(
                source = SourceId.TIMELINE,
                rawId = rawId,
                vendorHint = vendorHint,
                rawName = modelName,
                hfRepoId = singleHfRepoId,
                announcedAt = announcedAt,
                apiAvailableAt = apiAvailableAt,
                weightsReleasedAt = weightDateMs,
                datePrecision = DatePrecision.DAY,
                capabilities = caps,
                modality = modality,
                isOpenWeight = isOpenWeight,
                sourceUrl = sourceUrl ?: weightSource,
                isVerified = isVerified,
                payloadHash = hash,
                firstSeenAt = nowMs,
                lastSeenAt = nowMs,
            )
        }
    }

    internal fun extractHfRepoId(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val match = HF_URL_REGEX.find(url) ?: return null
        val org = match.groupValues[1]
        val repo = match.groupValues[2]
        if (org.equals("collections", true) || org.equals("spaces", true) || org.equals("datasets", true)) {
            return null
        }
        return "$org/$repo"
    }

    private fun parseIsoDateMs(dateStr: String?): Long? {
        if (dateStr.isNullOrBlank()) return null
        val trimmed = dateStr.trim().take(10)
        return runCatching {
            LocalDate.parse(trimmed).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }.getOrNull()
    }

    companion object {
        const val DEFAULT_ENDPOINT =
            "https://raw.githubusercontent.com/CYBIRD-D/AI-Model-LLM-Timeline/main/data/releases.json"
        const val MIRROR_ENDPOINT =
            "https://cdn.jsdelivr.net/gh/CYBIRD-D/AI-Model-LLM-Timeline@main/data/releases.json"

        private val HF_URL_REGEX = Regex("""https?://(?:www\.)?(?:huggingface\.co|hf-mirror\.com)/([^/\s?#]+)/([^/\s?#]+)""")
    }
}
