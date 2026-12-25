package com.yeah.modelpulse.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ModelDao {
    @Query("SELECT * FROM models ORDER BY sortTimestamp DESC, displayName ASC")
    fun observeAll(): Flow<List<ModelEntity>>

    @Query("SELECT * FROM models")
    suspend fun getAll(): List<ModelEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(models: List<ModelEntity>)

    @Query("DELETE FROM models WHERE id NOT IN (:activeIds)")
    suspend fun deleteNotIn(activeIds: List<String>)

    @Query("DELETE FROM models")
    suspend fun deleteAll()

    @Query("UPDATE models SET isStarred = :starred WHERE id = :id")
    suspend fun setStarred(id: String, starred: Boolean)

    @Query("UPDATE models SET badge = NULL WHERE id = :id")
    suspend fun clearBadge(id: String)

    @Query("UPDATE models SET badge = NULL WHERE badge IS NOT NULL")
    suspend fun clearAllBadges()

    @Query("UPDATE models SET aiSummaryZh = :summary WHERE id = :id")
    suspend fun updateAiSummary(id: String, summary: String)

    @Query("UPDATE models SET vendorId = :vendorId WHERE id = :id")
    suspend fun updateVendorId(id: String, vendorId: String)
}

@Dao
interface ObservationDao {
    @Query("SELECT * FROM source_observations")
    suspend fun getAll(): List<SourceObservationEntity>

    @Query("SELECT * FROM source_observations WHERE source = :source")
    suspend fun getBySource(source: String): List<SourceObservationEntity>

    @Query("SELECT * FROM source_observations WHERE modelId = :modelId")
    fun observeByModelId(modelId: String): Flow<List<SourceObservationEntity>>

    @Query("SELECT * FROM source_observations WHERE modelId = :modelId")
    suspend fun getByModelId(modelId: String): List<SourceObservationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<SourceObservationEntity>)

    @Query("DELETE FROM source_observations WHERE source = :source")
    suspend fun deleteBySource(source: String)

    @Query("DELETE FROM source_observations")
    suspend fun deleteAll()
}

@Dao
interface AliasDao {
    @Query("SELECT * FROM model_aliases")
    suspend fun getAll(): List<ModelAliasEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<ModelAliasEntity>)

    @Query("UPDATE model_aliases SET modelId = :targetModelId, origin = :origin WHERE modelId = :sourceModelId")
    suspend fun redirectModel(sourceModelId: String, targetModelId: String, origin: String)

    @Query("UPDATE model_aliases SET modelId = :newModelId, origin = :origin WHERE source = :source AND rawId = :rawId")
    suspend fun setAlias(source: String, rawId: String, newModelId: String, origin: String)
}

@Dao
interface SyncDao {
    @Insert
    suspend fun insertRun(run: SyncRunEntity)

    @Query("SELECT * FROM source_status")
    suspend fun getAllStatuses(): List<SourceStatusEntity>

    @Query("SELECT * FROM source_status")
    fun observeStatuses(): Flow<List<SourceStatusEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStatus(status: SourceStatusEntity)
}
