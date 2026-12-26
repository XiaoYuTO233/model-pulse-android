package com.yeah.modelpulse.data.repository

import androidx.room.withTransaction
import com.yeah.modelpulse.data.local.AliasDao
import com.yeah.modelpulse.data.local.AppPreferences
import com.yeah.modelpulse.data.local.ModelAliasEntity
import com.yeah.modelpulse.data.local.ModelDao
import com.yeah.modelpulse.data.local.ModelEntity
import com.yeah.modelpulse.data.local.ModelPulseDatabase
import com.yeah.modelpulse.data.local.ObservationDao
import com.yeah.modelpulse.data.local.SourceObservationEntity
import com.yeah.modelpulse.data.local.SourceStatusEntity
import com.yeah.modelpulse.data.local.SyncDao
import com.yeah.modelpulse.data.local.SyncRunEntity
import com.yeah.modelpulse.data.local.UserPrefs
import com.yeah.modelpulse.data.remote.DeepSeekEnricher
import com.yeah.modelpulse.data.remote.EnrichCandidate
import com.yeah.modelpulse.data.remote.FeedFetchContext
import com.yeah.modelpulse.data.remote.FeedFetchResult
import com.yeah.modelpulse.data.remote.ModelFeedSource
import com.yeah.modelpulse.data.resolve.AliasOrigin
import com.yeah.modelpulse.data.resolve.ArtifactKind
import com.yeah.modelpulse.data.resolve.ObservationRules
import com.yeah.modelpulse.data.resolve.BadgeType
import com.yeah.modelpulse.data.resolve.PendingMatch
import com.yeah.modelpulse.data.resolve.ProviderAliasMap
import com.yeah.modelpulse.data.resolve.RawObservation
import com.yeah.modelpulse.data.resolve.SourceId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

data class SourceFailure(
    val sourceName: String,
    val reason: String,
)

data class SyncSummary(
    val succeededSources: Int,
    val totalSources: Int,
    val newCount: Int,
    val updatedCount: Int,
    val failures: List<SourceFailure>,
    val aiEnrichedCount: Int = 0,
    val aiSkippedReason: String? = null,
)

