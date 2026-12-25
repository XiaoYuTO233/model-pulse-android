package com.yeah.modelpulse.ui.timeline

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yeah.modelpulse.R
import com.yeah.modelpulse.data.repository.SyncSummary
import com.yeah.modelpulse.domain.model.Vendors
import com.yeah.modelpulse.ui.components.EmptyState
import com.yeah.modelpulse.ui.components.ModelCard
import com.yeah.modelpulse.ui.components.ModelDetailSheet
import com.yeah.modelpulse.ui.components.ModelFormatters
import com.yeah.modelpulse.ui.components.SettingsAction
import com.yeah.modelpulse.ui.components.VendorAvatar
import com.yeah.modelpulse.ui.theme.ModelPulseTheme
import com.yeah.modelpulse.ui.theme.MonoText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(
    onOpenSettings: () -> Unit,
    viewModel: TimelineViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
                        val syncSubtitle = when {
                            state.isRefreshing -> stringResource(R.string.syncing_now)
                            state.lastSyncAt != null -> stringResource(
                                R.string.last_sync_at,
                                ModelFormatters.formatRelative(state.lastSyncAt!!),
                            )
                            else -> stringResource(R.string.last_sync_never)
                        }
                        Text(
                            syncSubtitle,
                            style = MonoText.small,
                            color = ModelPulseTheme.extendedColors.textSecondary,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.setSearchActive(!state.searchActive) }) {
                        Icon(
                            if (state.searchActive) Icons.Filled.Close else Icons.Filled.Search,
                            contentDescription = stringResource(R.string.action_search),
                        )
                    }
                    IconButton(onClick = viewModel::refresh, enabled = !state.isRefreshing) {
                        Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.action_refresh))
                    }
                    SettingsAction(onOpenSettings)
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (state.isRefreshing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (state.searchActive) {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = viewModel::setQuery,
                    placeholder = { Text(stringResource(R.string.search_hint)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            Text(
                text = stringResource(R.string.tracking_summary, state.vendorCount, state.totalModelCount, state.newCount),
                style = MonoText.small,
                color = ModelPulseTheme.extendedColors.textSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            state.lastSyncSummary?.let { summary ->
                SyncStatusBanner(summary)
            }
            FilterRow(
                state = state,
                onSelect = viewModel::selectFilter,
                onToggleVendor = viewModel::toggleVendor,
                onClearVendors = viewModel::clearVendors,
            )
            HorizontalDivider(color = ModelPulseTheme.extendedColors.border)

            PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = viewModel::refresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                if (state.models.isEmpty()) {
                    val hasAnyData = state.totalModelCount > 0
                    EmptyState(
                        title = stringResource(
                            if (hasAnyData) R.string.timeline_filter_empty_title else R.string.timeline_empty_title,
                        ),
                        body = stringResource(
                            if (hasAnyData) R.string.timeline_filter_empty_body else R.string.timeline_empty_body,
                        ),
                    )
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(state.models, key = { it.id }) { model ->
                            ModelCard(
                                model = model,
                                onClick = { viewModel.openDetail(model) },
                                onToggleStar = { viewModel.toggleStar(model) },
                            )
                        }
                    }
                }
            }
        }
    }

    state.selectedModel?.let { model ->
        ModelDetailSheet(
            model = model,
            observations = state.selectedModelObservations,
            sameVendorCandidates = state.sameVendorCandidates,
            onDismiss = viewModel::closeDetail,
            onToggleStar = { viewModel.toggleStar(model) },
            onMergeInto = { targetId -> viewModel.mergeInto(model.id, targetId) },
            onSplitObservation = { src, rawId -> viewModel.splitObservation(src, rawId) },
        )
    }
}

@Composable
private fun SyncStatusBanner(summary: SyncSummary) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)) {
        if (summary.failures.isNotEmpty()) {
            val text = if (summary.succeededSources == 0) {
                stringResource(R.string.sync_failed_all, summary.failures.joinToString("、") { "${it.sourceName}(${it.reason})" })
            } else {
                stringResource(
                    R.string.sync_done_partial,
                    summary.succeededSources,
                    summary.totalSources,
                    summary.failures.joinToString("、") { it.sourceName },
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (summary.aiSkippedReason != null) {
            Text(
                text = stringResource(R.string.sync_ai_skipped, summary.aiSkippedReason),
                style = MaterialTheme.typography.labelSmall,
                color = ModelPulseTheme.extendedColors.textSecondary,
            )
        }
    }
}

@Composable
private fun FilterRow(
    state: TimelineUiState,
    onSelect: (TimelineFilter) -> Unit,
    onToggleVendor: (String) -> Unit,
    onClearVendors: () -> Unit,
) {
    var vendorMenuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TimelineFilter.entries.forEach { filter ->
            val label = if (filter == TimelineFilter.NEW) {
                stringResource(filter.label, state.newCount)
            } else {
                stringResource(filter.label)
            }
            FilterChip(
                selected = state.filter == filter,
                onClick = { onSelect(filter) },
                label = { Text(label) },
            )
        }
        Box {
            val count = state.selectedVendorIds.size
            FilterChip(
                selected = count > 0,
                onClick = { vendorMenuOpen = true },
                label = {
                    Text(stringResource(R.string.filter_vendor) + if (count > 0) " ($count)" else "")
                },
                trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) },
            )
            DropdownMenu(expanded = vendorMenuOpen, onDismissRequest = { vendorMenuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_clear)) },
                    onClick = onClearVendors,
                )
                Vendors.all.forEach { vendor ->
                    DropdownMenuItem(
                        text = { Text(vendor.displayName) },
                        leadingIcon = { VendorAvatar(vendor, size = 24.dp) },
                        trailingIcon = {
                            Checkbox(
                                checked = vendor.id in state.selectedVendorIds,
                                onCheckedChange = { onToggleVendor(vendor.id) },
                            )
                        },
                        onClick = { onToggleVendor(vendor.id) },
                    )
                }
            }
        }
    }
}
