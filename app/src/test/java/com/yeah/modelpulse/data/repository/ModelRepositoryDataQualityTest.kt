package com.yeah.modelpulse.data.repository

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.yeah.modelpulse.data.local.AppPreferences
import com.yeah.modelpulse.data.local.ModelPulseDatabase
import com.yeah.modelpulse.data.local.SecureKeyStore
import com.yeah.modelpulse.data.remote.DeepSeekEnricher
import com.yeah.modelpulse.data.remote.HuggingFaceSource
import com.yeah.modelpulse.data.remote.ModelFeedSource
import com.yeah.modelpulse.data.remote.ModelsDevSource
import com.yeah.modelpulse.data.remote.OpenRouterSource
import com.yeah.modelpulse.data.remote.fixture
import com.yeah.modelpulse.data.resolve.ArtifactKind
import com.yeah.modelpulse.data.resolve.SourceId
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ModelRepositoryDataQualityTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val client = OkHttpClient()
    private val now = Instant.parse("2026-12-26T00:00:00Z").toEpochMilli()

    @Test
    fun `v1 升级首次离线读取重算厂商并保留收藏和原始证据`() = runBlocking<Unit> {
        val name = "v1-upgrade.db"
        val file = context.getDatabasePath(name)
        check(file.parentFile?.mkdirs() != false || file.parentFile?.isDirectory == true)
        SQLiteDatabase.openOrCreateDatabase(file, null).use { sql ->
            fixture("room-v1.sql").split(';').map(String::trim).filter(String::isNotEmpty).forEach { sql.execSQL(it) }
            sql.version = 1
            seedV1(sql, "mistral/glm-legacy", SourceId.MODELS_DEV, "mistral/zai-glm-5-4", "mistral", "GLM-5.4", "glm")
            seedV1(sql, "glm/glm-existing", SourceId.MODELS_DEV, "zai/glm-5.4", "glm", "GLM-5.4", "glm", false)
            seedV1(sql, "deepseek/draft-legacy", SourceId.HF, "deepseek-ai/eagle3_gemma4_12b_ttt7", "deepseek", "eagle3_gemma4_12b_ttt7")
            sql.execSQL("INSERT INTO sync_runs VALUES (1, 1, 1, 0, 0, 'DISABLED', 2)")
            sql.execSQL("""INSERT INTO source_status VALUES ('models_dev', 1, 1, 1, 1, 2, NULL, '"old"', 1)""")
        }

        Room.databaseBuilder(context, ModelPulseDatabase::class.java, name)
            .addMigrations(ModelPulseDatabase.MIGRATION_1_2).build().withDatabase { db ->
                val repo = repository(db)
                val visible = repo.catalogModels.first()
                assertEquals(1, visible.size)
                val glm = visible.single()
                assertEquals("glm", glm.vendorId)
                assertTrue(glm.isStarred)
                assertEquals("收藏时保存的摘要", glm.aiSummaryZh)
                assertNull(glm.badge)
                assertEquals(2, repo.observeObservationsForModel(glm.id).first().size)
                val archived = repo.models.first().single { it.id == "deepseek/draft-legacy" }
                assertTrue(archived.isStarred)
                assertFalse(archived.isCatalogVisible)
                assertNull(archived.badge)
                assertEquals(ArtifactKind.DRAFT, repo.observeObservationsForModel(archived.id).first().single().artifactKind)
                assertEquals(ModelRepository.RULES_VERSION, db.syncDao().latestRulesVersion())
                assertNull(db.syncDao().getAllStatuses().single().etag)
                assertTrue(db.syncDao().getAllStatuses().single().firstSyncDone)
                assertTrue(repo.exportModelsJson().contains("deepseek-ai/eagle3_gemma4_12b_ttt7"))
            }

        Room.databaseBuilder(context, ModelPulseDatabase::class.java, name)
            .addMigrations(ModelPulseDatabase.MIGRATION_1_2).build().withDatabase { db ->
                assertEquals("glm", repository(db).catalogModels.first().single().vendorId)
            }
    }

    @Test
    fun `手动刷新经过真实源解析并在窗口滑动 304 空响应与失败时保留历史`() = runBlocking<Unit> {
        val phase = AtomicInteger()
        val hfWindow = fixture("hf-window.json")
        val hfBase = fixture("hf-base.json")
        val qwen = fixture("hf-qwen.json")
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val stage = phase.get()
                    if (stage == 3) return MockResponse().setResponseCode(503)
                    return when (request.requestUrl?.encodedPath) {
                        "/models-dev" -> if (stage == 0) {
                            MockResponse().setHeader("ETag", "\"initial\"").setBody(fixture("models-dev.json"))
                        } else if (stage == 1) {
                            if (request.getHeader("If-None-Match") == "\"initial\"") MockResponse().setResponseCode(304)
                            else MockResponse().setResponseCode(412)
                        } else MockResponse().setBody("{}")
                        "/openrouter" -> if (stage == 0) MockResponse().setBody(fixture("openrouter.json"))
                            else MockResponse().setBody("""{"data":[]}""")
                        "/api/models" -> when (request.requestUrl?.queryParameter("author")) {
                            "Qwen" -> if (stage == 0) MockResponse().setBody("[$qwen]") else MockResponse().setResponseCode(500)
                            "deepseek-ai" -> if (stage == 0) MockResponse().setBody("[$hfBase]") else MockResponse().setBody(hfWindow)
                            else -> MockResponse().setResponseCode(404)
                        }
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            val feeds = listOf(
                ModelsDevSource(client, server.url("/models-dev").toString()),
                OpenRouterSource(client, server.url("/openrouter").toString()),
                HuggingFaceSource(client, listOf("Qwen", "deepseek-ai"), directBaseUrl = server.url("/").toString()),
            )
            Room.inMemoryDatabaseBuilder(context, ModelPulseDatabase::class.java).build().withDatabase { db ->
                val repo = repository(db, feeds)
                assertEquals(0, repo.sync(now).newCount)
                val qwenId = repo.catalogModels.first().single { it.vendorId == "qwen" && it.displayName.contains("27B", true) }.id
                repo.setStarred(qwenId, true)
                val originalHf = db.observationDao().getAll().single { it.rawId == "Qwen/Qwen3.5-27B" }
                val originalBase = db.observationDao().getAll().single { it.rawId == "deepseek-ai/DeepSeek-V4-Flash" }

                phase.set(1)
                val second = repo.sync(now + 1000)
                assertEquals(3, second.succeededSources)
                assertTrue(second.failures.single().reason.contains("Qwen"))
                assertEquals(0, second.newCount)
                assertTrue(repo.catalogModels.first().single { it.id == qwenId }.isStarred)
                val afterSlide = db.observationDao().getAll()
                assertEquals(originalHf.copy(modelId = qwenId), afterSlide.single { it.rawId == originalHf.rawId })
                assertEquals(originalBase.firstSeenAt, afterSlide.single { it.rawId == originalBase.rawId }.firstSeenAt)
                assertEquals(originalBase.lastSeenAt, afterSlide.single { it.rawId == originalBase.rawId }.lastSeenAt)
                assertTrue(afterSlide.any { it.artifactKind == ArtifactKind.DRAFT && it.modelId == null })
                assertTrue(repo.catalogModels.first().none { it.displayName.contains("eagle3", true) })

                phase.set(2)
                val repeated = repo.sync(now + 2000)
                assertEquals(0, repeated.newCount)
                assertEquals(0, repeated.updatedCount)
                assertEquals(afterSlide.size, db.observationDao().getAll().size)
                assertTrue(db.observationDao().getAll().any { it.source == SourceId.MODELS_DEV })
                val beforeFailure = repo.models.first()
                phase.set(3)
                assertEquals(0, repo.sync(now + 3000).succeededSources)
                assertEquals(beforeFailure, repo.models.first())
            }
        }
    }

    @Test
    fun `手动合并拆分通过仓库保留收藏并在重刷后生效`() = runBlocking<Unit> {
        MockWebServer().use { server ->
            repeat(2) { server.enqueue(MockResponse().setBody(fixture("models-dev.json"))) }
            val feeds = listOf(ModelsDevSource(client, server.url("/models-dev").toString()))
            Room.inMemoryDatabaseBuilder(context, ModelPulseDatabase::class.java).build().withDatabase { db ->
                val repo = repository(db, feeds)
                repo.sync(now)
                val models = repo.catalogModels.first()
                val glm54 = models.single { it.vendorId == "glm" && it.displayName == "GLM-5.4" }
                val glm52 = models.single { it.vendorId == "glm" && it.displayName == "GLM-5.2" }
                repo.setStarred(glm52.id, true)
                repo.mergeModels(glm52.id, glm54.id)
                assertTrue(repo.catalogModels.first().single { it.id == glm54.id }.isStarred)
                assertTrue(repo.catalogModels.first().none { it.id == glm52.id })
                val rawId = "zai/glm-5.2"
                assertTrue(repo.observeObservationsForModel(glm54.id).first().any { it.rawId == rawId })

                repo.splitObservation(SourceId.MODELS_DEV, rawId)
                val split = repo.catalogModels.first().single { "/split-" in it.id }
                assertNull(split.badge)
                repo.sync(now + 1000)
                assertTrue(repo.catalogModels.first().single { it.id == glm54.id }.isStarred)
                assertEquals(rawId, repo.observeObservationsForModel(split.id).first().single().rawId)
            }
        }
    }

    private suspend fun ModelPulseDatabase.withDatabase(test: suspend (ModelPulseDatabase) -> Unit) {
        try {
            test(this)
        } finally {
            close()
        }
    }

    private fun repository(db: ModelPulseDatabase, sources: List<ModelFeedSource> = emptyList()) = ModelRepository(
        db, db.modelDao(), db.observationDao(), db.aliasDao(), db.syncDao(), AppPreferences(context, SecureKeyStore()),
        sources, DeepSeekEnricher(client),
    )

    private fun seedV1(
        sql: SQLiteDatabase,
        modelId: String,
        source: String,
        rawId: String,
        vendor: String,
        name: String,
        family: String? = null,
        starred: Boolean = true,
    ) {
        sql.execSQL(
            """INSERT INTO models (
                id, vendorId, displayName, modality, isOpenWeight, releaseStage, datePrecision,
                sortTimestamp, capabilities, sources, aiSummaryZh, firstSeenAt, badge, isStarred
            ) VALUES (?, ?, ?, 'LLM', 0, 'GA', 'DAY', ?, '', ?, ?, ?, 'NEW', ?)""",
            arrayOf<Any?>(modelId, vendor, name, now, source, "收藏时保存的摘要".takeIf { starred }, now, if (starred) 1 else 0),
        )
        sql.execSQL(
            """INSERT INTO source_observations (
                source, rawId, vendorId, rawName, familyHint, structuredKey, releaseStage, hfRepoId,
                announcedAt, datePrecision, capabilities, isVerified, payloadHash, modelId, firstSeenAt, lastSeenAt
            ) VALUES (?, ?, ?, ?, ?, 'legacy', 'GA', ?, ?, 'DAY', '', 1, 'legacy', ?, ?, ?)""",
            arrayOf<Any?>(source, rawId, vendor, name, family, rawId.takeIf { source == SourceId.HF },
                now.takeIf { source == SourceId.MODELS_DEV }, modelId, now, now),
        )
        sql.execSQL("INSERT INTO model_aliases VALUES (?, ?, ?, 'RULE')", arrayOf<Any?>(source, rawId, modelId))
    }
}
