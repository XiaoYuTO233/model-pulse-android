package com.yeah.modelpulse.data.remote

import com.yeah.modelpulse.data.resolve.ArtifactKind
import java.io.StringReader
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HuggingFaceSourceTest {

    private val nowMs = 1_798_200_000_000L

    @Test
    fun `通过 HF tags 与正则过滤量化微调及非生成模型`() {
        val json = """
        [
          {
            "id": "Qwen/Qwen4-35B-A3B-FP8",
            "private": false,
            "tags": ["transformers", "base_model:quantized:Qwen/Qwen4-35B-A3B", "fp8"],
            "pipeline_tag": "image-text-to-text",
            "createdAt": "2026-12-03T02:46:44.000Z"
          },
          {
            "id": "Qwen/Qwen4-35B-A3B-GGUF",
            "private": false,
            "tags": ["transformers"],
            "pipeline_tag": "text-generation",
            "createdAt": "2026-12-03T02:46:44.000Z"
          },
          {
            "id": "Qwen/Qwen4-Classifier",
            "private": false,
            "tags": ["transformers"],
            "pipeline_tag": "text-classification",
            "createdAt": "2026-12-03T02:46:44.000Z"
          },
          {
            "id": "Qwen/Qwen4-35B-A3B",
            "private": false,
            "tags": ["transformers", "safetensors", "image-text-to-text"],
            "pipeline_tag": "image-text-to-text",
            "createdAt": "2026-12-03T02:45:00.000Z"
          }
        ]
        """.trimIndent()

        val source = HuggingFaceSource(OkHttpClient(), organizations = listOf("Qwen"))
        val obs = source.parseArrayStream(StringReader(json), "Qwen", nowMs)
        assertEquals(4, obs.size)
        assertEquals(
            listOf(ArtifactKind.QUANTIZED, ArtifactKind.QUANTIZED, ArtifactKind.OUT_OF_SCOPE, ArtifactKind.MODEL),
            obs.map { it.artifactKind },
        )
        val item = obs.single { it.artifactKind == ArtifactKind.MODEL }
        assertEquals("Qwen/Qwen4-35B-A3B", item.rawId)
        assertEquals("Qwen/Qwen4-35B-A3B", item.hfRepoId)
        assertTrue(item.isOpenWeight == true)
        assertTrue(item.weightsReleasedAt != null)
        assertTrue("vision" in item.capabilities)
    }

    @Test
    fun `单组织失败不阻断其他组织且支持镜像切换`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (request.requestUrl?.queryParameter("author") == "Qwen") {
                        MockResponse().setResponseCode(500)
                    } else {
                        MockResponse().setBody(
                            """[{"id":"deepseek-ai/DeepSeek-V4","private":false,"tags":["transformers"],"pipeline_tag":"text-generation","createdAt":"2026-12-20T00:00:00.000Z"}]""",
                        )
                    }
            }

            val base = server.url("/mirror").toString()
            val source = HuggingFaceSource(
                client = OkHttpClient(),
                organizations = listOf("Qwen", "deepseek-ai"),
                directBaseUrl = server.url("/direct").toString(),
                mirrorBaseUrl = base,
            )

            val res = source.fetch(FeedFetchContext(useMirror = true, nowMs = nowMs)) as FeedFetchResult.Success
            assertEquals(1, res.observations.size)
            assertEquals("deepseek-ai/DeepSeek-V4", res.observations.first().rawId)
            assertTrue(res.warnings.single().contains("Qwen"))
            assertTrue(server.takeRequest().path!!.startsWith("/mirror/api/models"))
        } finally {
            server.shutdown()
        }
    }
}
