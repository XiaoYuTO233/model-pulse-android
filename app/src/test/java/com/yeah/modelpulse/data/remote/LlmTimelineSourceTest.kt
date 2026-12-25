package com.yeah.modelpulse.data.remote

import com.yeah.modelpulse.data.resolve.IdentityResolver
import java.io.StringReader
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmTimelineSourceTest {

    private val nowMs = 1_798_200_000_000L

    @Test
    fun `拆分多模型事件、提取 HF 仓库 ID 并区分验证状态`() {
        val json = """
        {
          "schemaVersion": 3,
          "events": [
            {
              "id": "meta-2026-12-18-muse-glimmer-1-5-30b",
              "company": "meta",
              "date": "2026-12-18",
              "title": "Muse Glimmer 1.5 30B",
              "models": ["Muse Glimmer 1.5 30B"],
              "availability": "open",
              "capabilities": ["General", "Coding", "Multimodal"],
              "source": "https://research.meta.ai/blog/muse-glimmer-1-5",
              "verification": "verified",
              "event_type": "model_release",
              "weight_source": "https://huggingface.co/meta-models/Muse-Glimmer-1.5-30B",
              "weight_release_date": "2026-12-18"
            },
            {
              "id": "hy-2026-12-20-mt3",
              "company": "hy",
              "date": "2026-12-20",
              "title": "Hy-MT3 series",
              "models": ["Hy-MT3-1.8B", "Hy-MT3-7B"],
              "availability": "open",
              "capabilities": ["General"],
              "verification": "unverified",
              "event_type": "api_release",
              "weight_source": "https://huggingface.co/tencent/Hy-MT3-7B"
            }
          ]
        }
        """.trimIndent()

        val source = LlmTimelineSource(OkHttpClient())
        val obs = source.parseStream(StringReader(json), nowMs)
        assertEquals(3, obs.size)

        val muse = obs[0]
        assertEquals("meta-2026-12-18-muse-glimmer-1-5-30b#0", muse.rawId)
        assertEquals("meta-models/Muse-Glimmer-1.5-30B", muse.hfRepoId)
        assertTrue(muse.isOpenWeight == true)
        assertTrue(muse.isVerified)
        assertTrue(muse.announcedAt != null)
        assertTrue(muse.weightsReleasedAt != null)
        assertEquals("https://research.meta.ai/blog/muse-glimmer-1-5", muse.sourceUrl)

        val hy0 = obs[1]
        assertEquals("hy-2026-12-20-mt3#0", hy0.rawId)
        assertFalse(hy0.isVerified)
        assertNull(hy0.announcedAt)
        assertTrue(hy0.apiAvailableAt != null)
        // 多模型事件不绑定单一 weight_source 到全部模型，防止误连边
        assertNull(hy0.hfRepoId)

        // 验证可通过 IdentityResolver 正常归类到 meta 和 tencent
        val resolved = IdentityResolver.resolve(obs, emptyList(), nowMs)
        assertEquals(3, resolved.models.size)
        assertTrue(resolved.models.any { it.vendorId == "meta" })
        assertEquals(2, resolved.models.count { it.vendorId == "tencent" })
    }

    @Test
    fun `开启镜像时请求 mirrorEndpoint`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setBody("""{"events":[]}"""))
            val source = LlmTimelineSource(
                client = OkHttpClient(),
                directEndpoint = server.url("/direct.json").toString(),
                mirrorEndpoint = server.url("/mirror.json").toString(),
            )
            source.fetch(FeedFetchContext(useMirror = true, nowMs = nowMs))
            assertEquals("/mirror.json", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }
}
