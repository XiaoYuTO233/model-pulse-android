package com.yeah.modelpulse.data.remote

import com.yeah.modelpulse.data.resolve.ArtifactKind
import com.yeah.modelpulse.data.resolve.IdentityResolver
import com.yeah.modelpulse.data.resolve.ObservationRules
import com.yeah.modelpulse.data.resolve.RawObservation
import com.yeah.modelpulse.data.resolve.SourceId
import com.yeah.modelpulse.domain.model.Vendors
import java.time.Instant
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun fixture(name: String): String =
    checkNotNull(DataQualitySourcesTest::class.java.getResource("/data-quality/$name")).readText()

class DataQualitySourcesTest {
    private val client = OkHttpClient()
    private val now = Instant.parse("2026-12-26T00:00:00Z").toEpochMilli()

    @Test
    fun `真实跨源托管条目归原始厂商 服务价格和日期保留各自出处`() {
        val modelsDev = ModelsDevSource(client).parseStream(fixture("models-dev.json").reader(), now)
        val openRouter = OpenRouterSource(client).parseStream(fixture("openrouter.json").reader(), now)
        val timeline = LlmTimelineSource(client).parseStream(fixture("timeline.json").reader(), now)
        val hf = HuggingFaceSource(client).parseArrayStream(fixture("hf-window.json").reader(), "deepseek-ai", now)
        val result = IdentityResolver.resolve(modelsDev + openRouter + timeline + hf, emptyList(), now)
        val links = result.observationToModelId
        val mistralGlm = SourceId.MODELS_DEV to "mistral/zai-glm-5-4"
        val hosted = modelsDev.single { (it.source to it.rawId) == mistralGlm }
        assertEquals("glm", hosted.vendorHint)
        assertEquals("mistral", ObservationRules.service(hosted))
        assertEquals("zhipuai/glm-5.4", hosted.canonicalModelId)
        assertEquals(links[mistralGlm], links[SourceId.MODELS_DEV to "zai/glm-5.4"])
        assertEquals(links[mistralGlm], links[SourceId.OPENROUTER to "z-ai/glm-5.4"])
        val glm = result.models.single { it.id == links[mistralGlm] }
        assertEquals("glm", glm.vendorId)
        assertEquals("zai", glm.pricingService)
        assertEquals(1.4, glm.inputPricePerM!!, 0.0)
        assertEquals(4.4, glm.outputPricePerM!!, 0.0)
        assertEquals(Instant.parse("2026-11-23T00:00:00Z").toEpochMilli(), glm.announcedAt)
        assertNull(glm.apiAvailableAt)
        assertTrue(openRouter.single { it.rawId == "z-ai/glm-5.4" }.apiAvailableAt != null)

        val deepseek = links[SourceId.MODELS_DEV to "mistral/deepseek-v4-1-flash-1017"]
        assertEquals(deepseek, links[SourceId.MODELS_DEV to "volcengine/deepseek-v4-1-flash-economy-261017"])
        assertEquals(deepseek, links[SourceId.HF to "deepseek-ai/DeepSeek-V4.1-Flash-1017"])
        assertEquals(deepseek, links[SourceId.OPENROUTER to "deepseek/deepseek-v4.1-flash"])
        assertEquals("deepseek", result.models.single { it.id == deepseek }.vendorId)

        val hostedOnly = IdentityResolver.resolve(listOf(hosted), emptyList(), now).models.single()
        assertFalse(hostedOnly.hasReleaseEvidence)
        assertEquals(now, hostedOnly.sortTimestamp)
        assertNull(hostedOnly.announcedAt)
        assertNull(hostedOnly.apiAvailableAt)
        assertEquals("mistral", hostedOnly.pricingService)
        assertEquals("other", modelsDev.single { it.rawId == "nvidia/thinkingmachines/inkling-2-small" }.vendorHint)
        assertEquals("qwen", modelsDev.single { it.rawId == "nvidia/qwen/qwen-image" }.vendorHint)
        assertEquals("nvidia", modelsDev.single { it.rawId == "nvidia/nvidia/studiovoice" }.vendorHint)
        assertTrue(result.models.filter { it.vendorId == "mistral" }.all { it.displayName.startsWith("Mistral") })
        assertNull(links[SourceId.OPENROUTER to "~deepseek/deepseek-v4-flash-latest"])
    }

