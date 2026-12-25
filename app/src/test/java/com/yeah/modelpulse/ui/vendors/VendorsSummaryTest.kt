package com.yeah.modelpulse.ui.vendors

import com.yeah.modelpulse.data.local.ModelEntity
import com.yeah.modelpulse.data.resolve.DatePrecision
import com.yeah.modelpulse.data.resolve.Modality
import com.yeah.modelpulse.data.resolve.ReleaseStage
import com.yeah.modelpulse.domain.model.Region
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VendorsSummaryTest {

    private val dayMs = 24L * 60 * 60 * 1000
    private val nowMs = 1_798_200_000_000L

    private fun entity(id: String, vendorId: String, name: String, daysAgo: Int) = ModelEntity(
        id = id,
        vendorId = vendorId,
        displayName = name,
        family = null,
        modality = Modality.LLM,
        isOpenWeight = false,
        releaseStage = ReleaseStage.GA,
        announcedAt = null,
        apiAvailableAt = nowMs - daysAgo * dayMs,
        weightsReleasedAt = null,
        datePrecision = DatePrecision.SECOND,
        sortTimestamp = nowMs - daysAgo * dayMs,
        latestSnapshotTag = null,
        latestSnapshotAt = null,
        contextLength = 128_000,
        inputPricePerM = null,
        outputPricePerM = null,
        capabilities = "",
        sources = "openrouter",
        sourceUrl = null,
        aiSummaryZh = null,
        firstSeenAt = nowMs,
        badge = null,
        isStarred = false,
    )

    @Test
    fun `按最近发布时间排序并正确计算距上次发布天数`() {
        val models = listOf(
            entity("qwen/a", "qwen", "Qwen4-35B", daysAgo = 5),
            entity("qwen/b", "qwen", "Qwen4-Max", daysAgo = 1),
            entity("openai/a", "openai", "GPT-6.2", daysAgo = 3),
        )

        val all = VendorsViewModel.buildSummaries(models, null, nowMs)
        assertEquals(24, all.size)
        // 最近发布（1天前）的通义千问排第一，其次 OpenAI（3天前）
        assertEquals("qwen", all[0].vendor.id)
        assertEquals(2, all[0].modelCount)
        assertEquals("Qwen4-Max", all[0].latestModelName)
        assertEquals(1, all[0].daysSinceLastRelease)

        assertEquals("openai", all[1].vendor.id)
        assertEquals(1, all[1].modelCount)
        assertEquals(3, all[1].daysSinceLastRelease)

        // 无数据的厂商排在后面且 daysSinceLastRelease 为 null
        assertNull(all.last().daysSinceLastRelease)

        // 分区筛选
        assertEquals(12, VendorsViewModel.buildSummaries(models, Region.OVERSEAS, nowMs).size)
        assertEquals(12, VendorsViewModel.buildSummaries(models, Region.DOMESTIC, nowMs).size)
    }
}
