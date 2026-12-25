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
import com.yeah.modelpulse.data.remote.FeedFetchContext
import com.yeah.modelpulse.data.remote.FeedFetchResult
import com.yeah.modelpulse.data.remote.ModelFeedSource
import com.yeah.modelpulse.data.resolve.BadgeCalculator
import com.yeah.modelpulse.data.resolve.BadgeType
import com.yeah.modelpulse.data.resolve.ExistingAlias
import com.yeah.modelpulse.data.resolve.IdentityResolver
import com.yeah.modelpulse.data.resolve.ModelNameParser
import com.yeah.modelpulse.data.resolve.PreviousModelSnapshot
import com.yeah.modelpulse.data.resolve.ProviderAliasMap
import com.yeah.modelpulse.data.resolve.RawObservation
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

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
) {
    val models: Flow<List<ModelEntity>> = modelDao.observeAll()
    val userPrefs: Flow<UserPrefs> = preferences.prefs
    val sourceStatuses: Flow<List<SourceStatusEntity>> = syncDao.observeStatuses()

    suspend fun setStarred(id: String, starred: Boolean) = modelDao.setStarred(id, starred)

    suspend fun clearBadge(id: String) = modelDao.clearBadge(id)

    suspend fun clearAllBadges() = modelDao.clearAllBadges()

    suspend fun sync(nowMs: Long = System.currentTimeMillis()): SyncSummary {
        val startedAt = nowMs
        val prefs = preferences.current()
        val existingStatuses = syncDao.getAllStatuses().associateBy { it.source }

        // 筛选启用的数据源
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
                    runCatching {
                        withTimeout(SOURCE_TIMEOUT_MS) {
                            source.fetch(FeedFetchContext(etag = prevStatus?.etag, nowMs = nowMs))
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

        // 若全部源均失败，仅记录状态后返回，不破坏本地既有数据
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

        // 读取本地既有状态（用于保留 firstSeenAt、isStarred、aiSummaryZh 与别名稳定）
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

        // 合并本次成功拉取的新观测 + 失败/304 源的本地缓存观测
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
                FeedFetchResult.NotModified -> { /* 复用本地已有观测 */ }
            }
        }

        val allObservations: List<RawObservation> = buildList {
            // 1) 未在本次重写的源（失败、304 或已禁用但保留观测），沿用数据库中的观测
            prevObsByKey.values.forEach { entity ->
                if (entity.source !in updatedSources) {
                    add(entity.toRawObservation())
                }
            }
            // 2) 本次成功刷新并有新数据的源
            freshObsBySource.values.forEach { addAll(it) }
        }

        // 在 Default 调度器上执行内存内去重合并管线
        val resolution = withContext(Dispatchers.Default) {
            IdentityResolver.resolve(
                observations = allObservations,
                existingAliases = prevAliases,
                nowMs = nowMs,
            )
        }

        val prevSnapshots = prevModelsById.mapValues { (_, m) ->
            PreviousModelSnapshot(m.id, m.releaseStage, m.latestSnapshotTag)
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

        // 事务写入数据库
        database.withTransaction {
            freshObsBySource.forEach { (sourceId, list) ->
                observationDao.deleteBySource(sourceId)
                observationDao.upsertAll(
                    list.map { obs ->
                        val vendorId = ProviderAliasMap.normalize(obs.vendorHint)
                        val parsed = ModelNameParser.parse(obs.rawId)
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
                // 仅保留本次活跃的模型（当超过 SQLite 999 参数上限时，先过滤小规模或全量替换）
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

            syncDao.insertRun(
                SyncRunEntity(
                    startedAt = startedAt,
                    finishedAt = System.currentTimeMillis(),
                    newCount = newCount,
                    updatedCount = updatedCount,
                    aiStatus = "SKIPPED",
                    rulesVersion = RULES_VERSION,
                ),
            )
        }

        preferences.recordSyncFinished(System.currentTimeMillis())

        return SyncSummary(
            succeededSources = okCount,
            totalSources = enabledSources.size,
            newCount = newCount,
            updatedCount = updatedCount,
            failures = failures,
        )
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
        const val RULES_VERSION = 1
        private const val SOURCE_TIMEOUT_MS = 15_000L
    }
}