    @Test
    fun `真实 HF 窗口保留草稿证据以及完整 FP8 主权重`() {
        val source = HuggingFaceSource(client)
        val items = source.parseArrayStream(fixture("hf-window.json").reader(), "deepseek-ai", now)
        assertEquals(20, items.size)
        assertEquals(12, items.count { it.artifactKind == ArtifactKind.DRAFT })
        assertEquals(2, items.count { it.artifactKind == ArtifactKind.BUNDLED_ACCELERATION })
        assertTrue(items.filter { it.artifactKind == ArtifactKind.DRAFT }.all { it.artifactEvidence != null })
        val full = source.parseArrayStream("[${fixture("hf-base.json")}]".reader(), "deepseek-ai", now).single()
        assertEquals(ArtifactKind.MODEL, full.artifactKind)
        assertTrue(full.artifactEvidence.orEmpty().contains("DeepseekV4ForCausalLM"))
        val draft = source.parseArrayStream("[${fixture("hf-draft.json")}]".reader(), "deepseek-ai", now).single()
        assertEquals(ArtifactKind.DRAFT, draft.artifactKind)
        assertTrue(draft.artifactEvidence.orEmpty().contains("Qwen3DSparkModel"))
        val renamed = fixture("hf-draft.json").replace("dflash_qwen3_14b_block7", "candidate-14b")
        assertEquals(ArtifactKind.DRAFT, source.parseArrayStream("[$renamed]".reader(), "deepseek-ai", now).single().artifactKind)
        val result = IdentityResolver.resolve(items + full, emptyList(), now)
        assertTrue(result.models.all { it.vendorId == "deepseek" && !it.displayName.contains("dspark", true) })
        assertNull(result.observationToModelId[SourceId.HF to draft.rawId])
        assertEquals(
            result.observationToModelId[SourceId.HF to full.rawId],
            result.observationToModelId[SourceId.HF to "deepseek-ai/DeepSeek-V4-Flash-DSpark"],
        )
    }

    @Test
    fun `按 24 家开发商区分同名模型 价格不跨服务拼接`() {
        val hints = mapOf(
            "anthropic" to "claude", "openai" to "gpt", "google" to "gemini", "xai" to "grok",
            "meta" to "llama", "mistral" to "mistral", "amazon" to "nova", "cohere" to "command",
            "microsoft" to "phi", "nvidia" to "nemotron", "perplexity" to "sonar", "ai2" to "olmo",
            "qwen" to "qwen", "deepseek" to "deepseek", "kimi" to "kimi", "glm" to "glm",
            "tencent" to "hunyuan", "step" to "step", "minimax" to "minimax", "bytedance" to "doubao",
            "baidu" to "ernie", "baichuan" to "baichuan", "yi" to "yi", "iflytek" to "spark",
        )
        assertEquals(Vendors.all.map { it.id }.toSet(), hints.keys)
        hints.forEach { (developer, family) ->
            val ambiguous = RawObservation(SourceId.MODELS_DEV, "mistral/candidate-1", "mistral", "Test")
            assertEquals(developer, ObservationRules.vendor(ambiguous.copy(
                familyHint = family,
                rawId = "mistral/$family-1",
            )))
            assertEquals(developer, ObservationRules.vendor(ambiguous.copy(canonicalModelId = "$developer/candidate-1")))
        }
        val input = RawObservation(SourceId.MODELS_DEV, "zai/glm-5.4", "glm", "GLM", inputPricePerM = 1.0)
        val output = RawObservation(SourceId.MODELS_DEV, "mistral/glm-5.4", "mistral", "GLM", outputPricePerM = 15.0)
        val unrelated = RawObservation(SourceId.HF, "Qwen/glm-5.4", "Qwen", "glm-5.4")
        val unknownA = RawObservation(SourceId.MODELS_DEV, "mistral/unnamed", "mistral", "Unnamed")
        val unknownB = unknownA.copy(rawId = "nvidia/unnamed", vendorHint = "nvidia")
        val result = IdentityResolver.resolve(listOf(input, output, unrelated, unknownA, unknownB), emptyList(), now)
        val glm = result.models.single { it.vendorId == "glm" }
        assertEquals("zai", glm.pricingService)
        assertEquals(1.0, glm.inputPricePerM!!, 0.0)
        assertNull(glm.outputPricePerM)
        assertNotEquals(glm.id, result.models.single { it.vendorId == "qwen" }.id)
        assertEquals(2, result.models.count { it.vendorId == "other" })
    }
}
