package com.yeah.modelpulse.di

import android.content.Context
import androidx.room.Room
import com.yeah.modelpulse.data.local.AliasDao
import com.yeah.modelpulse.data.local.ModelDao
import com.yeah.modelpulse.data.local.ModelPulseDatabase
import com.yeah.modelpulse.data.local.ObservationDao
import com.yeah.modelpulse.data.local.SyncDao
import com.yeah.modelpulse.data.remote.DeepSeekEnricher
import com.yeah.modelpulse.data.remote.HuggingFaceSource
import com.yeah.modelpulse.data.remote.LlmTimelineSource
import com.yeah.modelpulse.data.remote.ModelFeedSource
import com.yeah.modelpulse.data.remote.ModelsDevSource
import com.yeah.modelpulse.data.remote.OpenRouterSource
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Singleton
import okhttp3.Cache
import okhttp3.OkHttpClient

@Module
@InstallIn(SingletonComponent::class)
object AppModules {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): ModelPulseDatabase =
        Room.databaseBuilder(context, ModelPulseDatabase::class.java, "model_pulse.db")
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()

    @Provides
    fun provideModelDao(db: ModelPulseDatabase): ModelDao = db.modelDao()

    @Provides
    fun provideObservationDao(db: ModelPulseDatabase): ObservationDao = db.observationDao()

    @Provides
    fun provideAliasDao(db: ModelPulseDatabase): AliasDao = db.aliasDao()

    @Provides
    fun provideSyncDao(db: ModelPulseDatabase): SyncDao = db.syncDao()

    @Provides
    @Singleton
    fun provideOkHttpClient(@ApplicationContext context: Context): OkHttpClient {
        val cacheDir = File(context.cacheDir, "http_cache")
        return OkHttpClient.Builder()
            .cache(Cache(cacheDir, 16L * 1024 * 1024))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    @Provides
    @Singleton
    fun provideFeedSources(client: OkHttpClient): List<@JvmSuppressWildcards ModelFeedSource> = listOf(
        OpenRouterSource(client),
        ModelsDevSource(client),
        LlmTimelineSource(client),
        HuggingFaceSource(client),
    )

    @Provides
    @Singleton
    fun provideDeepSeekEnricher(client: OkHttpClient): DeepSeekEnricher = DeepSeekEnricher(client)
}
