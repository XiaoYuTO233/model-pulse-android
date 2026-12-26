package com.yeah.modelpulse.data.repository

import com.yeah.modelpulse.data.resolve.BadgeType
import com.yeah.modelpulse.data.resolve.RawObservation
import com.yeah.modelpulse.data.resolve.SourceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class CatalogProjectionTest {
    private val now = Instant.parse("2026-12-26T00:00:00Z").toEpochMilli()

    @Test
    fun `滚动服务别名换绑保留原型号原报价与收藏`() {
        val offer = RawObservation(
            SourceId.MODELS_DEV, "deepseek/deepseek-flash", "deepseek", "DeepSeek V4 Flash",
            canonicalModelId = "deepseek/deepseek-v4-flash", announcedAt = now, inputPricePerM = 1.0,
        )
        val first = projectCatalog(emptyList(), emptyMap(), emptyList(), now, listOf(offer))
        val starred = first.models.single().copy(isStarred = true)
        val rebound = offer.copy(
            rawName = "DeepSeek V4.1 Flash",
            canonicalModelId = "deepseek/deepseek-v4.1-flash",
            announcedAt = now + 1000,
            inputPricePerM = 2.0,
        )
        val second = projectCatalog(
            first.observations, mapOf(starred.id to starred), first.aliases, now + 1000,
            listOf(rebound), calculateBadges = true,
        )
        assertEquals(2, second.models.size)
        val old = second.models.single { it.id == starred.id }
        assertTrue(old.isStarred)
        assertEquals(1.0, old.inputPricePerM!!, 0.0)
        val current = second.models.single { it.id != starred.id }
        assertFalse(current.isStarred)
        assertEquals(2.0, current.inputPricePerM!!, 0.0)
        assertTrue(second.models.none { it.badge != null })
        assertEquals(now, second.observations.single { it.modelId == old.id }.lastSeenAt)
    }

    @Test
    fun `已同步来源的真实新模型可标 NEW 新开启源和托管记录受保护`() {
        val hf = RawObservation(
            SourceId.HF, "Qwen/Qwen3-8B", "Qwen", "Qwen3-8B", weightsReleasedAt = now,
        )
        val official = RawObservation(
            SourceId.MODELS_DEV, "zai/glm-5.4", "glm", "GLM-5.4", announcedAt = now,
        )
        val hosted = RawObservation(
            SourceId.MODELS_DEV, "mistral/deepseek-v4.1-pro", "mistral", "DeepSeek V4.1 Pro", announcedAt = now,
            canonicalModelId = "deepseek/deepseek-v4.1-pro",
        )
        val output = projectCatalog(
            emptyList(), emptyMap(), emptyList(), now, listOf(hf, official, hosted),
            firstSyncSources = setOf(SourceId.HF), calculateBadges = true,
        )
        assertNull(output.models.single { it.vendorId == "qwen" }.badge)
        assertEquals(BadgeType.NEW, output.models.single { it.vendorId == "glm" }.badge)
        assertNull(output.models.single { it.vendorId == "deepseek" }.badge)
    }
}
