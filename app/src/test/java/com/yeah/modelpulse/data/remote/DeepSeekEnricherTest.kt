package com.yeah.modelpulse.data.remote

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepSeekEnricherTest {

    @Test
    fun `发送 json_object 请求并解析摘要、校验厂商白名单与统计 Token`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val contentJson = """
                {
                  "items": [
                    {
                      "id": "tencent/flash+hy|v4.1|",
                      "summaryZh": "腾讯开源多模态推理模型，12B 激活参数，支持百万上下文。",
                      "vendorId": null
                    },
                    {
                      "id": "other/mystery-model",
                      "summaryZh": "未知厂商测试模型。",
                      "vendorId": "not_in_whitelist"
                    }
                  ]
                }
            """.trimIndent().replace("\"", "\\\"").replace("\n", "")

            server.enqueue(
                MockResponse().setBody(
                    """
                    {
                      "choices": [{"message": {"role": "assistant", "content": "$contentJson"}}],
                      "usage": {"prompt_tokens": 320, "completion_tokens": 64}
                    }
                    """.trimIndent(),
                ),
            )

            val enricher = DeepSeekEnricher(OkHttpClient())
            val res = enricher.enrich(
                candidates = listOf(
                    EnrichCandidate(
                        id = "tencent/flash+hy|v4.1|",
                        vendorId = "tencent",
                        displayName = "Hy4.1 flash",
                        isOpenWeight = true,
                        contextLength = 1_048_576,
                        capabilities = setOf("reasoning", "vision"),
                        description = "Open-weight multimodal reasoning model.",
                    ),
                    EnrichCandidate(
                        id = "other/mystery-model",
                        vendorId = "other",
                        displayName = "Mystery",
                        isOpenWeight = false,
                        contextLength = null,
                        capabilities = emptySet(),
                        description = null,
                    ),
                ),
                apiKey = "sk-test-key",
                modelId = "deepseek-chat",
                endpoint = server.url("/chat/completions").toString(),
            )

            val recorded = server.takeRequest()
            assertEquals("Bearer sk-test-key", recorded.getHeader("Authorization"))
            val bodyStr = recorded.body.readUtf8()
            assertTrue(bodyStr.contains("\"type\":\"json_object\""))
            assertTrue(bodyStr.contains("json"))

            assertEquals(1, res.callsMade)
            assertEquals(320L, res.promptTokens)
            assertEquals(64L, res.completionTokens)
            assertEquals(
                "腾讯开源多模态推理模型，12B 激活参数，支持百万上下文。",
                res.items["tencent/flash+hy|v4.1|"]?.summaryZh,
            )
            // 非白名单 vendorId 被安全忽略
            assertNull(res.items["other/mystery-model"]?.vendorId)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `测试连接成功与 HTTP 401 失败`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"role":"assistant","content":"{\"ok\":true}"}}]}"""))
            server.enqueue(MockResponse().setResponseCode(401).setBody("unauthorized"))

            val enricher = DeepSeekEnricher(OkHttpClient())
            val ok = enricher.testConnection("sk-ok", "deepseek-chat", server.url("/chat/completions").toString())
            assertTrue(ok.isSuccess)

            val fail = enricher.testConnection("sk-bad", "deepseek-chat", server.url("/chat/completions").toString())
            assertTrue(fail.isFailure)
        } finally {
            server.shutdown()
        }
    }
}
