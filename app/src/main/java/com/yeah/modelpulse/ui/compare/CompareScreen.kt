package com.yeah.modelpulse.ui.compare

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yeah.modelpulse.R
import com.yeah.modelpulse.data.local.ModelEntity
import com.yeah.modelpulse.domain.model.Vendors
import com.yeah.modelpulse.ui.components.EmptyState
import com.yeah.modelpulse.ui.components.ModelFormatters
import com.yeah.modelpulse.ui.components.SettingsAction
import com.yeah.modelpulse.ui.components.VendorAvatar
import com.yeah.modelpulse.ui.theme.ModelPulseTheme
import com.yeah.modelpulse.ui.theme.MonoText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompareScreen(
    onOpenSettings: () -> Unit,
    viewModel: CompareViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tab_compare)) },
                actions = {
                    if (state.selectedIds.isNotEmpty()) {
                        TextButton(onClick = viewModel::clearSelection) {
                            Text(stringResource(R.string.action_clear))
                        }
                    }
                    SettingsAction(onOpenSettings)
                },
            )
        },
        bottomBar = {
            if (state.starredModels.size >= 2) {
                Column {
                    HorizontalDivider(color = ModelPulseTheme.extendedColors.border)
                    Button(
                        onClick = viewModel::openCompareDialog,
                        enabled = state.canCompare,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Text(
                            if (state.canCompare) {
                                stringResource(R.string.compare_action_ready, state.selectedIds.size)
                            } else {
                                stringResource(R.string.compare_action_hint, state.selectedIds.size, CompareViewModel.MAX_COMPARE)
                            },
                        )
                    }
                }
            }
        },
    ) { padding ->
        if (state.starredModels.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.compare_empty_title),
                body = stringResource(R.string.compare_empty_body),
                modifier = Modifier.padding(padding),
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.starredModels, key = { it.id }) { model ->
                    val checked = model.id in state.selectedIds
                    val enabled = checked || state.selectedIds.size < CompareViewModel.MAX_COMPARE
                    StarredSelectableCard(
                        model = model,
                        checked = checked,
                        enabled = enabled,
                        onToggleSelect = { viewModel.toggleSelect(model.id) },
                        onRemoveStar = { viewModel.unstar(model.id) },
                    )
                }
            }
        }
    }

    if (state.showCompareDialog) {
        CompareMatrixDialog(
            models = state.selectedModels,
            onDismiss = viewModel::closeCompareDialog,
        )
    }
}

@Composable
private fun StarredSelectableCard(
    model: ModelEntity,
    checked: Boolean,
    enabled: Boolean,
    onToggleSelect: () -> Unit,
    onRemoveStar: () -> Unit,
) {
    val vendor = Vendors.byId(model.vendorId)
    val ext = ModelPulseTheme.extendedColors
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        border = BorderStroke(
            width = if (checked) 1.5.dp else 1.dp,
            color = if (checked) MaterialTheme.colorScheme.primary else ext.border,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onToggleSelect),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Checkbox(
                checked = checked,
                enabled = enabled,
                onCheckedChange = { onToggleSelect() },
            )
            if (vendor != null) VendorAvatar(vendor, size = 28.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    model.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = listOfNotNull(
                    vendor?.displayName ?: model.vendorId,
                    ModelFormatters.formatContext(model.contextLength),
                    ModelFormatters.formatPricePair(model.inputPricePerM, model.outputPricePerM),
                ).joinToString(" · ")
                Text(meta, style = MonoText.small, color = ext.textSecondary, maxLines = 1)
            }
            IconButton(onClick = onRemoveStar) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = stringResource(R.string.action_unstar),
                    tint = ext.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun CompareMatrixDialog(
    models: List<ModelEntity>,
    onDismiss: () -> Unit,
) {
    val labelWidth = 88.dp
    val colWidth = 148.dp
    val ext = ModelPulseTheme.extendedColors

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.compare_dialog_title, models.size)) },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
        text = {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState()),
            ) {
                // 表头：模型名
                Row(modifier = Modifier.padding(bottom = 8.dp)) {
                    Spacer(Modifier.width(labelWidth))
                    models.forEach { m ->
                        Text(
                            text = m.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .width(colWidth)
                                .padding(horizontal = 6.dp),
                        )
                    }
                }
                HorizontalDivider(color = ext.border)

                @Composable
                fun CompareRow(label: String, mono: Boolean = false, valueOf: (ModelEntity) -> String) {
                    Row(
                        modifier = Modifier.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            color = ext.textSecondary,
                            modifier = Modifier.width(labelWidth),
                        )
                        models.forEach { m ->
                            Text(
                                text = valueOf(m),
                                style = if (mono) MonoText.small else MaterialTheme.typography.bodySmall,
                                modifier = Modifier
                                    .width(colWidth)
                                    .padding(horizontal = 6.dp),
                            )
                        }
                    }
                    HorizontalDivider(color = ext.border)
                }

                CompareRow(stringResource(R.string.compare_row_vendor)) { m ->
                    Vendors.byId(m.vendorId)?.displayName ?: m.vendorId
                }
                CompareRow(stringResource(R.string.compare_row_release), mono = true) { m ->
                    if (m.hasReleaseEvidence) ModelFormatters.formatDate(m.sortTimestamp, m.datePrecision) else "—"
                }
                CompareRow(stringResource(R.string.compare_row_context), mono = true) { m ->
                    ModelFormatters.formatContext(m.contextLength) ?: "—"
                }
                CompareRow(stringResource(R.string.compare_row_price), mono = true) { m ->
                    ModelFormatters.formatPricePair(m.inputPricePerM, m.outputPricePerM) ?: "—"
                }
                CompareRow(stringResource(R.string.compare_row_open)) { m ->
                    if (m.isOpenWeight) "开源权重" else "闭源 API"
                }
                CompareRow(stringResource(R.string.compare_row_stage), mono = true) { m ->
                    m.releaseStage
                }
                CompareRow(stringResource(R.string.compare_row_caps)) { m ->
                    m.capabilities.split(',')
                        .filter(String::isNotBlank)
                        .joinToString("、") { ModelFormatters.capabilityLabelZh(it) }
                        .ifEmpty { "—" }
                }
                CompareRow(stringResource(R.string.compare_row_summary)) { m ->
                    m.aiSummaryZh?.takeIf(String::isNotBlank) ?: "—"
                }
                Spacer(Modifier.height(4.dp))
            }
        },
    )
}
