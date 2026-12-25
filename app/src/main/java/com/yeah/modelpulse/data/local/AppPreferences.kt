package com.yeah.modelpulse.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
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
)

@Singleton
class AppPreferences @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private object Keys {
        val LAST_SYNC_AT = longPreferencesKey("last_sync_at")
        val INITIAL_SYNC_DONE = booleanPreferencesKey("initial_sync_done")
        val SHOW_OTHER_VENDORS = booleanPreferencesKey("show_other_vendors")
    }

    val prefs: Flow<UserPrefs> = context.appPrefsDataStore.data.map { p ->
        UserPrefs(
            lastSyncAt = p[Keys.LAST_SYNC_AT],
            initialSyncDone = p[Keys.INITIAL_SYNC_DONE] ?: false,
            showOtherVendors = p[Keys.SHOW_OTHER_VENDORS] ?: false,
        )
    }

    suspend fun current(): UserPrefs = prefs.first()

    suspend fun recordSyncFinished(timestampMs: Long) {
        context.appPrefsDataStore.edit {
            it[Keys.LAST_SYNC_AT] = timestampMs
            it[Keys.INITIAL_SYNC_DONE] = true
        }
    }

    suspend fun setShowOtherVendors(show: Boolean) {
        context.appPrefsDataStore.edit {
            it[Keys.SHOW_OTHER_VENDORS] = show
        }
    }
}
