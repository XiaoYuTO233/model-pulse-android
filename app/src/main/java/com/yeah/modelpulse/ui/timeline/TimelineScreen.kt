package com.yeah.modelpulse.ui.timeline

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yeah.modelpulse.R
import com.yeah.modelpulse.domain.model.Vendors
import com.yeah.modelpulse.ui.components.EmptyState
import com.yeah.modelpulse.ui.components.SettingsAction
import com.yeah.modelpulse.ui.components.VendorAvatar
import com.yeah.modelpulse.ui.theme.ModelPulseTheme
import com.yeah.modelpulse.ui.theme.MonoText
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(
    onOpenSettings: () -> Unit,
    viewModel: TimelineViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val notReady = stringResource(R.string.sync_not_ready)

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
                        Text(
                            stringResource(R.string.last_sync_never),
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
                    IconButton(onClick = { scope.launch { snackbarHostState.showSnackbar(notReady) } }) {
                        Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.action_refresh))
                    }
                    SettingsAction(onOpenSettings)
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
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
                text = stringResource(R.string.tracking_summary, state.vendorCount, state.modelCount, state.newCount),
                style = MonoText.small,
                color = ModelPulseTheme.extendedColors.textSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            FilterRow(
                state = state,
                onSelect = viewModel::selectFilter,
                onToggleVendor = viewModel::toggleVendor,
                onClearVendors = viewModel::clearVendors,
            )
            HorizontalDivider(color = ModelPulseTheme.extendedColors.border)
            EmptyState(
                title = stringResource(R.string.timeline_empty_title),
                body = stringResource(R.string.timeline_empty_body),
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
