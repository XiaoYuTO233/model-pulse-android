package com.yeah.modelpulse.ui.settings

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yeah.modelpulse.data.local.AppPreferences
import com.yeah.modelpulse.data.local.SourceStatusEntity
import com.yeah.modelpulse.data.local.UserPrefs
import com.yeah.modelpulse.data.repository.ModelRepository
import com.yeah.modelpulse.data.resolve.PendingMatch
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SourceRowState(
    val id: String,
    val displayName: String,
    val enabled: Boolean,
    val lastOk: Boolean?,
    val lastDurationMs: Long?,
    val lastCount: Int?,
    val lastError: String?,
)

data class SettingsUiState(
    val prefs: UserPrefs = UserPrefs(),
    val sources: List<SourceRowState> = emptyList(),
    val pendingMatches: List<PendingMatch> = emptyList(),
    val isTestingConnection: Boolean = false,
    val message: String? = null,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val preferences: AppPreferences,
    private val repository: ModelRepository,
) : ViewModel() {

    private data class TransientState(
        val isTesting: Boolean = false,
        val message: String? = null,
    )

    private val transient = MutableStateFlow(TransientState())

    val state: StateFlow<SettingsUiState> = combine(
        preferences.prefs,
        repository.sourceStatuses,
        repository.pendingMatches,
        transient,
    ) { prefs, statuses, pending, tr ->
        val statusById = statuses.associateBy(SourceStatusEntity::source)
        val rows = repository.registeredSources().map { src ->
            val st = statusById[src.id]
            SourceRowState(
                id = src.id,
                displayName = src.displayName,
                enabled = st?.enabled ?: true,
                lastOk = st?.lastOk,
                lastDurationMs = st?.lastDurationMs,
                lastCount = st?.lastCount,
                lastError = st?.lastError,
            )
        }
        SettingsUiState(
            prefs = prefs,
            sources = rows,
            pendingMatches = pending,
            isTestingConnection = tr.isTesting,
            message = tr.message,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState(),
    )

    fun setAiEnabled(enabled: Boolean) = viewModelScope.launch { preferences.setAiEnabled(enabled) }

    fun saveApiKey(key: String) = viewModelScope.launch {
        preferences.saveApiKey(key)
        transient.update { it.copy(message = if (key.isBlank()) "已清除 API Key" else "API Key 已加密保存") }
    }

    fun saveModelId(modelId: String) = viewModelScope.launch {
        preferences.setAiModelId(modelId)
        transient.update { it.copy(message = "模型 ID 已保存") }
    }

    fun testConnection(inputKey: String) {
        if (transient.value.isTesting) return
        viewModelScope.launch {
            transient.update { it.copy(isTesting = true, message = null) }
            val result = repository.testDeepSeekConnection(inputKey.takeIf(String::isNotBlank))
            val msg = result.fold(
                onSuccess = { ms -> "连接成功（耗时 ${ms}ms）" },
                onFailure = { e -> "连接失败：${e.message ?: e.javaClass.simpleName}" },
            )
            transient.update { it.copy(isTesting = false, message = msg) }
        }
    }

    fun setUseMirror(useMirror: Boolean) = viewModelScope.launch { preferences.setUseMirror(useMirror) }

    fun saveProxyPrefix(prefix: String) = viewModelScope.launch {
        preferences.setCustomProxyPrefix(prefix)
        transient.update { it.copy(message = "代理前缀已保存") }
    }

    fun setSourceEnabled(sourceId: String, enabled: Boolean) = viewModelScope.launch {
        repository.setSourceEnabled(sourceId, enabled)
    }

    fun mergePendingMatch(match: PendingMatch) = viewModelScope.launch {
        repository.mergeModels(match.modelIdB, match.modelIdA)
        transient.update { it.copy(message = "已合并：${match.nameB} → ${match.nameA}") }
    }

    fun setShowOtherVendors(show: Boolean) = viewModelScope.launch {
        preferences.setShowOtherVendors(show)
    }

    fun clearAllBadges() = viewModelScope.launch {
        repository.clearAllBadges()
        transient.update { it.copy(message = "已清除所有 NEW / 更新 标记") }
    }

    fun clearCache() = viewModelScope.launch {
        repository.clearLocalCache()
        transient.update { it.copy(message = "本地缓存已清空") }
    }

    fun exportToUri(uri: Uri) = viewModelScope.launch {
        val msg = runCatching {
            val json = repository.exportModelsJson()
            withContext(Dispatchers.IO) {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                } ?: error("无法写入目标文件")
            }
            "已导出本地 JSON"
        }.getOrElse { e -> "导出失败：${e.message ?: e.javaClass.simpleName}" }
        transient.update { it.copy(message = msg) }
    }

    fun consumeMessage() = transient.update { it.copy(message = null) }
}
