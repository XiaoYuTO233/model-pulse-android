package com.yeah.modelpulse.data.resolve

/**
 * 既有模型快照，用于计算本次同步后的 NEW / UPDATED 徽章。
 */
data class PreviousModelSnapshot(
    val id: String,
    val releaseStage: String,
    val latestSnapshotTag: String?,
    val latestSnapshotAt: Long? = null,
)

/**
 * v1.3 第 5.6 & 5.7 节：判定模型徽章（NEW / UPDATED / null）。
 */
object BadgeCalculator {
    private const val NEW_WINDOW_MS = 30L * 24 * 60 * 60 * 1000

    /**
     * @param isInitialAppSync 是否为首次安装后的初始同步（为 true 时全部不标 NEW）
     * @param firstSyncSources 本次为“首次同步”的数据源集合（新开启某源时，仅来自该源的新模型不标 NEW）
     * @param existingModels 同步前本地已有模型映射
     */
    fun computeBadge(
        model: ResolvedModel,
        isInitialAppSync: Boolean,
        firstSyncSources: Set<String>,
        existingModels: Map<String, PreviousModelSnapshot>,
        nowMs: Long,
    ): String? {
        if (isInitialAppSync || model.vendorId == ProviderAliasMap.OTHER_VENDOR_ID) return null

        val prev = existingModels[model.id]
        if (prev == null) {
            // 如果该模型的所有来源都是首次同步的源，不标 NEW
            if (model.sources.isNotEmpty() && model.sources.all { it in firstSyncSources }) {
                return null
            }
            // 仅对近 30 天内公开的模型标 NEW，防止回填历史模型误报
            return if (model.hasReleaseEvidence && nowMs - model.sortTimestamp <= NEW_WINDOW_MS) BadgeType.NEW else null
        }

        // 已知模型出现新快照，或阶段升级（如 PREVIEW -> GA） -> UPDATED
        val stageUpgraded = ReleaseStage.rank(model.releaseStage) > ReleaseStage.rank(prev.releaseStage)
        val laterSnapshot = prev.latestSnapshotAt == null ||
            (model.latestSnapshotAt != null && model.latestSnapshotAt >= prev.latestSnapshotAt)
        val newSnapshot = laterSnapshot && model.latestSnapshotTag != null &&
            model.latestSnapshotTag.replace("-", "") != prev.latestSnapshotTag?.replace("-", "")
        return if (stageUpgraded || newSnapshot) BadgeType.UPDATED else null
    }
}