@Singleton
class ModelRepository @Inject constructor(
    private val database: ModelPulseDatabase,
    private val modelDao: ModelDao,
    private val observationDao: ObservationDao,
    private val aliasDao: AliasDao,
    private val syncDao: SyncDao,
    private val preferences: AppPreferences,
    private val sources: List<@JvmSuppressWildcards ModelFeedSource>,
    private val deepSeekEnricher: DeepSeekEnricher,
) {
    private val writeMutex = Mutex()
    val models: Flow<List<ModelEntity>> = modelDao.observeAll().onStart {
        writeMutex.withLock { ensureLocalRules() }
    }
    val catalogModels: Flow<List<ModelEntity>> = models.map { it.filter(ModelEntity::isCatalogVisible) }
    val userPrefs: Flow<UserPrefs> = preferences.prefs
    val sourceStatuses: Flow<List<SourceStatusEntity>> = syncDao.observeStatuses()

    private val _pendingMatches = MutableStateFlow<List<PendingMatch>>(emptyList())
    val pendingMatches: StateFlow<List<PendingMatch>> = _pendingMatches.asStateFlow()

    fun observeObservationsForModel(modelId: String): Flow<List<SourceObservationEntity>> =
        observationDao.observeByModelId(modelId)

    fun registeredSources(): List<ModelFeedSource> = sources

    suspend fun setStarred(id: String, starred: Boolean) = writeMutex.withLock {
        modelDao.setStarred(id, starred)
    }

    suspend fun clearBadge(id: String) = writeMutex.withLock { modelDao.clearBadge(id) }

    suspend fun clearAllBadges() = writeMutex.withLock { modelDao.clearAllBadges() }

    suspend fun mergeModels(sourceModelId: String, targetModelId: String) = writeMutex.withLock {
        if (sourceModelId == targetModelId) return@withLock
        ensureLocalRules()
        val projection = database.withTransaction {
            val modelsById = modelDao.getAll().associateBy { it.id }
            val source = modelsById[sourceModelId] ?: return@withTransaction null
            val target = modelsById[targetModelId] ?: return@withTransaction null
            if (source.vendorId != target.vendorId || !source.isCatalogVisible || !target.isCatalogVisible) {
                return@withTransaction null
            }
            val observations = observationDao.getAll()
            if (observations.none { it.modelId == sourceModelId }) return@withTransaction null
            aliasDao.redirectModel(sourceModelId, targetModelId, AliasOrigin.MANUAL)
            aliasDao.redirectModel(targetModelId, targetModelId, AliasOrigin.MANUAL)
            modelDao.upsertAll(listOf(target.copy(
                isStarred = source.isStarred || target.isStarred,
                aiSummaryZh = target.aiSummaryZh ?: source.aiSummaryZh,
                firstSeenAt = minOf(source.firstSeenAt, target.firstSeenAt),
            )))
            modelDao.deleteByIds(listOf(sourceModelId))
            rebuildCatalog(System.currentTimeMillis(), preserveBadges = true)
        }
        if (projection != null) _pendingMatches.value = projection.pendingMatches
    }

    suspend fun splitObservation(source: String, rawId: String) = writeMutex.withLock {
        ensureLocalRules()
        val projection = database.withTransaction {
            val observations = observationDao.getAll()
            val target = observations.firstOrNull { it.source == source && it.rawId == rawId }
                ?: return@withTransaction null
            if (target.artifactKind != ArtifactKind.MODEL || target.modelId == null ||
                observations.count { it.modelId == target.modelId && it.artifactKind == ArtifactKind.MODEL } < 2) {
                return@withTransaction null
            }
            val newId = "${target.vendorId}/split-$source-$rawId"
            aliasDao.upsertAll(listOf(ModelAliasEntity(source, rawId, newId, AliasOrigin.MANUAL)))
            rebuildCatalog(System.currentTimeMillis(), preserveBadges = true)
        }
        if (projection != null) _pendingMatches.value = projection.pendingMatches
    }

    private suspend fun ensureLocalRules() {
        if ((syncDao.latestRulesVersion() ?: 0) >= RULES_VERSION) return
        val nowMs = System.currentTimeMillis()
        val projection = database.withTransaction {
            val rebuilt = rebuildCatalog(nowMs)
            syncDao.insertRun(SyncRunEntity(
                startedAt = nowMs,
                finishedAt = System.currentTimeMillis(),
                newCount = 0,
                updatedCount = 0,
                aiStatus = "LOCAL_RECOMPUTE",
                rulesVersion = RULES_VERSION,
            ))
            rebuilt
        }
        _pendingMatches.value = projection.pendingMatches
    }

    private suspend fun rebuildCatalog(
        nowMs: Long,
        fetched: List<RawObservation> = emptyList(),
        firstSyncSources: Set<String> = emptySet(),
        calculateBadges: Boolean = false,
        preserveBadges: Boolean = false,
    ): CatalogProjection {
        val stored = observationDao.getAll()
        val previous = modelDao.getAll().associateBy { it.id }
        val aliases = aliasDao.getAll()
        val projection = withContext(Dispatchers.Default) {
            projectCatalog(stored, previous, aliases, nowMs, fetched, firstSyncSources, calculateBadges, preserveBadges)
        }
        observationDao.upsertAll(projection.observations)
        aliasDao.upsertAll(projection.aliases)
        modelDao.upsertAll(projection.models)
        projection.obsoleteIds.chunked(900).forEach { modelDao.deleteByIds(it) }
        return projection
    }

    /** 导出本地全部模型为格式化 JSON 字符串。 */
    suspend fun exportModelsJson(): String = writeMutex.withLock {
        ensureLocalRules()
        val all = modelDao.getAll().sortedByDescending { it.sortTimestamp }
        val payload = ExportPayload(
            exportedAt = System.currentTimeMillis(),
            count = all.size,
            models = all.map { m ->
                ExportModelItem(
                    id = m.id,
                    vendorId = m.vendorId,
                    displayName = m.displayName,
                    modality = m.modality,
                    isOpenWeight = m.isOpenWeight,
                    releaseStage = m.releaseStage,
                    announcedAt = m.announcedAt,
                    apiAvailableAt = m.apiAvailableAt,
                    weightsReleasedAt = m.weightsReleasedAt,
                    sortTimestamp = m.sortTimestamp,
                    latestSnapshotTag = m.latestSnapshotTag,
                    contextLength = m.contextLength,
                    inputPricePerM = m.inputPricePerM,
                    outputPricePerM = m.outputPricePerM,
                    capabilities = m.capabilities.split(',').filter(String::isNotBlank),
                    sources = m.sources.split(',').filter(String::isNotBlank),
                    sourceUrl = m.sourceUrl,
                    aiSummaryZh = m.aiSummaryZh,
                    isStarred = m.isStarred,
                    isCatalogVisible = m.isCatalogVisible,
                    hasReleaseEvidence = m.hasReleaseEvidence,
                    pricingService = m.pricingService,
                )
            },
            observations = observationDao.getAll().map { obs ->
                ExportObservation(
                    obs.source, obs.rawId, obs.vendorId, obs.modelId, obs.rawName, obs.canonicalModelId,
                    obs.familyHint, obs.hfRepoId, obs.artifactKind, obs.artifactEvidence, obs.sourceUrl,
                    obs.announcedAt, obs.apiAvailableAt, obs.weightsReleasedAt, obs.datePrecision,
                    obs.inputPricePerM, obs.outputPricePerM, obs.firstSeenAt, obs.lastSeenAt,
                )
            },
        )
        withContext(Dispatchers.Default) { exportJson.encodeToString(payload) }
    }

    suspend fun setSourceEnabled(sourceId: String, enabled: Boolean) = writeMutex.withLock {
        val prev = syncDao.getAllStatuses().firstOrNull { it.source == sourceId }
        syncDao.upsertStatus(
            prev?.copy(enabled = enabled) ?: SourceStatusEntity(
                source = sourceId,
                enabled = enabled,
                lastRunAt = null,
                lastDurationMs = null,
                lastOk = null,
                lastCount = null,
                lastError = null,
                etag = null,
                firstSyncDone = false,
            ),
        )
    }

    suspend fun clearLocalCache() = writeMutex.withLock {
        database.withTransaction {
            modelDao.deleteAll()
            observationDao.deleteAll()
            // 保留 model_aliases 以保持未来重刷时 ID 稳定；重置各源 etag 以便重新拉取
            syncDao.getAllStatuses().forEach { s ->
                syncDao.upsertStatus(s.copy(etag = null, lastCount = 0))
            }
        }
    }

    suspend fun testDeepSeekConnection(overrideKey: String? = null): Result<Long> {
        val prefs = preferences.current()
        val key = overrideKey?.trim()?.takeIf(String::isNotEmpty) ?: preferences.getDecryptedApiKey().orEmpty()
        return deepSeekEnricher.testConnection(
            apiKey = key,
            modelId = prefs.aiModelId,
            endpoint = prefs.aiEndpoint,
        )
    }

    suspend fun sync(nowMs: Long = System.currentTimeMillis()): SyncSummary = writeMutex.withLock {
        ensureLocalRules()
        syncLocked(nowMs)
    }

    private suspend fun syncLocked(nowMs: Long): SyncSummary {
        val startedAt = nowMs
        val prefs = preferences.current()
        val existingStatuses = syncDao.getAllStatuses().associateBy { it.source }

        val enabledSources = sources.filter { existingStatuses[it.id]?.enabled ?: true }
        if (enabledSources.isEmpty()) {
            return SyncSummary(0, 0, 0, 0, emptyList())
        }

        // 并发拉取各源，单源独立超时与容错
        val fetchOutcomes = supervisorScope {
            enabledSources.map { source ->
                async {
                    val prevStatus = existingStatuses[source.id]
                    val t0 = System.currentTimeMillis()
                    val timeoutMs = if (source.id == SourceId.HF) HF_SOURCE_TIMEOUT_MS else SOURCE_TIMEOUT_MS
                    runCatching {
                        withTimeout(timeoutMs) {
                            source.fetch(
                                FeedFetchContext(
                                    etag = prevStatus?.etag,
                                    useMirror = prefs.useMirror,
                                    customProxyPrefix = prefs.customProxyPrefix,
                                    nowMs = nowMs,
                                ),
                            )
                        }
                    }.fold(
                        onSuccess = { result ->
                            SourceOutcome.Ok(source, result, System.currentTimeMillis() - t0, prevStatus)
                        },
                        onFailure = { err ->
                            currentCoroutineContext().ensureActive()
                            SourceOutcome.Fail(
                                source = source,
                                error = err.message ?: err.javaClass.simpleName,
                                durationMs = System.currentTimeMillis() - t0,
                                prevStatus = prevStatus,
                            )
                        },
                    )
                }
            }.awaitAll()
        }

        val okCount = fetchOutcomes.count { it is SourceOutcome.Ok }
        val failures = fetchOutcomes.flatMap { outcome ->
            when (outcome) {
                is SourceOutcome.Fail -> listOf(SourceFailure(outcome.source.displayName, outcome.error))
                is SourceOutcome.Ok -> (outcome.result as? FeedFetchResult.Success)?.warnings.orEmpty()
                    .map { SourceFailure(outcome.source.displayName, it) }
            }
        }

        if (okCount == 0) {
            fetchOutcomes.filterIsInstance<SourceOutcome.Fail>().forEach { f ->
                syncDao.upsertStatus(
                    SourceStatusEntity(
                        source = f.source.id,
                        enabled = f.prevStatus?.enabled ?: true,
                        lastRunAt = nowMs,
                        lastDurationMs = f.durationMs,
                        lastOk = false,
                        lastCount = f.prevStatus?.lastCount,
                        lastError = f.error,
                        etag = f.prevStatus?.etag,
                        firstSyncDone = f.prevStatus?.firstSyncDone ?: false,
                    ),
                )
            }
            return SyncSummary(0, enabledSources.size, 0, 0, failures)
        }

        val successful = fetchOutcomes.filterIsInstance<SourceOutcome.Ok>()
        val firstSyncSources = successful.filter { it.prevStatus?.firstSyncDone != true }.mapTo(hashSetOf()) { it.source.id }
        val fetched = successful.flatMap { (it.result as? FeedFetchResult.Success)?.observations.orEmpty() }

        val projection = database.withTransaction {
            val rebuilt = rebuildCatalog(nowMs, fetched, firstSyncSources, calculateBadges = prefs.initialSyncDone)

            fetchOutcomes.forEach { outcome ->
                when (outcome) {
                    is SourceOutcome.Ok -> {
                        val count = when (val r = outcome.result) {
                            is FeedFetchResult.Success -> r.observations.size
                            FeedFetchResult.NotModified -> outcome.prevStatus?.lastCount ?: 0
                        }
                        val etag = when (val r = outcome.result) {
                            is FeedFetchResult.Success -> if (r.observations.isEmpty()) outcome.prevStatus?.etag else r.newEtag
                            FeedFetchResult.NotModified -> outcome.prevStatus?.etag
                        }
                        syncDao.upsertStatus(
                            SourceStatusEntity(
                                source = outcome.source.id,
                                enabled = outcome.prevStatus?.enabled ?: true,
                                lastRunAt = nowMs,
                                lastDurationMs = outcome.durationMs,
                                lastOk = true,
                                lastCount = count,
                                lastError = (outcome.result as? FeedFetchResult.Success)
                                    ?.warnings?.joinToString("；")?.takeIf(String::isNotBlank),
                                etag = etag,
                                firstSyncDone = outcome.prevStatus?.firstSyncDone == true ||
                                    (outcome.result as? FeedFetchResult.Success)?.observations.orEmpty()
                                        .any { ObservationRules.artifact(it) == ArtifactKind.MODEL },
                            ),
                        )
                    }
                    is SourceOutcome.Fail -> {
                        syncDao.upsertStatus(
                            SourceStatusEntity(
                                source = outcome.source.id,
                                enabled = outcome.prevStatus?.enabled ?: true,
                                lastRunAt = nowMs,
                                lastDurationMs = outcome.durationMs,
                                lastOk = false,
                                lastCount = outcome.prevStatus?.lastCount,
                                lastError = outcome.error,
                                etag = outcome.prevStatus?.etag,
                                firstSyncDone = outcome.prevStatus?.firstSyncDone ?: false,
                            ),
                        )
                    }
                }
            }
            rebuilt
        }
        _pendingMatches.value = projection.pendingMatches
        val newModelEntities = projection.models.filter { it.isCatalogVisible }
        val newCount = newModelEntities.count { it.badge == BadgeType.NEW }
        val updatedCount = newModelEntities.count { it.badge == BadgeType.UPDATED }
        val descByModelId = projection.observations.filter { it.artifactKind == ArtifactKind.MODEL }
            .groupBy { it.modelId }
            .mapNotNull { (id, observations) ->
                val description = observations.mapNotNull { it.description }.maxByOrNull(String::length)
                if (id != null && description != null) id to description else null
            }.toMap()

        // 第二层：可选 DeepSeek 增量摘要与归类（失败自动降级，不影响规则数据）
        var aiStatus = "DISABLED"
        var aiEnrichedCount = 0
        var aiSkippedReason: String? = null

        if (prefs.aiEnabled) {
            val apiKey = preferences.getDecryptedApiKey()
            if (apiKey.isNullOrBlank()) {
                aiStatus = "SKIPPED_NO_KEY"
                aiSkippedReason = "未填写 API Key"
            } else {
                val candidates = selectEnrichCandidates(newModelEntities, descByModelId, nowMs)
                if (candidates.isEmpty()) {
                    aiStatus = "NO_INCREMENTAL"
                } else {
                    runCatching {
                        withTimeout(AI_TIMEOUT_MS) {
                            deepSeekEnricher.enrich(
                                candidates = candidates,
                                apiKey = apiKey,
                                modelId = prefs.aiModelId,
                                endpoint = prefs.aiEndpoint,
                            )
                        }
                    }.fold(
                        onSuccess = { res ->
                            database.withTransaction {
                                res.items.values.forEach { item ->
                                    item.summaryZh?.let { modelDao.updateAiSummary(item.id, it) }
                                    item.vendorId?.let { v ->
                                        val cur = newModelEntities.firstOrNull { it.id == item.id }
                                        if (cur?.vendorId == ProviderAliasMap.OTHER_VENDOR_ID &&
                                            SourceId.MODELS_DEV !in cur.sources.split(',')) {
                                            modelDao.updateVendorId(item.id, v)
                                        }
                                    }
                                }
                            }
                            if (res.callsMade > 0) {
                                preferences.recordAiUsage(res.callsMade, res.promptTokens, res.completionTokens)
                            }
                            aiEnrichedCount = res.items.size
                            aiStatus = "OK(${res.items.size})"
                        },
                        onFailure = { err ->
                            currentCoroutineContext().ensureActive()
                            aiStatus = "ERROR"
                            aiSkippedReason = err.message?.take(60) ?: err.javaClass.simpleName
                        },
                    )
                }
            }
        }

        syncDao.insertRun(
            SyncRunEntity(
                startedAt = startedAt,
                finishedAt = System.currentTimeMillis(),
                newCount = newCount,
                updatedCount = updatedCount,
                aiStatus = aiStatus,
                rulesVersion = RULES_VERSION,
            ),
        )
        preferences.recordSyncFinished(System.currentTimeMillis())

        return SyncSummary(
            succeededSources = okCount,
            totalSources = enabledSources.size,
            newCount = newCount,
            updatedCount = updatedCount,
            failures = failures,
            aiEnrichedCount = aiEnrichedCount,
            aiSkippedReason = aiSkippedReason,
        )
    }

    /**
     * 增量筛选策略：仅挑选尚未生成摘要的模型，优先 NEW/近期发布的主流厂商模型，单次上限 20 条防止超额扣费。
     */
    private fun selectEnrichCandidates(
        models: List<ModelEntity>,
        descByModelId: Map<String, String>,
        nowMs: Long,
    ): List<EnrichCandidate> {
        val recentCutoff = nowMs - 45L * 24 * 60 * 60 * 1000
        return models
            .asSequence()
            .filter { it.aiSummaryZh.isNullOrBlank() }
            .filter {
                it.badge != null ||
                    (ProviderAliasMap.isTrackedVendor(it.vendorId) && it.sortTimestamp >= recentCutoff)
            }
            .sortedWith(
                compareByDescending<ModelEntity> { it.badge == BadgeType.NEW }
                    .thenByDescending { it.sortTimestamp },
            )
            .take(DeepSeekEnricher.MAX_BATCH_SIZE)
            .map { m ->
                EnrichCandidate(
                    id = m.id,
                    vendorId = m.vendorId,
                    displayName = m.displayName,
                    isOpenWeight = m.isOpenWeight,
                    contextLength = m.contextLength,
                    capabilities = m.capabilities.split(',').filter(String::isNotBlank).toSet(),
                    description = descByModelId[m.id],
                )
            }
            .toList()
    }

    private sealed interface SourceOutcome {
        val source: ModelFeedSource
        val durationMs: Long
        val prevStatus: SourceStatusEntity?

        data class Ok(
            override val source: ModelFeedSource,
            val result: FeedFetchResult,
            override val durationMs: Long,
            override val prevStatus: SourceStatusEntity?,
        ) : SourceOutcome

        data class Fail(
            override val source: ModelFeedSource,
            val error: String,
            override val durationMs: Long,
            override val prevStatus: SourceStatusEntity?,
        ) : SourceOutcome
    }

    companion object {
        const val RULES_VERSION = 3
        private const val SOURCE_TIMEOUT_MS = 12_000L
        private const val HF_SOURCE_TIMEOUT_MS = 25_000L
        private const val AI_TIMEOUT_MS = 25_000L
        private val exportJson = Json { prettyPrint = true }
    }
}

