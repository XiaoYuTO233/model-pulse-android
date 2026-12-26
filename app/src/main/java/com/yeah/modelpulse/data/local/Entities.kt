package com.yeah.modelpulse.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "source_observations",
    primaryKeys = ["source", "rawId"],
    indices = [Index("modelId"), Index("vendorId")],
)
data class SourceObservationEntity(
    val source: String,
    val rawId: String,
    val vendorId: String,
    val rawName: String,
    val canonicalSlugHint: String?,
    val familyHint: String?,
    val structuredKey: String,
    val snapshotTag: String?,
    val releaseStage: String,
    val hfRepoId: String?,
    val announcedAt: Long?,
    val apiAvailableAt: Long?,
    val weightsReleasedAt: Long?,
    val datePrecision: String,
    val contextLength: Int?,
    val inputPricePerM: Double?,
    val outputPricePerM: Double?,
    val capabilities: String,
    val modality: String?,
    val isOpenWeight: Boolean?,
    val sourceUrl: String?,
    val description: String?,
    val isVerified: Boolean,
    val payloadHash: String,
    val modelId: String?,
    val firstSeenAt: Long,
    val lastSeenAt: Long,
    val canonicalModelId: String? = null,
    val artifactKind: String? = null,
    val artifactEvidence: String? = null,
)

@Entity(
    tableName = "model_aliases",
    primaryKeys = ["source", "rawId"],
    indices = [Index("modelId")],
)
data class ModelAliasEntity(
    val source: String,
    val rawId: String,
    val modelId: String,
    val origin: String,
)

@Entity(
    tableName = "models",
    indices = [Index("vendorId"), Index("sortTimestamp"), Index("isStarred")],
)
data class ModelEntity(
    @PrimaryKey val id: String,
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
    val capabilities: String,
    val sources: String,
    val sourceUrl: String?,
    val aiSummaryZh: String?,
    val firstSeenAt: Long,
    val badge: String?,
    val isStarred: Boolean = false,
    @ColumnInfo(defaultValue = "1") val isCatalogVisible: Boolean = true,
    @ColumnInfo(defaultValue = "1") val hasReleaseEvidence: Boolean = true,
    val pricingService: String? = null,
)

@Entity(tableName = "sync_runs")
data class SyncRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAt: Long,
    val finishedAt: Long,
    val newCount: Int,
    val updatedCount: Int,
    val aiStatus: String,
    val rulesVersion: Int,
)

@Entity(tableName = "source_status")
data class SourceStatusEntity(
    @PrimaryKey val source: String,
    val enabled: Boolean,
    val lastRunAt: Long?,
    val lastDurationMs: Long?,
    val lastOk: Boolean?,
    val lastCount: Int?,
    val lastError: String?,
    val etag: String?,
    val firstSyncDone: Boolean,
)
