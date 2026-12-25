package com.yeah.modelpulse.data.remote

import com.yeah.modelpulse.data.resolve.ProviderAliasMap
import com.yeah.modelpulse.domain.model.Vendors
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class EnrichCandidate(
    val id: String,
    val vendorId: String,
    val displayName: String,
    val isOpenWeight: Boolean,
    val contextLength: Int?,
    val capabilities: Set<String>,
    val description: String?,
)

data class EnrichedItem(
    val id: String,
    val summaryZh: String?,
    val vendorId: String?,
)

data class EnrichResult(
    val items: Map<String, EnrichedItem>,
    val callsMade: Int,
    val promptTokens: Long,
    val completionTokens: Long,
)

/**
 * DeepSeek API 增量语义清洗与中文摘要器（BYOK）。
 * - 固定 System Prompt 含 24 家标准厂商 ID 与 JSON Schema，最大化命中上下文缓存；
 * - 强制 `response_format: { "type": "json_object" }`，顶层返回 `{"items":[...]}`；
 * - 严禁编造发布日期，客户端严格校验返回结构。
 */
class DeepSeekEnricher(
    private val client: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
) {

    suspend fun enrich(
        candidates: List<EnrichCandidate>,
        apiKey: String,
        modelId: String,
        endpoint: String,
    ): EnrichResult = withContext(Dispatchers.IO) {
        if (candidates.isEmpty() || apiKey.isBlank()) {
            return@withContext EnrichResult(emptyMap(), 0, 0L, 0L)
        }

        val merged = mutableMapOf<String, EnrichedItem>()
        var calls = 0
        var promptTokens = 0L
        var completionTokens = 0L

        // 每批最多 20 条，控制单次请求大小与延迟
        for (batch in candidates.chunked(MAX_BATCH_SIZE)) {
            val userPayload = json.encodeToString(
                BatchInput(
                    models = batch.map { c ->
                        BatchModelInput(
                            id = c.id,
                            vendorId = c.vendorId,
                            name = c.displayName,
                            openWeight = c.isOpenWeight,
                            context = c.contextLength,
                            capabilities = c.capabilities.sorted(),
                            description = c.description?.take(280),
                        )
                    },
                ),
            )

            val requestBody = json.encodeToString(
                ChatRequest(
                    model = modelId,
                    temperature = 0.2,
                    responseFormat = ResponseFormat("json_object"),
                    messages = listOf(
                        ChatMessage("system", SYSTEM_PROMPT),
                        ChatMessage("user", userPayload),
                    ),
                ),
            )

            val req = Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer $apiKey")
                .header("Content-Type", "application/json")
                .post(requestBody.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errSnippet = resp.body.string().take(160)
                    throw IOException("DeepSeek HTTP ${resp.code}: $errSnippet")
                }
                val rawResp = resp.body.string()
                val parsed = json.decodeFromString<ChatResponse>(rawResp)
                calls++
                promptTokens += parsed.usage?.promptTokens ?: 0L
                completionTokens += parsed.usage?.completionTokens ?: 0L

                val content = parsed.choices.firstOrNull()?.message?.content.orEmpty()
                val batchOut = json.decodeFromString<BatchOutput>(content)
                batchOut.items.forEach { item ->
                    val cleanedSummary = item.summaryZh?.trim()?.take(60)?.takeIf(String::isNotEmpty)
                    val validVendor = item.vendorId
                        ?.trim()
                        ?.lowercase()
                        ?.takeIf { ProviderAliasMap.isTrackedVendor(ProviderAliasMap.normalize(it)) }
                        ?.let(ProviderAliasMap::normalize)
                    if (cleanedSummary != null || validVendor != null) {
                        merged[item.id] = EnrichedItem(
                            id = item.id,
                            summaryZh = cleanedSummary,
                            vendorId = validVendor,
                        )
                    }
                }
            }
        }

        EnrichResult(
            items = merged,
            callsMade = calls,
            promptTokens = promptTokens,
            completionTokens = completionTokens,
        )
    }

    suspend fun testConnection(
        apiKey: String,
        modelId: String,
        endpoint: String,
    ): Result<Long> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) return@withContext Result.failure(IllegalArgumentException("API Key 不能为空"))
        val t0 = System.currentTimeMillis()
        runCatching {
            val requestBody = json.encodeToString(
                ChatRequest(
                    model = modelId,
                    temperature = 0.0,
                    maxTokens = 16,
                    responseFormat = ResponseFormat("json_object"),
                    messages = listOf(
                        ChatMessage("user", "Return json {\"ok\":true}"),
                    ),
                ),
            )
            val req = Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer $apiKey")
                .header("Content-Type", "application/json")
                .post(requestBody.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("HTTP ${resp.code}")
                }
                System.currentTimeMillis() - t0
            }
        }
    }

    @Serializable
    private data class ChatRequest(
        val model: String,
        val temperature: Double,
        @SerialName("max_tokens") val maxTokens: Int? = null,
        @SerialName("response_format") val responseFormat: ResponseFormat,
        val messages: List<ChatMessage>,
    )

    @Serializable
    private data class ResponseFormat(val type: String)

    @Serializable
    private data class ChatMessage(val role: String, val content: String)

    @Serializable
    private data class ChatResponse(
        val choices: List<Choice> = emptyList(),
        val usage: Usage? = null,
    )

    @Serializable
    private data class Choice(val message: ChatMessage)

    @Serializable
    private data class Usage(
        @SerialName("prompt_tokens") val promptTokens: Long = 0L,
        @SerialName("completion_tokens") val completionTokens: Long = 0L,
    )

    @Serializable
    private data class BatchInput(val models: List<BatchModelInput>)

    @Serializable
    private data class BatchModelInput(
        val id: String,
        val vendorId: String,
        val name: String,
        val openWeight: Boolean,
        val context: Int?,
        val capabilities: List<String>,
        val description: String?,
    )

    @Serializable
    private data class BatchOutput(val items: List<BatchOutputItem> = emptyList())

    @Serializable
    private data class BatchOutputItem(
        val id: String,
        val summaryZh: String? = null,
        val vendorId: String? = null,
    )

    companion object {
        const val MAX_BATCH_SIZE = 20
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val VENDOR_IDS_CSV = Vendors.all.joinToString(", ") { it.id }

        val SYSTEM_PROMPT: String = """
你是一个 AI 大模型发布追踪助手。请根据用户提供的模型列表，严格输出一个 json 对象，不要输出任何额外说明或 Markdown 代码块。

输出 json Schema：
{"items":[{"id":"原始id","summaryZh":"20~40字简体中文核心亮点摘要","vendorId":null}]}

规则：
1. summaryZh 必须使用简体中文，客观概括该模型的定位、能力或规格（如开源权重、上下文、推理/多模态定位），长度控制在 20~40 字；若信息严重不足可简短概括，严禁编造不存在的发布日期、跑分或参数。
2. 仅当输入中的 vendorId 为 "other" 且你能明确判断它属于以下 24 家标准厂商之一时，填写 vendorId；否则必须返回 null：
   $VENDOR_IDS_CSV
3. 严禁更改或遗漏 id 字段。
        """.trimIndent()
    }
}
