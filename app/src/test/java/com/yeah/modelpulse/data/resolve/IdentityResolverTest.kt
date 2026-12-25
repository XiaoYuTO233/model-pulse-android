package com.yeah.modelpulse.data.resolve

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IdentityResolverTest {

    private val nowMs = 1_798_200_000_000L // 2026-12-25 左右

    @Test
    fun `OpenRouter 与 models_dev 通过结构化键合并并按优先级融合字段`() {
        val obs = listOf(
            RawObservation(
                source = SourceId.OPENROUTER,
                rawId = "anthropic/claude-3.7-sonnet:thinking",
                vendorHint = "anthropic",
                rawName = "Anthropic: Claude 3.7 Sonnet (Thinking)",
                canonicalSlugHint = "anthropic/claude-3.7-sonnet-20250219",
                apiAvailableAt = 1_740_000_000_000L,
                datePrecision = DatePrecision.SECOND,
                contextLength = 200_000,
                inputPricePerM = 3.0,
                outputPricePerM = 15.0,
                capabilities = setOf("vision"),
                isOpenWeight = false,
                firstSeenAt = nowMs,
            ),
            RawObservation(
                source = SourceId.MODELS_DEV,
                rawId = "claude-3-7-sonnet-20250219",
                vendorHint = "anthropic",
                rawName = "Claude 3.7 Sonnet",
                familyHint = "claude-sonnet",
                announcedAt = 1_739_923_200_000L,
                datePrecision = DatePrecision.DAY,
                contextLength = 200_000,
                inputPricePerM = 3.0,
                outputPricePerM = 15.0,
                capabilities = setOf("tools"),
                isOpenWeight = false,
                firstSeenAt = nowMs,
            ),
        )

        val res = IdentityResolver.resolve(obs, emptyList(), nowMs)
        assertEquals(1, res.models.size)
        val model = res.models.first()
        assertEquals("anthropic/claude+sonnet|v3.7|", model.id)
        // models.dev 名称优先
        assertEquals("Claude 3.7 Sonnet", model.displayName)
        // 能力并集（含 :thinking 推导出的 reasoning）
        assertEquals(setOf("vision", "tools", "reasoning"), model.capabilities)
        // sortTimestamp 取最早的有效公开时间（announcedAt < apiAvailableAt）
        assertEquals(1_739_923_200_000L, model.sortTimestamp)
        assertEquals(DatePrecision.DAY, model.datePrecision)
        assertEquals(setOf(SourceId.OPENROUTER, SourceId.MODELS_DEV), model.sources)
    }

    @Test
    fun `HF 仓库 ID 相等可跨异构命名强证据合并`() {
        val obs = listOf(
            RawObservation(
                source = SourceId.OPENROUTER,
                rawId = "tencent/hy4.1-flash",
                vendorHint = "tencent",
                rawName = "Tencent: Hy4.1 flash",
                hfRepoId = "tencent/Hy4.1-flash",
                apiAvailableAt = 1_798_084_902_000L,
                isOpenWeight = true,
                firstSeenAt = nowMs,
            ),
            RawObservation(
                source = SourceId.HF,
                rawId = "tencent/Hy4.1-flash",
                vendorHint = "tencent",
                rawName = "tencent/Hy4.1-flash",
                hfRepoId = "tencent/Hy4.1-flash",
                weightsReleasedAt = 1_798_000_000_000L,
                isOpenWeight = true,
                firstSeenAt = nowMs,
            ),
        )

        val res = IdentityResolver.resolve(obs, emptyList(), nowMs)
        assertEquals(1, res.models.size)
        assertTrue(res.models.first().isOpenWeight)
        assertEquals(setOf(SourceId.OPENROUTER, SourceId.HF), res.models.first().sources)
    }

    @Test
    fun `别名表存在时保持原 modelId 稳定不变`() {
        val obs = listOf(
            RawObservation(
                source = SourceId.OPENROUTER,
                rawId = "openai/gpt-6.2-cyber",
                vendorHint = "openai",
                rawName = "OpenAI: GPT-6.2 Cyber",
                apiAvailableAt = 1_797_888_342_000L,
                firstSeenAt = nowMs,
            ),
        )
        val existing = listOf(
            ExistingAlias(
                source = SourceId.OPENROUTER,
                rawId = "openai/gpt-6.2-cyber",
                modelId = "openai/legacy-stable-id",
                origin = AliasOrigin.RULE,
                modelFirstSeenAt = nowMs - 10_000L,
            ),
        )

        val res = IdentityResolver.resolve(obs, existing, nowMs)
        assertEquals(1, res.models.size)
        assertEquals("openai/legacy-stable-id", res.models.first().id)
    }

    @Test
    fun `非法时间戳与负价格会被过滤`() {
        val obs = listOf(
            RawObservation(
                source = SourceId.OPENROUTER,
                rawId = "openai/test-model",
                vendorHint = "openai",
                rawName = "Test Model",
                apiAvailableAt = 1_000_000_000L, // 早于 2018
                inputPricePerM = -1.0,
                outputPricePerM = -1.0,
                firstSeenAt = nowMs,
            ),
        )

        val res = IdentityResolver.resolve(obs, emptyList(), nowMs)
        val m = res.models.first()
        assertEquals(null, m.apiAvailableAt)
        assertEquals(nowMs, m.sortTimestamp) // 回退到 firstSeenAt
        assertEquals(null, m.inputPricePerM)
        assertEquals(null, m.outputPricePerM)
    }

    @Test
    fun `手动拆分标记的观测不会被规则重新合并`() {
        val obs = listOf(
            RawObservation(
                source = SourceId.OPENROUTER,
                rawId = "anthropic/claude-3.7-sonnet",
                vendorHint = "anthropic",
                rawName = "Claude 3.7 Sonnet",
                apiAvailableAt = nowMs - 10_000L,
                firstSeenAt = nowMs,
            ),
            RawObservation(
                source = SourceId.MODELS_DEV,
                rawId = "claude-3-7-sonnet",
                vendorHint = "anthropic",
                rawName = "Claude 3.7 Sonnet",
                announcedAt = nowMs - 20_000L,
                firstSeenAt = nowMs,
            ),
        )
        val splitAlias = listOf(
            ExistingAlias(
                source = SourceId.MODELS_DEV,
                rawId = "claude-3-7-sonnet",
                modelId = "anthropic/split-models_dev-12345",
                origin = AliasOrigin.MANUAL,
                modelFirstSeenAt = nowMs,
            ),
        )
        val res = IdentityResolver.resolve(obs, splitAlias, nowMs)
        assertEquals(2, res.models.size)
    }
}
