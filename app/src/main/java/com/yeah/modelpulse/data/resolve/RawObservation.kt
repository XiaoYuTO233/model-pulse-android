package com.yeah.modelpulse.data.resolve

object SourceId {
    const val OPENROUTER = "openrouter"
    const val MODELS_DEV = "models_dev"
    const val TIMELINE = "timeline"
    const val HF = "hf"
}

object DatePrecision {
    const val DAY = "DAY"
    const val SECOND = "SECOND"
}

object ReleaseStage {
    const val GA = "GA"
    const val PREVIEW = "PREVIEW"
    const val EXPERIMENTAL = "EXPERIMENTAL"

    fun rank(stage: String): Int = when (stage) {
        EXPERIMENTAL -> 0
        PREVIEW -> 1
        GA -> 2
        else -> 1
    }
}

object Modality {
    const val LLM = "LLM"
    const val MULTIMODAL = "MULTIMODAL"
    const val IMAGE = "IMAGE"
    const val VIDEO = "VIDEO"
    const val AUDIO = "AUDIO"
    const val EMBEDDING = "EMBEDDING"
}

object BadgeType {
    const val NEW = "NEW"
    const val UPDATED = "UPDATED"
}

object AliasOrigin {
    const val RULE = "RULE"
    const val HF_LINK = "HF_LINK"
    const val SLUG_LINK = "SLUG_LINK"
    const val MANUAL = "MANUAL"
    const val AI = "AI"
}

/**
 * 单个数据源解析出的标准化观测记录（证据层输入）。
 */
data class RawObservation(
    val source: String,
    val rawId: String,
    val vendorHint: String,
    val rawName: String,
    val canonicalSlugHint: String? = null,
    val familyHint: String? = null,
    val hfRepoId: String? = null,
    val announcedAt: Long? = null,
    val apiAvailableAt: Long? = null,
    val weightsReleasedAt: Long? = null,
    val datePrecision: String = DatePrecision.DAY,
    val contextLength: Int? = null,
    val inputPricePerM: Double? = null,
    val outputPricePerM: Double? = null,
    val capabilities: Set<String> = emptySet(),
    val modality: String? = null,
    val isOpenWeight: Boolean? = null,
    val sourceUrl: String? = null,
    val description: String? = null,
    val isVerified: Boolean = true,
    val payloadHash: String = "",
    val firstSeenAt: Long = 0L,
    val lastSeenAt: Long = 0L,
    val canonicalModelId: String? = null,
    val artifactKind: String? = null,
    val artifactEvidence: String? = null,
)

/**
 * 经过厂商归一与模型名结构化解析后的观测。
 */
data class ParsedObservation(
    val raw: RawObservation,
    val vendorId: String,
    val parsed: ParsedModelName,
    val canonicalParsedKey: String?,
)

/**
 * 已知的别名映射记录。
 */
data class ExistingAlias(
    val source: String,
    val rawId: String,
    val modelId: String,
    val origin: String,
    val modelFirstSeenAt: Long,
)

/**
 * 弱证据候选匹配对（不自动合并，交由 AI 或用户确认）。
 */
data class PendingMatch(
    val vendorId: String,
    val modelIdA: String,
    val modelIdB: String,
    val nameA: String,
    val nameB: String,
    val similarity: Double,
)

/**
 * 多源融合后的模型实体（准备写入 Room `models` 表）。
 */
data class ResolvedModel(
    val id: String,
    val vendorId: String,
    val displayName: String,
    val family: String?,
    val modality: String,
    val isOpenWeight: Boolean,
    val releaseStage: String,
    val announcedAt: Long?,
    val apiAvailableAt: Long?,
    val weightsReleasedAt: Long?,
    val datePrecision: String,
    val sortTimestamp: Long,
    val latestSnapshotTag: String?,
    val latestSnapshotAt: Long?,
    val contextLength: Int?,
    val inputPricePerM: Double?,
    val outputPricePerM: Double?,
    val capabilities: Set<String>,
    val sources: Set<String>,
    val sourceUrl: String?,
    val firstSeenAt: Long,
    val pricingService: String? = null,
    val hasReleaseEvidence: Boolean = true,
)

data class ResolvedAlias(
    val source: String,
    val rawId: String,
    val modelId: String,
    val origin: String,
)

data class ResolutionResult(
    val models: List<ResolvedModel>,
    val aliases: List<ResolvedAlias>,
    val observationToModelId: Map<Pair<String, String>, String>,
    val pendingMatches: List<PendingMatch>,
)
