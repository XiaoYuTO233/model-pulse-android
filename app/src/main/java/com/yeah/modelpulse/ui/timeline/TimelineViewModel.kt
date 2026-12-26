package com.yeah.modelpulse.ui.timeline

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yeah.modelpulse.R
import com.yeah.modelpulse.data.local.ModelEntity
import com.yeah.modelpulse.data.local.SourceObservationEntity
import com.yeah.modelpulse.data.repository.ModelRepository
import com.yeah.modelpulse.data.repository.SourceFailure
import com.yeah.modelpulse.data.repository.SyncSummary
import com.yeah.modelpulse.data.resolve.BadgeType
import com.yeah.modelpulse.data.resolve.Modality
import com.yeah.modelpulse.data.resolve.ProviderAliasMap
import com.yeah.modelpulse.domain.model.Vendors
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 动态页筛选芯片（以 v1.3 文档 7.3 为准）。 */
enum class TimelineFilter(@param:StringRes val label: Int) {
    ALL(R.string.filter_all),
    NEW(R.string.filter_new),
    REASONING(R.string.filter_reasoning),
    MULTIMODAL(R.string.filter_multimodal),
    OPEN_WEIGHT(R.string.filter_open_weight),
    CLOSED_API(R.string.filter_closed_api),
    IMAGE_VIDEO(R.string.filter_image_video),
}

data class TimelineUiState(
    val models: List<ModelEntity> = emptyList(),
    val totalModelCount: Int = 0,
    val vendorCount: Int = 24,
    val newCount: Int = 0,
    val filter: TimelineFilter = TimelineFilter.ALL,
    val selectedVendorIds: Set<String> = emptySet(),
    val searchActive: Boolean = false,
    val query: String = "",
    val isRefreshing: Boolean = false,
    val lastSyncAt: Long? = null,
    val lastSyncSummary: SyncSummary? = null,
    val selectedModel: ModelEntity? = null,
    val selectedModelObservations: List<SourceObservationEntity> = emptyList(),
    val sameVendorCandidates: List<ModelEntity> = emptyList(),
)

private data class FilterControls(
    val filter: TimelineFilter = TimelineFilter.ALL,
    val selectedVendorIds: Set<String> = emptySet(),
    val searchActive: Boolean = false,
    val query: String = "",
    val isRefreshing: Boolean = false,
    val lastSyncSummary: SyncSummary? = null,
    val selectedModelId: String? = null,
)

@HiltViewModel
class TimelineViewModel @Inject constructor(
    private val repository: ModelRepository,
) : ViewModel() {

    private val controls = MutableStateFlow(FilterControls())

    @OptIn(ExperimentalCoroutinesApi::class)
    private val selectedObservations = controls
        .map { it.selectedModelId }
        .distinctUntilChanged()
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else repository.observeObservationsForModel(id)
        }

    val state: StateFlow<TimelineUiState> = combine(
        repository.catalogModels,
        repository.userPrefs,
        controls,
        selectedObservations,
    ) { allModels, prefs, ctrl, obs ->
        val visibleBase = if (prefs.showOtherVendors) {
            allModels
        } else {
            allModels.filter { ProviderAliasMap.isTrackedVendor(it.vendorId) }
        }

        val newCount = visibleBase.count { it.badge == BadgeType.NEW || it.badge == BadgeType.UPDATED }
        val filtered = visibleBase.filter { m ->
            matchesFilter(m, ctrl.filter) &&
                (ctrl.selectedVendorIds.isEmpty() || m.vendorId in ctrl.selectedVendorIds) &&
                matchesQuery(m, ctrl.query)
        }
        val selected = ctrl.selectedModelId?.let { id -> allModels.firstOrNull { it.id == id } }
        val candidates = if (selected != null) {
            allModels.filter { it.vendorId == selected.vendorId && it.id != selected.id }
        } else {
            emptyList()
        }

        TimelineUiState(
            models = filtered,
            totalModelCount = visibleBase.size,
            vendorCount = Vendors.all.size,
            newCount = newCount,
            filter = ctrl.filter,
            selectedVendorIds = ctrl.selectedVendorIds,
            searchActive = ctrl.searchActive,
            query = ctrl.query,
            isRefreshing = ctrl.isRefreshing,
            lastSyncAt = prefs.lastSyncAt,
            lastSyncSummary = ctrl.lastSyncSummary,
            selectedModel = selected,
            selectedModelObservations = obs,
            sameVendorCandidates = candidates,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = TimelineUiState(),
    )

    fun refresh() {
        if (controls.value.isRefreshing) return
        viewModelScope.launch {
            controls.update { it.copy(isRefreshing = true) }
            val summary = runCatching { repository.sync() }.getOrElse { err ->
                SyncSummary(0, 0, 0, 0, listOf(SourceFailure("同步", err.message ?: "未知错误")))
            }
            controls.update { it.copy(isRefreshing = false, lastSyncSummary = summary) }
        }
    }

    fun selectFilter(filter: TimelineFilter) = controls.update { it.copy(filter = filter) }

    fun toggleVendor(id: String) = controls.update {
        val ids = it.selectedVendorIds
        it.copy(selectedVendorIds = if (id in ids) ids - id else ids + id)
    }

    fun clearVendors() = controls.update { it.copy(selectedVendorIds = emptySet()) }

    fun setSearchActive(active: Boolean) = controls.update {
        it.copy(searchActive = active, query = if (active) it.query else "")
    }

    fun setQuery(query: String) = controls.update { it.copy(query = query) }

    fun openDetail(model: ModelEntity) {
        controls.update { it.copy(selectedModelId = model.id) }
        if (model.badge != null) {
            viewModelScope.launch { repository.clearBadge(model.id) }
        }
    }

    fun closeDetail() = controls.update { it.copy(selectedModelId = null) }

    fun toggleStar(model: ModelEntity) {
        viewModelScope.launch { repository.setStarred(model.id, !model.isStarred) }
    }

    fun mergeInto(sourceId: String, targetId: String) {
        viewModelScope.launch {
            repository.mergeModels(sourceId, targetId)
            controls.update { it.copy(selectedModelId = targetId) }
        }
    }

    fun splitObservation(source: String, rawId: String) {
        viewModelScope.launch { repository.splitObservation(source, rawId) }
    }

    private fun matchesFilter(model: ModelEntity, filter: TimelineFilter): Boolean = when (filter) {
        TimelineFilter.ALL -> true
        TimelineFilter.NEW -> model.badge != null
        TimelineFilter.REASONING -> "reasoning" in model.capabilities
        TimelineFilter.MULTIMODAL -> model.modality == Modality.MULTIMODAL || "vision" in model.capabilities
        TimelineFilter.OPEN_WEIGHT -> model.isOpenWeight
        TimelineFilter.CLOSED_API -> !model.isOpenWeight
        TimelineFilter.IMAGE_VIDEO -> model.modality == Modality.IMAGE || model.modality == Modality.VIDEO
    }

    private fun matchesQuery(model: ModelEntity, query: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        val vendorName = Vendors.byId(model.vendorId)?.displayName?.lowercase().orEmpty()
        return model.displayName.lowercase().contains(q) ||
            model.vendorId.contains(q) ||
            vendorName.contains(q) ||
            (model.aiSummaryZh?.lowercase()?.contains(q) == true)
    }
}
