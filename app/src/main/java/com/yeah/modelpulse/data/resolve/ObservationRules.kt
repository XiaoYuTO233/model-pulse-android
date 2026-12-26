package com.yeah.modelpulse.data.resolve

object ArtifactKind {
    const val MODEL = "MODEL"
    const val DRAFT = "DRAFT"
    const val BUNDLED_ACCELERATION = "BUNDLED_ACCELERATION"
    const val QUANTIZED = "QUANTIZED"
    const val ADAPTER = "ADAPTER"
    const val DERIVATIVE = "DERIVATIVE"
    const val ROUTING_ALIAS = "ROUTING_ALIAS"
    const val OUT_OF_SCOPE = "OUT_OF_SCOPE"
}

object ObservationRules {
    private val families = mapOf(
        "anthropic" to "claude", "openai" to "gpt|o[134](?=[-_.]|$)|text-embedding|dall-e|whisper",
        "google" to "gemini|gemma|nano-banana|lyria|imagen|veo|learnlm",
        "xai" to "grok", "meta" to "llama|muse",
        "mistral" to "mistral|ministral|magistral|codestral|devstral|voxtral|pixtral",
        "amazon" to "nova|titan", "cohere" to "command|aya|north",
        "microsoft" to "phi|mai", "nvidia" to "nemotron",
        "perplexity" to "sonar", "ai2" to "olmo|molmo|tulu|olmocr",
        "qwen" to "qwen|tongyi|qwq|qvq", "deepseek" to "deepseek",
        "kimi" to "kimi", "glm" to "glm(?:v)?|cogview|cogvideo",
        "tencent" to "hunyuan|hy(?=[0-9])", "step" to "step|stepaudio",
        "minimax" to "minimax|abab|hailuo", "bytedance" to "doubao|seed|coze",
        "baidu" to "ernie", "baichuan" to "baichuan", "yi" to "yi",
        "iflytek" to "spark",
    ).mapValues { (_, names) -> Regex("^(?:$names)(?=[0-9._-]|$)", RegexOption.IGNORE_CASE) }
    private val legacyDraft = Regex(
        """(?i)^(?:eagle3|dflash|dspark)[-_](?:gemma\d+|qwen\d+(?:\.\d+)?)[-_]\d+b[-_](?:ttt|block)\d+$""",
    )
    private val bundled = Regex("""(?i)^deepseek-v4(?:\.\d+)?-(?:pro|flash)-dspark$""")
    private val quantizedName = Regex(
        """(?i)(?:[-_.])(?:gguf|awq|gptq|fp8|fp4|nvfp4|int4|int8|nf4|mlx|bnb|exl2|4bit|8bit|onnx|tflite|coreml)(?:$|[-_.])""",
    )
    private val draftArchitectures = Regex(
        """(?i)^(?:[a-z0-9]+)?(?:eagle(?:3)?|dflash|dspark)(?:model|forcausallm)$""",
    )
    private val draftTags = setOf("eagle3", "dflash", "dspark", "speculative-draft", "draft-model")
    private val derivedTags = mapOf(
        "quantized" to ArtifactKind.QUANTIZED,
        "adapter" to ArtifactKind.ADAPTER,
        "finetune" to ArtifactKind.DERIVATIVE,
        "merge" to ArtifactKind.DERIVATIVE,
    )

    fun service(obs: RawObservation): String? = when (obs.source) {
        SourceId.MODELS_DEV -> if ('/' in obs.rawId) obs.rawId.substringBefore('/') else obs.vendorHint
        SourceId.OPENROUTER -> SourceId.OPENROUTER
        else -> null
    }

    fun vendor(obs: RawObservation): String {
        val declared = ProviderAliasMap.normalize(obs.vendorHint)
        if (obs.source == SourceId.MODELS_DEV) {
            // canonical_model_id 是原始型号引用，命名空间即使超出跟踪清单也不能回退为托管服务。
            obs.canonicalModelId?.takeIf(::isNamespacedId)?.let {
                return ProviderAliasMap.normalize(it.substringBefore('/'))
            }
            val id = modelInput(obs)
            val namespace = id.takeIf(::isNamespacedId)?.substringBefore('/')
                ?: id.substringBefore('.').takeIf { id.startsWith("amazon.", ignoreCase = true) }
            val namespaceVendor = namespace?.let(ProviderAliasMap::normalize)
            val familyVendor = familyOwner(obs.familyHint)
            val slug = id.substringAfterLast('/')
            val idVendor = familyOwner(slug) ?: developerPrefixedSlug(slug)?.first
            // 旧缓存没有 canonical_model_id。优先采用一致的型号/系列证据。
            if (namespaceVendor == ProviderAliasMap.OTHER_VENDOR_ID) return namespaceVendor
            return listOfNotNull(namespaceVendor, familyVendor, idVendor).distinct().singleOrNull()
                ?: ProviderAliasMap.OTHER_VENDOR_ID
        }
        val linked = ProviderAliasMap.normalize(obs.hfRepoId?.takeIf(::isNamespacedId))
        if (declared != ProviderAliasMap.OTHER_VENDOR_ID || linked == ProviderAliasMap.OTHER_VENDOR_ID ||
            obs.source == SourceId.HF) return declared
        val linkKey = ModelNameParser.parse(checkNotNull(obs.hfRepoId)).structuredKey
        val modelKey = ModelNameParser.parse(modelInput(obs)).structuredKey
        return if (linkKey != "||" && linkKey == modelKey) linked else declared
    }

