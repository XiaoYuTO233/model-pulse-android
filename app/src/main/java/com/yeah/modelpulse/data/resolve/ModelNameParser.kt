package com.yeah.modelpulse.data.resolve

/**
 * 模型名称结构化解析结果。
 *
 * [structuredKey] 与词序无关，格式为 `{sortedFamilyWords}|v{version}|{sizes}`，
 * 如 `claude+sonnet|v3.7|`、`qwen|v4|35b-a3b`。
 */
data class ParsedModelName(
    val familyWords: Set<String>,
    val version: String,
    val sizes: List<String>,
    val structuredKey: String,
    val snapshotTag: String?,
    val releaseStage: String,
    val extractedCapabilities: Set<String>,
    val isVariantSuffix: Boolean,
)

/**
 * v1.3 第 5.3 节：将各源异构模型名解析为结构化键。
 * 纯函数实现，无外部依赖。
 */
object ModelNameParser {

    private val platformSuffixes = setOf("free", "batch", "extended", "beta", "nitro", "thinking", "exacto", "online", "tee")

    private val noiseTokens = setOf("instruct", "chat", "it", "hf", "latest", "think", "thinking")

    private val previewTokens = setOf("preview", "beta")
    private val experimentalTokens = setOf("exp", "experimental", "alpha")

    // 20230101 / 20261224
    private val fullDateCompactRegex = Regex("""(?:^|[-_])(20[12]\d(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\d|3[01]))(?=$|[-_])""")
    // 2025-02-19
    private val fullDateDashedRegex = Regex("""(?:^|[-_])(20[12]\d-(?:0[1-9]|1[0-2])-(?:0[1-9]|[12]\d|3[01]))(?=$|[-_])""")
    // 末尾短日期：-05-06 或 -0905（月 01~12，日 01~31）
    private val shortDateDashedEndRegex = Regex("""[-_]((?:0[1-9]|1[0-2])-(?:0[1-9]|[12]\d|3[01]))$""")
    private val shortDateCompactEndRegex = Regex("""[-_]((?:0[1-9]|1[0-2])(?:0[1-9]|[12]\d|3[01]))$""")

    // 尺寸 token：35b, 1.8b, 235b, a3b, a22b, e4b, 128k（避免误把 4o 当尺寸）
    private val sizeTokenRegex = Regex("""^(?:[ae]?\d+(?:\.\d+)?b|\d+(?:\.\d+)?[mk])$""")
    // 纯数字版本片段：1~2 位整数，或带小数点版本号如 3.7, 4.1, 2.5
    private val pureVersionTokenRegex = Regex("""^\d{1,2}(?:\.\d{1,2}){0,2}$""")
    // 显式 v 前缀版本号：v3, v3.2, v4.1
    private val vPrefixedVersionRegex = Regex("""^v(\d{1,2}(?:\.\d{1,2}){0,2})$""")
    // 厂商/系列名紧跟版本号（字母长度 >= 2，避免把 r1/o1/o3/k2 拆散）：qwen4, llama3, hy4.1, gemma2, glm4.5
    private val familyWithVersionRegex = Regex("""^([a-z]{2,})(\d{1,2}(?:\.\d{1,2})?)$""")

