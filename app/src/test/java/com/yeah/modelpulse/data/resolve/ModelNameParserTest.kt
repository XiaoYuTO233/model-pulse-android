package com.yeah.modelpulse.data.resolve

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelNameParserTest {

    @Test
    fun `表驱动验证 v1_3 结构化键示例`() {
        data class Case(
            val input: String,
            val expectedKey: String,
            val expectedSnapshot: String? = null,
            val expectedStage: String = ReleaseStage.GA,
            val expectedCaps: Set<String> = emptySet(),
        )

        val cases = listOf(
            Case(
                input = "anthropic/claude-3.7-sonnet-20250219:thinking",
                expectedKey = "claude+sonnet|v3.7|",
                expectedSnapshot = "20250219",
                expectedCaps = setOf("reasoning"),
            ),
            Case(
                input = "claude-3-7-sonnet-20250219",
                expectedKey = "claude+sonnet|v3.7|",
                expectedSnapshot = "20250219",
            ),
            Case(
                input = "claude-sonnet-4-6",
                expectedKey = "claude+sonnet|v4.6|",
            ),
            Case(
                input = "Qwen/Qwen4-35B-A3B",
                expectedKey = "qwen|v4|35b-a3b",
            ),
            Case(
                input = "qwen4-8b",
                expectedKey = "qwen|v4|8b",
            ),
            Case(
                input = "gemini-2.5-pro-preview-05-06",
                expectedKey = "gemini+pro|v2.5|",
                expectedSnapshot = "05-06",
                expectedStage = ReleaseStage.PREVIEW,
            ),
            Case(
                input = "gpt-4o",
                expectedKey = "4o+gpt||",
            ),
            Case(
                input = "tencent/hy4.1-flash-20261224",
                expectedKey = "flash+hy|v4.1|",
                expectedSnapshot = "20261224",
            ),
            Case(
                input = "deepseek/deepseek-v3.2-exp",
                expectedKey = "deepseek|v3.2|",
                expectedStage = ReleaseStage.EXPERIMENTAL,
            ),
            Case(
                input = "kimi-k2-0905",
                expectedKey = "k2+kimi||",
                expectedSnapshot = "0905",
            ),
        )

        cases.forEach { c ->
            val p = ModelNameParser.parse(c.input)
            assertEquals("key for ${c.input}", c.expectedKey, p.structuredKey)
            assertEquals("snapshot for ${c.input}", c.expectedSnapshot, p.snapshotTag)
            assertEquals("stage for ${c.input}", c.expectedStage, p.releaseStage)
            c.expectedCaps.forEach { cap ->
                assertTrue("cap $cap for ${c.input}", cap in p.extractedCapabilities)
            }
        }
    }

    @Test
    fun `不同尺寸模型不会产生相同结构化键`() {
        val a = ModelNameParser.parse("Qwen/Qwen4-35B-A3B")
        val b = ModelNameParser.parse("Qwen/Qwen4-8B-Instruct")
        assertTrue(a.structuredKey != b.structuredKey)
    }
}