    fun isFirstParty(obs: RawObservation, developer: String): Boolean =
        obs.source == SourceId.MODELS_DEV && developer != ProviderAliasMap.OTHER_VENDOR_ID &&
            ProviderAliasMap.normalize(service(obs)) == developer

    fun modelInput(obs: RawObservation): String = when (obs.source) {
        SourceId.TIMELINE -> obs.rawName
        SourceId.MODELS_DEV -> if (obs.rawId.substringBefore('/') in ProviderAliasMap.modelsDevServiceKeys) {
            obs.rawId.substringAfter('/')
        } else {
            obs.rawId
        }
        else -> obs.rawId
    }

    fun parse(obs: RawObservation): ParsedModelName {
        val canonical = obs.canonicalModelId?.takeIf(::isNamespacedId)
        val input = modelInput(obs)
        val developerSlug = if (obs.source == SourceId.MODELS_DEV) {
            developerPrefixedSlug(input.substringAfterLast('/'))?.second
        } else null
        val parsed = ModelNameParser.parse(canonical ?: developerSlug ?: input)
        if (obs.source == SourceId.OPENROUTER && parsed.snapshotTag == null) {
            val slug = obs.canonicalSlugHint?.takeIf {
                ProviderAliasMap.normalize(it.substringBefore('/')) == vendor(obs)
            }?.let(ModelNameParser::parse)
            if (slug?.structuredKey == parsed.structuredKey) return parsed.copy(snapshotTag = slug.snapshotTag)
        }
        // 原始服务别名可能含 preview/exp；有规范型号时也保留服务明确表明的预览阶段。
        if (canonical == null || !isFirstParty(obs, vendor(obs))) return parsed
        val serviceName = ModelNameParser.parse(modelInput(obs))
        return parsed.copy(
            releaseStage = minOf(parsed.releaseStage, serviceName.releaseStage, compareBy(ReleaseStage::rank)),
        )
    }

    fun artifact(obs: RawObservation): String = when {
        obs.source == SourceId.OPENROUTER && obs.rawId.startsWith('~') -> ArtifactKind.ROUTING_ALIAS
        obs.source == SourceId.MODELS_DEV && obs.canonicalModelId.isNullOrBlank() &&
            modelInput(obs).endsWith("-latest", ignoreCase = true) -> ArtifactKind.ROUTING_ALIAS
        obs.artifactKind != null -> obs.artifactKind
        obs.source == SourceId.HF -> classifyHf(obs.rawId, null, emptySet(), emptySet())
        else -> ArtifactKind.MODEL
    }

    fun classifyHf(id: String, pipeline: String?, tags: Set<String>, architectures: Set<String>): String {
        val name = id.substringAfter('/')
        val normalizedTags = tags.map(String::lowercase)
        if (architectures.any(draftArchitectures::matches) || legacyDraft.matches(name)) return ArtifactKind.DRAFT
        normalizedTags.firstNotNullOfOrNull { tag ->
            tag.takeIf { it.startsWith("base_model:") }?.split(':', limit = 3)
                ?.getOrNull(1)?.let(derivedTags::get)
        }?.let { return it }
        if (vendorForHf(id) == "deepseek" && bundled.matches(name) &&
            (pipeline == null || pipeline == "text-generation")) return ArtifactKind.BUNDLED_ACCELERATION
        if (normalizedTags.any { it in draftTags }) return ArtifactKind.DRAFT
        if (quantizedName.containsMatchIn(name)) return ArtifactKind.QUANTIZED
        if (pipeline != null && pipeline !in modelPipelines) return ArtifactKind.OUT_OF_SCOPE
        return ArtifactKind.MODEL
    }

    fun bundleBase(id: String): String = id.dropLast("-DSpark".length)

    fun vendorForHf(id: String): String = ProviderAliasMap.normalize(id.substringBefore('/'))

    // 服务旧 ID 可在型号前再加一层开发者别名，例如 zai-glm-5-4。
    // 只有别名前缀与后续模型系列相互印证时才去掉前缀。
    private fun developerPrefixedSlug(slug: String): Pair<String, String>? =
        slug.indices.filter { slug[it] == '-' }.firstNotNullOfOrNull { index ->
            val developer = ProviderAliasMap.normalize(slug.substring(0, index))
            val model = slug.substring(index + 1)
            if (developer != ProviderAliasMap.OTHER_VENDOR_ID && developer == familyOwner(model)) developer to model
            else null
        }

    private fun familyOwner(value: String?): String? = value?.trim()?.let { name ->
        families.entries.singleOrNull { (_, regex) -> regex.containsMatchIn(name) }?.key
    }

    private fun isNamespacedId(value: String): Boolean =
        value.substringBefore('/').isNotBlank() && '/' in value && value.substringAfter('/').isNotBlank()

    private val modelPipelines = setOf(
        "text-generation", "image-text-to-text", "any-to-any", "audio-text-to-text",
        "text-to-image", "image-to-image", "text-to-video", "image-to-video",
        "text-to-speech", "text-to-audio", "automatic-speech-recognition", "feature-extraction",
    )
}
