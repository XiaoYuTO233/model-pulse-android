package com.yeah.modelpulse.data.resolve

import com.yeah.modelpulse.domain.model.Vendors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderAliasMapTest {

    @Test
    fun `24 家厂商标准 ID 全部可归一`() {
        Vendors.all.forEach { vendor ->
            assertEquals(vendor.id, ProviderAliasMap.normalize(vendor.id))
            assertTrue(ProviderAliasMap.isTrackedVendor(vendor.id))
        }
    }

    @Test
    fun `常见多源别名正确映射`() {
        val cases = mapOf(
            "anthropic" to "anthropic",
            "anth" to "anthropic",
            "oai" to "openai",
            "goog" to "google",
            "x-ai" to "xai",
            "meta-llama" to "meta",
            "meta-models" to "meta",
            "mis" to "mistral",
            "amazon-bedrock" to "amazon",
            "allenai" to "ai2",
            "alibaba-cn" to "qwen",
            "deepseek-ai" to "deepseek",
            "deep" to "deepseek",
            "moonshotai-cn" to "kimi",
            "moon" to "kimi",
            "z-ai" to "glm",
            "zai" to "glm",
            "THUDM" to "glm",
            "hy" to "tencent",
            "stepfun-ai" to "step",
            "MiniMaxAI" to "minimax",
            "volcengine" to "bytedance",
            "01-ai" to "yi",
            "xfyun" to "iflytek",
        )
        cases.forEach { (raw, expected) ->
            assertEquals("alias=$raw", expected, ProviderAliasMap.normalize(raw))
        }
    }

    @Test
    fun `未知厂商归为 other`() {
        assertEquals(ProviderAliasMap.OTHER_VENDOR_ID, ProviderAliasMap.normalize("prism-ml"))
        assertEquals(ProviderAliasMap.OTHER_VENDOR_ID, ProviderAliasMap.normalize(""))
        assertEquals(ProviderAliasMap.OTHER_VENDOR_ID, ProviderAliasMap.normalize(null))
        assertFalse(ProviderAliasMap.isTrackedVendor(ProviderAliasMap.OTHER_VENDOR_ID))
    }
}
