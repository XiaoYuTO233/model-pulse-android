package com.yeah.modelpulse.domain.model

enum class Region { OVERSEAS, DOMESTIC }

/**
 * 标准厂商定义（24 家）。
 *
 * @param color 仅用于左侧圆形字母头像的点缀色（ARGB）。
 */
data class Vendor(
    val id: String,
    val displayName: String,
    val region: Region,
    val series: String,
    val avatarLetter: String,
    val color: Long,
)

object Vendors {
    val all: List<Vendor> = listOf(
        // 海外 12 家
        Vendor("anthropic", "Anthropic", Region.OVERSEAS, "Claude", "A", 0xFFC2410C),
        Vendor("openai", "OpenAI", Region.OVERSEAS, "GPT, o 系列", "O", 0xFF10A37F),
        Vendor("google", "Google", Region.OVERSEAS, "Gemini, Gemma", "G", 0xFF4285F4),
        Vendor("xai", "xAI", Region.OVERSEAS, "Grok", "X", 0xFF525252),
        Vendor("meta", "Meta", Region.OVERSEAS, "Llama, Muse", "M", 0xFF0866FF),
        Vendor("mistral", "Mistral", Region.OVERSEAS, "Mistral, Codestral", "M", 0xFFF97316),
        Vendor("amazon", "Amazon", Region.OVERSEAS, "Nova", "A", 0xFFFF9900),
        Vendor("cohere", "Cohere", Region.OVERSEAS, "Command", "C", 0xFF39594D),
        Vendor("microsoft", "Microsoft", Region.OVERSEAS, "Phi", "M", 0xFF00A4EF),
        Vendor("nvidia", "NVIDIA", Region.OVERSEAS, "Nemotron", "N", 0xFF76B900),
        Vendor("perplexity", "Perplexity", Region.OVERSEAS, "Sonar", "P", 0xFF20808D),
        Vendor("ai2", "AI2", Region.OVERSEAS, "OLMo", "A", 0xFFF0529C),
        // 国产 12 家
        Vendor("qwen", "通义千问 (Qwen)", Region.DOMESTIC, "Qwen", "Q", 0xFF615CED),
        Vendor("deepseek", "DeepSeek", Region.DOMESTIC, "DeepSeek", "D", 0xFF4D6BFE),
        Vendor("kimi", "Kimi (月之暗面)", Region.DOMESTIC, "Kimi", "K", 0xFF1F2937),
        Vendor("glm", "GLM (智谱)", Region.DOMESTIC, "GLM", "G", 0xFF3859FF),
        Vendor("tencent", "腾讯 (混元)", Region.DOMESTIC, "Hunyuan / Hy", "腾", 0xFF0052D9),
        Vendor("step", "Step (阶跃星辰)", Region.DOMESTIC, "Step", "S", 0xFF0EA5E9),
        Vendor("minimax", "MiniMax", Region.DOMESTIC, "MiniMax", "M", 0xFFE11D48),
        Vendor("bytedance", "字节跳动 (豆包)", Region.DOMESTIC, "Doubao / Seed", "字", 0xFF325AB4),
        Vendor("baidu", "百度 (文心)", Region.DOMESTIC, "ERNIE", "百", 0xFF2932E1),
        Vendor("baichuan", "百川", Region.DOMESTIC, "Baichuan", "百", 0xFFEA580C),
        Vendor("yi", "零一万物 (Yi)", Region.DOMESTIC, "Yi", "零", 0xFF16A34A),
        Vendor("iflytek", "科大讯飞 (星火)", Region.DOMESTIC, "Spark", "讯", 0xFF1D4ED8),
    )

    private val byId = all.associateBy { it.id }

    fun byId(id: String): Vendor? = byId[id]

    fun inRegion(region: Region?): List<Vendor> =
        if (region == null) all else all.filter { it.region == region }
}
