package com.yeah.modelpulse.data.resolve

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BadgeCalculatorTest {
    private val nowMs = 1_798_200_000_000L
    private val dayMs = 24L * 60 * 60 * 1000

    private fun sampleModel(
        id: String = "openai/gpt|v6|",
        sortTs: Long = nowMs - 2 * dayMs,
        stage: String = ReleaseStage.GA,
        snapshot: String? = "20261224",
        sources: Set<String> = setOf(SourceId.OPENROUTER),
    ) = ResolvedModel(
        id = id,
        vendorId = "openai",
        displayName = "GPT-6",
        family = "gpt",
        modality = Modality.LLM,
        isOpenWeight = false,
        releaseStage = stage,
        announcedAt = null,
        apiAvailableAt = sortTs,
        weightsReleasedAt = null,
        datePrecision = DatePrecision.SECOND,
        sortTimestamp = sortTs,
        latestSnapshotTag = snapshot,
        latestSnapshotAt = sortTs,
        contextLength = 128_000,
        inputPricePerM = 1.0,
        outputPricePerM = 4.0,
        capabilities = emptySet(),
        sources = sources,
        sourceUrl = null,
        firstSeenAt = nowMs,
    )

    @Test
    fun `首次安装同步不标 NEW`() {
        assertNull(
            BadgeCalculator.computeBadge(
                model = sampleModel(),
                isInitialAppSync = true,
                firstSyncSources = setOf(SourceId.OPENROUTER),
                existingModels = emptyMap(),
                nowMs = nowMs,
            ),
        )
    }

    @Test
    fun `新开启数据源的首次同步不标 NEW`() {
        assertNull(
            BadgeCalculator.computeBadge(
                model = sampleModel(sources = setOf(SourceId.HF)),
                isInitialAppSync = false,
                firstSyncSources = setOf(SourceId.HF),
                existingModels = emptyMap(),
                nowMs = nowMs,
            ),
        )
    }

    @Test
    fun `超过 30 天的回填老模型不标 NEW`() {
        assertNull(
            BadgeCalculator.computeBadge(
                model = sampleModel(sortTs = nowMs - 45 * dayMs),
                isInitialAppSync = false,
                firstSyncSources = emptySet(),
                existingModels = emptyMap(),
                nowMs = nowMs,
            ),
        )
    }

    @Test
    fun `30 天内新模型标 NEW`() {
        assertEquals(
            BadgeType.NEW,
            BadgeCalculator.computeBadge(
                model = sampleModel(sortTs = nowMs - 3 * dayMs),
                isInitialAppSync = false,
                firstSyncSources = emptySet(),
                existingModels = emptyMap(),
                nowMs = nowMs,
            ),
        )
    }

    @Test
    fun `已知模型出现新快照或 PREVIEW 转 GA 标 UPDATED`() {
        val prev = mapOf(
            "openai/gpt|v6|" to PreviousModelSnapshot("openai/gpt|v6|", ReleaseStage.PREVIEW, "20261201"),
        )
        assertEquals(
            BadgeType.UPDATED,
            BadgeCalculator.computeBadge(
                model = sampleModel(stage = ReleaseStage.GA, snapshot = "20261224"),
                isInitialAppSync = false,
                firstSyncSources = emptySet(),
                existingModels = prev,
                nowMs = nowMs,
            ),
        )
        assertNull(
            BadgeCalculator.computeBadge(
                model = sampleModel(stage = ReleaseStage.PREVIEW, snapshot = "20261201"),
                isInitialAppSync = false,
                firstSyncSources = emptySet(),
                existingModels = prev,
                nowMs = nowMs,
            ),
        )
    }
}
