package com.yeah.modelpulse.ui.vendors

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yeah.modelpulse.data.local.ModelEntity
import com.yeah.modelpulse.data.local.SourceObservationEntity
import com.yeah.modelpulse.data.repository.ModelRepository
import com.yeah.modelpulse.domain.model.Region
import com.yeah.modelpulse.domain.model.Vendor
import com.yeah.modelpulse.domain.model.Vendors
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class VendorSummary(
    val vendor: Vendor,
    val modelCount: Int,
    val latestModelName: String?,
    val latestTimestamp: Long?,
    val latestDatePrecision: String?,
    val daysSinceLastRelease: Int?,
)

data class VendorsUiState(
    val region: Region? = null,
    val summaries: List<VendorSummary> = emptyList(),
)

data class VendorDetailUiState(
    val vendor: Vendor? = null,
    val models: List<ModelEntity> = emptyList(),
    val selectedModel: ModelEntity? = null,
    val selectedModelObservations: List<SourceObservationEntity> = emptyList(),
)

@HiltViewModel
class VendorsViewModel @Inject constructor(
    private val repository: ModelRepository,
) : ViewModel() {

    private val regionFlow = MutableStateFlow<Region?>(null)
    private val detailVendorId = MutableStateFlow<String?>(null)
    private val detailSelectedModelId = MutableStateFlow<String?>(null)

    val state: StateFlow<VendorsUiState> = combine(
        repository.catalogModels,
        regionFlow,
    ) { models, region ->
        val summaries = buildSummaries(models, region, System.currentTimeMillis())
        VendorsUiState(region = region, summaries = summaries)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = VendorsUiState(summaries = buildSummaries(emptyList(), null, System.currentTimeMillis())),
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    private val selectedObservations = detailSelectedModelId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else repository.observeObservationsForModel(id)
    }

    val detailState: StateFlow<VendorDetailUiState> = combine(
        repository.catalogModels,
        detailVendorId,
        detailSelectedModelId,
        selectedObservations,
    ) { allModels, vendorId, selectedId, obs ->
        val vendor = vendorId?.let(Vendors::byId)
        val vendorModels = if (vendorId == null) emptyList() else allModels.filter { it.vendorId == vendorId }
        VendorDetailUiState(
            vendor = vendor,
            models = vendorModels,
            selectedModel = selectedId?.let { id -> vendorModels.firstOrNull { it.id == id } },
            selectedModelObservations = obs,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = VendorDetailUiState(),
    )

    fun selectRegion(region: Region?) {
        regionFlow.value = region
    }

    fun bindVendor(vendorId: String) {
        if (detailVendorId.value != vendorId) {
            detailVendorId.value = vendorId
            detailSelectedModelId.value = null
        }
    }

    fun openDetail(model: ModelEntity) {
        detailSelectedModelId.value = model.id
        if (model.badge != null) {
            viewModelScope.launch { repository.clearBadge(model.id) }
        }
    }

    fun closeDetail() {
        detailSelectedModelId.value = null
    }

    fun toggleStar(model: ModelEntity) {
        viewModelScope.launch { repository.setStarred(model.id, !model.isStarred) }
    }

    fun mergeInto(sourceId: String, targetId: String) {
        viewModelScope.launch {
            repository.mergeModels(sourceId, targetId)
            detailSelectedModelId.value = targetId
        }
    }

    fun splitObservation(source: String, rawId: String) {
        viewModelScope.launch {
            repository.splitObservation(source, rawId)
        }
    }

    companion object {
        private const val DAY_MS = 24L * 60 * 60 * 1000

        fun buildSummaries(
            models: List<ModelEntity>,
            region: Region?,
            nowMs: Long,
        ): List<VendorSummary> {
            val grouped = models.groupBy { it.vendorId }
            return Vendors.inRegion(region).map { vendor ->
                val list = grouped[vendor.id].orEmpty()
                val latest = list.filter { it.hasReleaseEvidence }.maxByOrNull { it.sortTimestamp }
                val days = latest?.let { ((nowMs - it.sortTimestamp) / DAY_MS).toInt().coerceAtLeast(0) }
                VendorSummary(
                    vendor = vendor,
                    modelCount = list.size,
                    latestModelName = latest?.displayName,
                    latestTimestamp = latest?.sortTimestamp,
                    latestDatePrecision = latest?.datePrecision,
                    daysSinceLastRelease = days,
                )
            }.sortedWith(
                compareByDescending<VendorSummary> { it.latestTimestamp != null }
                    .thenByDescending { it.latestTimestamp ?: 0L },
            )
        }
    }
}
