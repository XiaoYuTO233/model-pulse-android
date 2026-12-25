package com.yeah.modelpulse.ui.compare

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yeah.modelpulse.data.local.ModelEntity
import com.yeah.modelpulse.data.repository.ModelRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CompareUiState(
    val starredModels: List<ModelEntity> = emptyList(),
    val selectedIds: Set<String> = emptySet(),
    val showCompareDialog: Boolean = false,
) {
    val selectedModels: List<ModelEntity>
        get() = starredModels.filter { it.id in selectedIds }

    val canCompare: Boolean
        get() = selectedIds.size in 2..CompareViewModel.MAX_COMPARE
}

@HiltViewModel
class CompareViewModel @Inject constructor(
    private val repository: ModelRepository,
) : ViewModel() {

    private data class SelectionState(
        val selectedIds: Set<String> = emptySet(),
        val showDialog: Boolean = false,
    )

    private val selection = MutableStateFlow(SelectionState())

    val state: StateFlow<CompareUiState> = combine(
        repository.models,
        selection,
    ) { allModels, sel ->
        val starred = allModels.filter { it.isStarred }
        val validSelected = sel.selectedIds.filterTo(linkedSetOf()) { id -> starred.any { it.id == id } }
        CompareUiState(
            starredModels = starred,
            selectedIds = validSelected,
            showCompareDialog = sel.showDialog && validSelected.size >= 2,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CompareUiState(),
    )

    fun toggleSelect(modelId: String) {
        selection.update { cur ->
            val ids = cur.selectedIds
            val next = when {
                modelId in ids -> ids - modelId
                ids.size < MAX_COMPARE -> ids + modelId
                else -> ids
            }
            cur.copy(selectedIds = next)
        }
    }

    fun clearSelection() = selection.update { it.copy(selectedIds = emptySet(), showDialog = false) }

    fun openCompareDialog() = selection.update { it.copy(showDialog = true) }

    fun closeCompareDialog() = selection.update { it.copy(showDialog = false) }

    fun unstar(modelId: String) {
        viewModelScope.launch { repository.setStarred(modelId, false) }
    }

    companion object {
        const val MAX_COMPARE = 3
    }
}
