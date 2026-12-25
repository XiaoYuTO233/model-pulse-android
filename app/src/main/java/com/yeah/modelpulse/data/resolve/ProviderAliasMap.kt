package com.yeah.modelpulse.data.resolve

/**
 * 24 家主流 AI 厂商别名归一化映射（覆盖 OpenRouter / models.dev / Timeline / HF）。
 * 不在 24 家内的统一归为 [OTHER_VENDOR_ID]。
 */
object ProviderAliasMap {
    const val OTHER_VENDOR_ID = "other"

    private val aliasToVendor: Map<String, String> = buildMap {
        fun add(vendorId: String, vararg aliases: String) {
            put(vendorId, vendorId)
            aliases.forEach { put(it.lowercase(), vendorId) }
        }

        // 海外 12 家
        add("anthropic", "claude", "anth")
        add("openai", "oai")
        add("google", "deepmind", "gemini", "goog", "gemma")
        add("xai", "x-ai", "grok")
        add("meta", "meta-llama", "meta-models", "facebook", "llama")
        add("mistral", "mistralai", "mis")
        add("amazon", "aws", "nova", "amazon-bedrock")
        add("cohere", "cohereforai", "coherelabs", "command")
        add("microsoft", "phi")
        add("nvidia", "nemotron")
        add("perplexity", "sonar")
        add("ai2", "allenai", "olmo")

        // 国产 12 家
        add("qwen", "alibaba", "alibaba-cn", "dashscope")
        add("deepseek", "deepseek-ai", "deep")
        add("kimi", "moonshot", "moonshotai", "moonshotai-cn", "moon")
        add("glm", "z-ai", "zai", "zai-org", "zhipu", "zhipuai", "thudm")
        add("tencent", "hunyuan", "hy")
        add("step", "stepfun", "stepfun-ai")
        add("minimax", "minimaxai", "abab", "mini")
        add("bytedance", "bytedance-seed", "doubao", "seed", "volcengine")
        add("baidu", "ernie", "qianfan")
        add("baichuan", "baichuan-inc")
        add("yi", "01-ai", "01ai")
        add("iflytek", "spark", "xfyun")
    }

    /**
     * models.dev 一方白名单（跳过 Bedrock/Azure/推理云等转售重复条目）。
     * `amazon-bedrock` 特殊处理：仅保留以 `amazon.` 开头的模型。
     */
    val modelsDevFirstPartyKeys: Set<String> = setOf(
        "anthropic",
        "openai",
        "google",
        "xai",
        "meta",
        "mistral",
        "amazon-bedrock",
        "cohere",
        "nvidia",
        "perplexity",
        "alibaba",
        "alibaba-cn",
        "deepseek",
        "moonshotai",
        "moonshotai-cn",
        "zai",
        "zhipuai",
        "stepfun",
        "minimax",
        "volcengine",
    )

    fun normalize(rawVendor: String?): String {
        val cleaned = rawVendor?.trim()?.lowercase()?.removePrefix("@") ?: return OTHER_VENDOR_ID
        if (cleaned.isEmpty()) return OTHER_VENDOR_ID
        aliasToVendor[cleaned]?.let { return it }
        // 兼容带斜杠或连字符前缀（如 "meta-llama/..."）
        val head = cleaned.substringBefore('/')
        return aliasToVendor[head] ?: OTHER_VENDOR_ID
    }

    fun isTrackedVendor(vendorId: String): Boolean = vendorId != OTHER_VENDOR_ID
}