@Serializable
private data class ExportPayload(
    val exportedAt: Long,
    val count: Int,
    val models: List<ExportModelItem>,
    val observations: List<ExportObservation>,
)

@Serializable
private data class ExportModelItem(
    val id: String,
    val vendorId: String,
    val displayName: String,
    val modality: String,
    val isOpenWeight: Boolean,
    val releaseStage: String,
    val announcedAt: Long?,
    val apiAvailableAt: Long?,
    val weightsReleasedAt: Long?,
    val sortTimestamp: Long,
    val latestSnapshotTag: String?,
    val contextLength: Int?,
    val inputPricePerM: Double?,
    val outputPricePerM: Double?,
    val capabilities: List<String>,
    val sources: List<String>,
    val sourceUrl: String?,
    val aiSummaryZh: String?,
    val isStarred: Boolean,
    val isCatalogVisible: Boolean,
    val hasReleaseEvidence: Boolean,
    val pricingService: String?,
)

@Serializable
private data class ExportObservation(
    val source: String,
    val rawId: String,
    val developerId: String,
    val modelId: String?,
    val rawName: String,
    val canonicalModelId: String?,
    val family: String?,
    val hfRepoId: String?,
    val artifactKind: String?,
    val artifactEvidence: String?,
    val sourceUrl: String?,
    val sourceReleaseAt: Long?,
    val sourceApiAvailableAt: Long?,
    val weightsReleasedAt: Long?,
    val datePrecision: String,
    val inputPricePerM: Double?,
    val outputPricePerM: Double?,
    val firstSeenAt: Long,
    val lastSeenAt: Long,
)
