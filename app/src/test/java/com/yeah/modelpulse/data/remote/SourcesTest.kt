package com.yeah.modelpulse.data.remote

import com.yeah.modelpulse.data.resolve.IdentityResolver
import com.yeah.modelpulse.data.resolve.Modality
import java.io.StringReader
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourcesTest {

    private val nowMs = 1_798_200_000_000L

    @Test
    fun `OpenRouterSource 过滤路由条目并解析定价与多模态`() {
        val json = """
        {
          "data": [
            {
              "id": "openrouter/auto",
              "name": "Auto Router",
              "created": 1798084902
            },
            {
              "id": "tencent/hy4.1-flash",
              "canonical_slug": "tencent/hy4.1-flash-20261224",
              "hugging_face_id": "tencent/Hy4.1-flash",
              "is_open_weight": true,
              "name": "Tencent: Hy4.1 flash",
              "created": 1798084902,
              "context_length": 1048576,
              "architecture": {
                "input_modalities": ["text", "image"],
                "output_modalities": ["text"]
              },
              "pricing": { "prompt": "0.000000035", "completion": "0.0000001405" },
              "supported_parameters": ["reasoning", "tools"]
            }
          ]
        }
        """.trimIndent()

        val source = OpenRouterSource(OkHttpClient())
        val obs = source.parseStream(StringReader(json), nowMs)
        assertEquals(1, obs.size)
        val item = obs.first()
        assertEquals("tencent/hy4.1-flash", item.rawId)
        assertEquals("tencent/Hy4.1-flash", item.hfRepoId)
        assertEquals(true, item.isOpenWeight)
        assertEquals(Modality.MULTIMODAL, item.modality)
        assertEquals(0.035, item.inputPricePerM!!, 1e-6)
        assertEquals(0.1405, item.outputPricePerM!!, 1e-6)
        assertTrue("reasoning" in item.capabilities)
        assertTrue("tools" in item.capabilities)
        assertTrue("vision" in item.capabilities)
    }

    @Test
    fun `ModelsDevSource 仅保留一方白名单并过滤 Bedrock 非自研模型`() {
        val json = """
        {
          "anthropic": {
            "id": "anthropic",
            "doc": "https://docs.anthropic.com",
            "models": {
              "claude-sonnet-4-6": {
                "id": "claude-sonnet-4-6",
                "name": "Claude Sonnet 4.6",
                "family": "claude-sonnet",
                "reasoning": true,
                "tool_call": true,
                "open_weights": false,
                "release_date": "2026-02-17",
                "limit": { "context": 1000000 },
                "cost": { "input": 3, "output": 15 },
                "modalities": { "input": ["text", "image"], "output": ["text"] }
              }
            }
          },
          "amazon-bedrock": {
            "id": "amazon-bedrock",
            "models": {
              "amazon.nova-pro-v1": { "id": "amazon.nova-pro-v1", "name": "Nova Pro" },
              "anthropic.claude-sonnet-4-6": { "id": "anthropic.claude-sonnet-4-6", "name": "Bedrock Claude" }
            }
          },
          "some-reseller-cloud": {
            "id": "some-reseller-cloud",
            "models": {
              "claude-sonnet-4-6": { "id": "claude-sonnet-4-6", "name": "Duplicate Claude" }
            }
          }
        }
        """.trimIndent()

        val source = ModelsDevSource(OkHttpClient())
        val obs = source.parseStream(StringReader(json), nowMs)
        assertEquals(2, obs.size)
        assertTrue(obs.any { it.rawId == "anthropic/claude-sonnet-4-6" })
        assertTrue(obs.any { it.rawId == "amazon-bedrock/amazon.nova-pro-v1" })
    }

    @Test
    fun `MockWebServer 验证 ETag 304 与双源端到端去重`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(304))
            val source = ModelsDevSource(OkHttpClient(), server.url("/api.json").toString())
            val res = source.fetch(FeedFetchContext(etag = "\"v1\"", nowMs = nowMs))
            assertEquals(FeedFetchResult.NotModified, res)
            assertEquals("\"v1\"", server.takeRequest().getHeader("If-None-Match"))
        } finally {
            server.shutdown()
        }

        // 双源去重端到端验证
        val orObs = OpenRouterSource(OkHttpClient()).parseStream(
            StringReader(
                """
                {"data":[
                  {"id":"anthropic/claude-sonnet-4.6","canonical_slug":"anthropic/claude-sonnet-4.6-20260217","name":"Anthropic: Claude Sonnet 4.6","created":1771300000,"context_length":1000000},
                  {"id":"anthropic/claude-sonnet-4.6:thinking","name":"Anthropic: Claude Sonnet 4.6 (thinking)","created":1771300000}
                ]}
                """.trimIndent(),
            ),
            nowMs,
        )
        val mdObs = ModelsDevSource(OkHttpClient()).parseStream(
            StringReader(
                """
                {"anthropic":{"id":"anthropic","models":{"claude-sonnet-4-6":{"id":"claude-sonnet-4-6","name":"Claude Sonnet 4.6","release_date":"2026-02-17"}}}}
                """.trimIndent(),
            ),
            nowMs,
        )

        val resolved = IdentityResolver.resolve(orObs + mdObs, emptyList(), nowMs)
        assertEquals(1, resolved.models.size)
        assertEquals("Claude Sonnet 4.6", resolved.models.first().displayName)
        assertTrue("reasoning" in resolved.models.first().capabilities)
    }
}