    fun parse(rawInput: String): ParsedModelName {
        var text = rawInput.trim().lowercase()

        // 1) 剥离平台后缀（如 :thinking, :free, :beta）
        val extractedCaps = mutableSetOf<String>()
        var isVariant = false
        var stage = ReleaseStage.GA
        val colonIdx = text.indexOf(':')
        if (colonIdx >= 0) {
            val suffix = text.substring(colonIdx + 1)
            text = text.substring(0, colonIdx)
            if (suffix in platformSuffixes) {
                isVariant = true
                if (suffix == "thinking") extractedCaps += "reasoning"
                if (suffix == "beta") stage = ReleaseStage.PREVIEW
            }
        }

        // 2) 去掉前缀厂商段（如 anthropic/..., Qwen/..., amazon.nova-...）
        if ('/' in text) {
            text = text.substringAfterLast('/')
        }
        // 去掉 models.dev / Bedrock 常见厂商点前缀（如 amazon.nova-pro -> nova-pro）
        if (text.startsWith("amazon.") || text.startsWith("anthropic.") || text.startsWith("meta.")) {
            text = text.substringAfter('.')
        }

        // 3) 抽取日期快照（不进 structuredKey）
        var snapshotTag: String? = null
        fun extractSnapshot(regex: Regex) {
            if (snapshotTag != null) return
            val match = regex.find(text) ?: return
            snapshotTag = match.groupValues[1]
            text = text.removeRange(match.range)
        }
        extractSnapshot(fullDateDashedRegex)
        extractSnapshot(fullDateCompactRegex)
        extractSnapshot(shortDateDashedEndRegex)
        extractSnapshot(shortDateCompactEndRegex)

        // 4) 分词并分类
        val rawTokens = text.split(Regex("""[-_\s/]+""")).filter { it.isNotBlank() }

        val familyWords = mutableListOf<String>()
        val versionParts = mutableListOf<String>()
        val sizes = mutableListOf<String>()

        var i = 0
        while (i < rawTokens.size) {
            val token = rawTokens[i]
            when {
                token in experimentalTokens -> {
                    stage = ReleaseStage.EXPERIMENTAL
                }
                token in previewTokens -> {
                    if (stage != ReleaseStage.EXPERIMENTAL) stage = ReleaseStage.PREVIEW
                }
                token in noiseTokens -> {
                    if (token == "thinking" || token == "think") extractedCaps += "reasoning"
                }
                sizeTokenRegex.matches(token) -> {
                    sizes += token
                }
                vPrefixedVersionRegex.matches(token) -> {
                    val v = vPrefixedVersionRegex.matchEntire(token)!!.groupValues[1]
                    if (versionParts.isEmpty()) versionParts += v else familyWords += token
                }
                pureVersionTokenRegex.matches(token) -> {
                    // 连续的纯数字段合并成版本号（如 [3, 7] -> 3.7；[4, 6] -> 4.6）
                    if (versionParts.isEmpty()) {
                        val merged = mutableListOf(token)
                        while (i + 1 < rawTokens.size && pureVersionTokenRegex.matches(rawTokens[i + 1])) {
                            // 仅在前面没有小数点时继续拼接，避免把两个无关数字拼一起
                            if ('.' in merged.last()) break
                            i++
                            merged += rawTokens[i]
                        }
                        versionParts += merged.joinToString(".")
                    } else {
                        familyWords += token
                    }
                }
                familyWithVersionRegex.matches(token) -> {
                    val m = familyWithVersionRegex.matchEntire(token)!!
                    val word = m.groupValues[1]
                    val ver = m.groupValues[2]
                    // 防止像 "gpt4o" 不匹配（它末尾是字母），只匹配 letters+digits
                    familyWords += word
                    if (versionParts.isEmpty()) {
                        versionParts += ver
                    } else {
                        familyWords += ver
                    }
                }
                else -> {
                    familyWords += token
                }
            }
            i++
        }

        val uniqueSortedFamily = familyWords.toSortedSet()
        val version = versionParts.firstOrNull().orEmpty()
        val sizePart = sizes.joinToString("-")
        val structuredKey = buildString {
            append(uniqueSortedFamily.joinToString("+"))
            append('|')
            if (version.isNotEmpty()) {
                append('v')
                append(version)
            }
            append('|')
            append(sizePart)
        }

        return ParsedModelName(
            familyWords = uniqueSortedFamily,
            version = version,
            sizes = sizes,
            structuredKey = structuredKey,
            snapshotTag = snapshotTag,
            releaseStage = stage,
            extractedCapabilities = extractedCaps,
            isVariantSuffix = isVariant,
        )
    }
}
