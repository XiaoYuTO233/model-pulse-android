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
import com.yeah.modelpulse.data.resolve.BadgeCalculator
import com.yeah.modelpulse.data.resolve.BadgeType
import com.yeah.modelpulse.data.resolve.ExistingAlias
import com.yeah.modelpulse.data.resolve.IdentityResolver
import com.yeah.modelpulse.data.resolve.ModelNameParser
import com.yeah.modelpulse.data.resolve.PendingMatch
import com.yeah.modelpulse.data.resolve.PreviousModelSnapshot
import com.yeah.modelpulse.data.resolve.ProviderAliasMap
import com.yeah.modelpulse.data.resolve.RawObservation
import com.yeah.modelpulse.data.resolve.SourceId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    val models: Flow<List<ModelEntity>> = modelDao.observeAll()
    val userPrefs: Flow<UserPrefs> = preferences.prefs
    val sourceStatuses: Flow<List<SourceStatusEntity>> = syncDao.observeStatuses()

    private val _pendingMatches = MutableStateFlow<List<PendingMatch>>(emptyList())
    val pendingMatches: StateFlow<List<PendingMatch>> = _pendingMatches.asStateFlow()

    fun observeObservationsForModel(modelId: String): Flow<List<SourceObservationEntity>> =
        observationDao.observeByModelId(modelId)

    fun registeredSources(): List<ModelFeedSource> = sources

    suspend fun setStarred(id: String, starred: Boolean) = modelDao.setStarred(id, starred)

    suspend fun clearBadge(id: String) = modelDao.clearBadge(id)

    suspend fun clearAllBadges() = modelDao.clearAllBadges()

    /**
     * 手动合并：将 [sourceModelId] 的全部观测别名重定向至 [targetModelId]，并在本地重算合并结果（无需联网，不产生 NEW）。
     */
    suspend fun mergeModels(sourceModelId: String, targetModelId: String) {
        if (sourceModelId == targetModelId) return
        val obs = observationDao.getByModelId(sourceModelId)
        database.withTransaction {
            aliasDao.redirectModel(sourceModelId, targetModelId, AliasOrigin.MANUAL)
            obs.forEach { o ->
                aliasDao.setAlias(o.source, o.rawId, targetModelId, AliasOrigin.MANUAL)
            }
        }
        recomputeLocally()
    }

    /**
     * 手动拆分：将单条观测从所属模型拆出，生成独立 modelId 并本地重算。
     */
    suspend fun splitObservation(source: String, rawId: String) {
        val allObs = observationDao.getAll()
        val target = allObs.firstOrNull { it.source == source && it.rawId == rawId } ?: return
        val newId = "${target.vendorId}/split-${source}-${rawId.hashCode().toUInt()}"
        aliasDao.setAlias(source, rawId, newId, AliasOrigin.MANUAL)
        recomputeLocally()
    }

    /**
     * 基于本地 `source_observations` 与 `model_aliases` 重新计算 `models` 表（不联网、不触发 NEW）。
     */
    suspend fun recomputeLocally(nowMs: Long = System.currentTimeMillis()) {
        val obsEntities = observationDao.getAll()
        if (obsEntities.isEmpty()) return
        val prevModelsById = modelDao.getAll().associateBy { it.id }
        val prevAliases = aliasDao.getAll().map { a ->
            ExistingAlias(
                source = a.source,
                rawId = a.rawId,
                modelId = a.modelId,
                origin = a.origin,
                modelFirstSeenAt = prevModelsById[a.modelId]?.firstSeenAt ?: nowMs,
            )
        }

        val resolution = withContext(Dispatchers.Default) {
            IdentityResolver.resolve(
                observations = obsEntities.map { it.toRawObservation() },
                existingAliases = prevAliases,
                nowMs = nowMs,
            )
        }
        _pendingMatches.value = resolution.pendingMatches

        val updatedModels = resolution.models.map { resolved ->
            val prev = prevModelsById[resolved.id]
            ModelEntity(
                id = resolved.id,
                vendorId = resolved.vendorId,
                displayName = resolved.displayName,
                family = resolved.family,
                modality = resolved.modality,
                isOpenWeight = resolved.isOpenWeight,
                releaseStage = resolved.releaseStage,
                announcedAt = resolved.announcedAt,
                apiAvailableAt = resolved.apiAvailableAt,
                weightsReleasedAt = resolved.weightsReleasedAt,
                datePrecision = resolved.datePrecision,
                sortTimestamp = resolved.sortTimestamp,
                latestSnapshotTag = resolved.latestSnapshotTag,
                latestSnapshotAt = resolved.latestSnapshotAt,
                contextLength = resolved.contextLength,
                inputPricePerM = resolved.inputPricePerM,
                outputPricePerM = resolved.outputPricePerM,
                capabilities = resolved.capabilities.sorted().joinToString(","),
                sources = resolved.sources.joinToString(","),
                sourceUrl = resolved.sourceUrl,
                aiSummaryZh = prev?.aiSummaryZh,
                firstSeenAt = prev?.firstSeenAt ?: resolved.firstSeenAt,
                badge = prev?.badge,
                isStarred = prev?.isStarred ?: false,
            )
        }

        database.withTransaction {
            val updatedObs = obsEntities.map { o ->
                o.copy(modelId = resolution.observationToModelId[o.source to o.rawId])
            }
            observationDao.upsertAll(updatedObs)
            aliasDao.upsertAll(resolution.aliases.map { ModelAliasEntity(it.source, it.rawId, it.modelId, it.origin) })
            modelDao.deleteAll()
            if (updatedModels.isNotEmpty()) modelDao.upsertAll(updatedModels)
        }
    }

    /** 导出本地全部模型为格式化 JSON 字符串。 */
    suspend fun exportModelsJson(): String = withContext(Dispatchers.Default) {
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
                )
            },
        )
        exportJson.encodeToString(payload)
    }

    suspend fun setSourceEnabled(sourceId: String, enabled: Boolean) {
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

    suspend fun clearLocalCache() {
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

    suspend fun sync(nowMs: Long = System.currentTimeMillis()): SyncSummary {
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
        val failures = fetchOutcomes.filterIsInstance<SourceOutcome.Fail>()
            .map { SourceFailure(it.source.displayName, it.error) }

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

        val prevObsByKey = observationDao.getAll().associateBy { it.source to it.rawId }
        val prevModelsById = modelDao.getAll().associateBy { it.id }
        val prevAliases = aliasDao.getAll().map { a ->
            ExistingAlias(
                source = a.source,
                rawId = a.rawId,
                modelId = a.modelId,
                origin = a.origin,
                modelFirstSeenAt = prevModelsById[a.modelId]?.firstSeenAt ?: nowMs,
            )
        }

        val updatedSources = mutableSetOf<String>()
        val freshObsBySource = mutableMapOf<String, List<RawObservation>>()
        val firstSyncSources = mutableSetOf<String>()

        fetchOutcomes.filterIsInstance<SourceOutcome.Ok>().forEach { ok ->
            if (ok.prevStatus?.firstSyncDone != true) {
                firstSyncSources += ok.source.id
            }
            when (val r = ok.result) {
                is FeedFetchResult.Success -> {
                    updatedSources += ok.source.id
                    freshObsBySource[ok.source.id] = r.observations.map { obs ->
                        val existingFirstSeen = prevObsByKey[obs.source to obs.rawId]?.firstSeenAt
                        obs.copy(firstSeenAt = existingFirstSeen ?: nowMs, lastSeenAt = nowMs)
                    }
                }
                FeedFetchResult.NotModified -> Unit
            }
        }

        val allObservations: List<RawObservation> = buildList {
            prevObsByKey.values.forEach { entity ->
                if (entity.source !in updatedSources) {
                    add(entity.toRawObservation())
                }
            }
            freshObsBySource.values.forEach { addAll(it) }
        }

        val resolution = withContext(Dispatchers.Default) {
            IdentityResolver.resolve(
                observations = allObservations,
                existingAliases = prevAliases,
                nowMs = nowMs,
            )
        }
        _pendingMatches.value = resolution.pendingMatches

        val prevSnapshots = prevModelsById.mapValues { (_, m) ->
            PreviousModelSnapshot(m.id, m.releaseStage, m.latestSnapshotTag)
        }

        // 记录每个 modelId 对应的最长原始描述，供 DeepSeek 生成摘要参考
        val descByModelId = mutableMapOf<String, String>()
        allObservations.forEach { obs ->
            val modelId = resolution.observationToModelId[obs.source to obs.rawId] ?: return@forEach
            val desc = obs.description?.takeIf(String::isNotBlank) ?: return@forEach
            val existing = descByModelId[modelId]
            if (existing == null || desc.length > existing.length) {
                descByModelId[modelId] = desc
            }
        }

        var newCount = 0
        var updatedCount = 0
        val newModelEntities = resolution.models.map { resolved ->
            val prev = prevModelsById[resolved.id]
            val badge = BadgeCalculator.computeBadge(
                model = resolved,
                isInitialAppSync = !prefs.initialSyncDone,
                firstSyncSources = firstSyncSources,
                existingModels = prevSnapshots,
                nowMs = nowMs,
            )
            if (badge == BadgeType.NEW) newCount++
            if (badge == BadgeType.UPDATED) updatedCount++

            ModelEntity(
                id = resolved.id,
                vendorId = resolved.vendorId,
                displayName = resolved.displayName,
                family = resolved.family,
                modality = resolved.modality,
                isOpenWeight = resolved.isOpenWeight,
                releaseStage = resolved.releaseStage,
                announcedAt = resolved.announcedAt,
                apiAvailableAt = resolved.apiAvailableAt,
                weightsReleasedAt = resolved.weightsReleasedAt,
                datePrecision = resolved.datePrecision,
                sortTimestamp = resolved.sortTimestamp,
                latestSnapshotTag = resolved.latestSnapshotTag,
                latestSnapshotAt = resolved.latestSnapshotAt,
                contextLength = resolved.contextLength,
                inputPricePerM = resolved.inputPricePerM,
                outputPricePerM = resolved.outputPricePerM,
                capabilities = resolved.capabilities.sorted().joinToString(","),
                sources = resolved.sources.joinToString(","),
                sourceUrl = resolved.sourceUrl,
                aiSummaryZh = prev?.aiSummaryZh,
                firstSeenAt = prev?.firstSeenAt ?: resolved.firstSeenAt,
                badge = badge,
                isStarred = prev?.isStarred ?: false,
            )
        }

        val aliasEntities = resolution.aliases.map {
            ModelAliasEntity(it.source, it.rawId, it.modelId, it.origin)
        }

        // 先将规则层结果事务入库，保证 UI 立即显示且不受 AI 失败影响
        database.withTransaction {
            freshObsBySource.forEach { (sourceId, list) ->
                observationDao.deleteBySource(sourceId)
                observationDao.upsertAll(
                    list.map { obs ->
                        val vendorId = ProviderAliasMap.normalize(obs.vendorHint)
                        val parsed = ModelNameParser.parse(
                            if (obs.source == SourceId.TIMELINE) obs.rawName else obs.rawId,
                        )
                        SourceObservationEntity(
                            source = obs.source,
                            rawId = obs.rawId,
                            vendorId = vendorId,
                            rawName = obs.rawName,
                            canonicalSlugHint = obs.canonicalSlugHint,
                            familyHint = obs.familyHint,
                            structuredKey = parsed.structuredKey,
                            snapshotTag = parsed.snapshotTag,
                            releaseStage = parsed.releaseStage,
                            hfRepoId = obs.hfRepoId,
                            announcedAt = obs.announcedAt,
                            apiAvailableAt = obs.apiAvailableAt,
                            weightsReleasedAt = obs.weightsReleasedAt,
                            datePrecision = obs.datePrecision,
                            contextLength = obs.contextLength,
                            inputPricePerM = obs.inputPricePerM,
                            outputPricePerM = obs.outputPricePerM,
                            capabilities = obs.capabilities.sorted().joinToString(","),
                            modality = obs.modality,
                            isOpenWeight = obs.isOpenWeight,
                            sourceUrl = obs.sourceUrl,
                            description = obs.description,
                            isVerified = obs.isVerified,
                            payloadHash = obs.payloadHash,
                            modelId = resolution.observationToModelId[obs.source to obs.rawId],
                            firstSeenAt = obs.firstSeenAt,
                            lastSeenAt = obs.lastSeenAt,
                        )
                    },
                )
            }

            if (aliasEntities.isNotEmpty()) aliasDao.upsertAll(aliasEntities)
            if (newModelEntities.isNotEmpty()) {
                modelDao.upsertAll(newModelEntities)
                val activeIds = newModelEntities.map { it.id }
                if (activeIds.size <= 900) {
                    modelDao.deleteNotIn(activeIds)
                }
            }

            fetchOutcomes.forEach { outcome ->
                when (outcome) {
                    is SourceOutcome.Ok -> {
                        val count = when (val r = outcome.result) {
                            is FeedFetchResult.Success -> r.observations.size
                            FeedFetchResult.NotModified -> outcome.prevStatus?.lastCount ?: 0
                        }
                        val etag = when (val r = outcome.result) {
                            is FeedFetchResult.Success -> r.newEtag ?: outcome.prevStatus?.etag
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
                                lastError = null,
                                etag = etag,
                                firstSyncDone = true,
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
        }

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
                                        if (cur?.vendorId == ProviderAliasMap.OTHER_VENDOR_ID) {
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

    private fun SourceObservationEntity.toRawObservation() = RawObservation(
        source = source,
        rawId = rawId,
        vendorHint = vendorId,
        rawName = rawName,
        canonicalSlugHint = canonicalSlugHint,
        familyHint = familyHint,
        hfRepoId = hfRepoId,
        announcedAt = announcedAt,
        apiAvailableAt = apiAvailableAt,
        weightsReleasedAt = weightsReleasedAt,
        datePrecision = datePrecision,
        contextLength = contextLength,
        inputPricePerM = inputPricePerM,
        outputPricePerM = outputPricePerM,
        capabilities = capabilities.split(',').filter(String::isNotBlank).toSet(),
        modality = modality,
        isOpenWeight = isOpenWeight,
        sourceUrl = sourceUrl,
        description = description,
        isVerified = isVerified,
        payloadHash = payloadHash,
        firstSeenAt = firstSeenAt,
        lastSeenAt = lastSeenAt,
    )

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
        const val RULES_VERSION = 2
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
)
