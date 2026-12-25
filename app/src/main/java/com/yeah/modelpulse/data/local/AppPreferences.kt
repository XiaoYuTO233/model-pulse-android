package com.yeah.modelpulse.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.appPrefsDataStore: DataStore<Preferences> by preferencesDataStore(name = "model_pulse_prefs")

data class UserPrefs(
    val lastSyncAt: Long? = null,
    val initialSyncDone: Boolean = false,
    val showOtherVendors: Boolean = false,
    val useMirror: Boolean = false,
    val customProxyPrefix: String = "",
    val aiEnabled: Boolean = false,
    val aiModelId: String = DEFAULT_AI_MODEL_ID,
    val aiEndpoint: String = DEFAULT_AI_ENDPOINT,
    val hasApiKey: Boolean = false,
    val aiUsageMonth: String = "",
    val aiMonthlyCalls: Int = 0,
    val aiMonthlyPromptTokens: Long = 0L,
    val aiMonthlyCompletionTokens: Long = 0L,
) {
    companion object {
        const val DEFAULT_AI_MODEL_ID = "deepseek-chat"
        const val DEFAULT_AI_ENDPOINT = "https://api.deepseek.com/chat/completions"
    }
}

@Singleton
class AppPreferences @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val secureKeyStore: SecureKeyStore,
) {
    private object Keys {
        val LAST_SYNC_AT = longPreferencesKey("last_sync_at")
        val INITIAL_SYNC_DONE = booleanPreferencesKey("initial_sync_done")
        val SHOW_OTHER_VENDORS = booleanPreferencesKey("show_other_vendors")
        val USE_MIRROR = booleanPreferencesKey("use_mirror")
        val CUSTOM_PROXY_PREFIX = stringPreferencesKey("custom_proxy_prefix")
        val AI_ENABLED = booleanPreferencesKey("ai_enabled")
        val AI_MODEL_ID = stringPreferencesKey("ai_model_id")
        val AI_ENDPOINT = stringPreferencesKey("ai_endpoint")
        val AI_KEY_CIPHERTEXT = stringPreferencesKey("ai_key_ciphertext")
        val AI_USAGE_MONTH = stringPreferencesKey("ai_usage_month")
        val AI_MONTHLY_CALLS = intPreferencesKey("ai_monthly_calls")
        val AI_MONTHLY_PROMPT_TOKENS = longPreferencesKey("ai_monthly_prompt_tokens")
        val AI_MONTHLY_COMPLETION_TOKENS = longPreferencesKey("ai_monthly_completion_tokens")
    }

    val prefs: Flow<UserPrefs> = context.appPrefsDataStore.data.map { p ->
        val currentMonth = YearMonth.now().toString()
        val storedMonth = p[Keys.AI_USAGE_MONTH] ?: ""
        val sameMonth = storedMonth == currentMonth
        UserPrefs(
            lastSyncAt = p[Keys.LAST_SYNC_AT],
            initialSyncDone = p[Keys.INITIAL_SYNC_DONE] ?: false,
            showOtherVendors = p[Keys.SHOW_OTHER_VENDORS] ?: false,
            useMirror = p[Keys.USE_MIRROR] ?: false,
            customProxyPrefix = p[Keys.CUSTOM_PROXY_PREFIX] ?: "",
            aiEnabled = p[Keys.AI_ENABLED] ?: false,
            aiModelId = p[Keys.AI_MODEL_ID]?.takeIf(String::isNotBlank) ?: UserPrefs.DEFAULT_AI_MODEL_ID,
            aiEndpoint = p[Keys.AI_ENDPOINT]?.takeIf(String::isNotBlank) ?: UserPrefs.DEFAULT_AI_ENDPOINT,
            hasApiKey = !p[Keys.AI_KEY_CIPHERTEXT].isNullOrBlank(),
            aiUsageMonth = currentMonth,
            aiMonthlyCalls = if (sameMonth) (p[Keys.AI_MONTHLY_CALLS] ?: 0) else 0,
            aiMonthlyPromptTokens = if (sameMonth) (p[Keys.AI_MONTHLY_PROMPT_TOKENS] ?: 0L) else 0L,
            aiMonthlyCompletionTokens = if (sameMonth) (p[Keys.AI_MONTHLY_COMPLETION_TOKENS] ?: 0L) else 0L,
        )
    }

    suspend fun current(): UserPrefs = prefs.first()

    suspend fun getDecryptedApiKey(): String? {
        val cipher = context.appPrefsDataStore.data.first()[Keys.AI_KEY_CIPHERTEXT]
        return secureKeyStore.decrypt(cipher)?.takeIf(String::isNotBlank)
    }

    suspend fun saveApiKey(rawKey: String) {
        val trimmed = rawKey.trim()
        context.appPrefsDataStore.edit {
            if (trimmed.isEmpty()) {
                it.remove(Keys.AI_KEY_CIPHERTEXT)
            } else {
                it[Keys.AI_KEY_CIPHERTEXT] = secureKeyStore.encrypt(trimmed)
            }
        }
    }

    suspend fun setAiEnabled(enabled: Boolean) {
        context.appPrefsDataStore.edit { it[Keys.AI_ENABLED] = enabled }
    }

    suspend fun setAiModelId(modelId: String) {
        val cleaned = modelId.trim().ifEmpty { UserPrefs.DEFAULT_AI_MODEL_ID }
        context.appPrefsDataStore.edit { it[Keys.AI_MODEL_ID] = cleaned }
    }

    suspend fun setUseMirror(useMirror: Boolean) {
        context.appPrefsDataStore.edit { it[Keys.USE_MIRROR] = useMirror }
    }

    suspend fun setCustomProxyPrefix(prefix: String) {
        context.appPrefsDataStore.edit { it[Keys.CUSTOM_PROXY_PREFIX] = prefix.trim() }
    }

    suspend fun setShowOtherVendors(show: Boolean) {
        context.appPrefsDataStore.edit { it[Keys.SHOW_OTHER_VENDORS] = show }
    }

    suspend fun recordSyncFinished(timestampMs: Long) {
        context.appPrefsDataStore.edit {
            it[Keys.LAST_SYNC_AT] = timestampMs
            it[Keys.INITIAL_SYNC_DONE] = true
        }
    }

    suspend fun recordAiUsage(callsDelta: Int, promptTokens: Long, completionTokens: Long) {
        val currentMonth = YearMonth.now().toString()
        context.appPrefsDataStore.edit {
            val sameMonth = it[Keys.AI_USAGE_MONTH] == currentMonth
            it[Keys.AI_USAGE_MONTH] = currentMonth
            it[Keys.AI_MONTHLY_CALLS] = (if (sameMonth) it[Keys.AI_MONTHLY_CALLS] ?: 0 else 0) + callsDelta
            it[Keys.AI_MONTHLY_PROMPT_TOKENS] =
                (if (sameMonth) it[Keys.AI_MONTHLY_PROMPT_TOKENS] ?: 0L else 0L) + promptTokens
            it[Keys.AI_MONTHLY_COMPLETION_TOKENS] =
                (if (sameMonth) it[Keys.AI_MONTHLY_COMPLETION_TOKENS] ?: 0L else 0L) + completionTokens
        }
    }
}
