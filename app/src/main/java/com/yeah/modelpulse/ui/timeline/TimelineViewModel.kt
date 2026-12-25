package com.yeah.modelpulse.ui.timeline

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import com.yeah.modelpulse.R
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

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
    val filter: TimelineFilter = TimelineFilter.ALL,
    val selectedVendorIds: Set<String> = emptySet(),
    val searchActive: Boolean = false,
    val query: String = "",
    val vendorCount: Int = 24,
    val modelCount: Int = 0,
    val newCount: Int = 0,
    val lastSyncAt: Long? = null,
)

@HiltViewModel
class TimelineViewModel @Inject constructor() : ViewModel() {
    private val _state = MutableStateFlow(TimelineUiState())
    val state: StateFlow<TimelineUiState> = _state.asStateFlow()

    fun selectFilter(filter: TimelineFilter) = _state.update { it.copy(filter = filter) }

    fun toggleVendor(id: String) = _state.update {
        val ids = it.selectedVendorIds
        it.copy(selectedVendorIds = if (id in ids) ids - id else ids + id)
    }

    fun clearVendors() = _state.update { it.copy(selectedVendorIds = emptySet()) }

    fun setSearchActive(active: Boolean) = _state.update {
        it.copy(searchActive = active, query = if (active) it.query else "")
    }

    fun setQuery(query: String) = _state.update { it.copy(query = query) }
}
