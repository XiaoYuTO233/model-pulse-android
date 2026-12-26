package com.yeah.modelpulse.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        SourceObservationEntity::class,
        ModelAliasEntity::class,
        ModelEntity::class,
        SyncRunEntity::class,
        SourceStatusEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class ModelPulseDatabase : RoomDatabase() {
    abstract fun modelDao(): ModelDao
    abstract fun observationDao(): ObservationDao
    abstract fun aliasDao(): AliasDao
    abstract fun syncDao(): SyncDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE source_observations ADD COLUMN canonicalModelId TEXT")
                db.execSQL("ALTER TABLE source_observations ADD COLUMN artifactKind TEXT")
                db.execSQL("ALTER TABLE source_observations ADD COLUMN artifactEvidence TEXT")
                db.execSQL("ALTER TABLE models ADD COLUMN isCatalogVisible INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE models ADD COLUMN hasReleaseEvidence INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE models ADD COLUMN pricingService TEXT")
                // 旧观测可以离线重算。下一次手动刷新补齐过去未保存的规范型号引用。
                db.execSQL("UPDATE source_status SET etag = NULL WHERE source = 'models_dev'")
            }
        }
    }
}
