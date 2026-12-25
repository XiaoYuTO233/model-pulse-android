package com.yeah.modelpulse.data.local

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        SourceObservationEntity::class,
        ModelAliasEntity::class,
        ModelEntity::class,
        SyncRunEntity::class,
        SourceStatusEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class ModelPulseDatabase : RoomDatabase() {
    abstract fun modelDao(): ModelDao
    abstract fun observationDao(): ObservationDao
    abstract fun aliasDao(): AliasDao
    abstract fun syncDao(): SyncDao
}
