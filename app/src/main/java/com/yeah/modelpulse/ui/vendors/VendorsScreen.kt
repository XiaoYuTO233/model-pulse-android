package com.yeah.modelpulse.ui.vendors

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yeah.modelpulse.R
import com.yeah.modelpulse.domain.model.Region
import com.yeah.modelpulse.domain.model.Vendors
import com.yeah.modelpulse.ui.components.ModelFormatters
import com.yeah.modelpulse.ui.components.SettingsAction
import com.yeah.modelpulse.ui.components.VendorAvatar
import com.yeah.modelpulse.ui.theme.ModelPulseTheme
import com.yeah.modelpulse.ui.theme.MonoText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VendorsScreen(
    onOpenSettings: () -> Unit,
    onVendorClick: (String) -> Unit,
    viewModel: VendorsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val regionIndex = when (state.region) {
        null -> 0
        Region.OVERSEAS -> 1
        Region.DOMESTIC -> 2
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tab_vendors)) },
                actions = { SettingsAction(onOpenSettings) },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            val labels = listOf(
                stringResource(R.string.region_all, Vendors.all.size),
                stringResource(R.string.region_overseas, Vendors.inRegion(Region.OVERSEAS).size),
                stringResource(R.string.region_domestic, Vendors.inRegion(Region.DOMESTIC).size),
            )
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                labels.forEachIndexed { index, label ->
                    SegmentedButton(
                        selected = regionIndex == index,
                        onClick = {
                            viewModel.selectRegion(
                                when (index) {
                                    1 -> Region.OVERSEAS
                                    2 -> Region.DOMESTIC
                                    else -> null
                                },
                            )
                        },
                        shape = SegmentedButtonDefaults.itemShape(index, labels.size),
                    ) { Text(label) }
                }
            }
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.summaries, key = { it.vendor.id }) { summary ->
                    VendorMatrixCard(
                        summary = summary,
                        onClick = { onVendorClick(summary.vendor.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun VendorMatrixCard(
    summary: VendorSummary,
    onClick: () -> Unit,
) {
    val ext = ModelPulseTheme.extendedColors
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        border = BorderStroke(1.dp, ext.border),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                VendorAvatar(summary.vendor)
                Column(Modifier.weight(1f)) {
                    Text(summary.vendor.displayName, style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = if (summary.modelCount > 0) {
                            stringResource(R.string.vendor_model_count, summary.modelCount, summary.vendor.series)
                        } else {
                            summary.vendor.series
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val days = summary.daysSinceLastRelease
                if (days != null) {
                    val pillText = if (days == 0) {
                        stringResource(R.string.vendor_released_today)
                    } else {
                        stringResource(R.string.vendor_days_since, days)
                    }
                    val isRecent = days <= 14
                    Text(
                        text = pillText,
                        style = MonoText.small,
                        color = if (isRecent) ext.updatedBadgeFg else ext.textSecondary,
                        modifier = Modifier
                            .background(
                                color = if (isRecent) ext.updatedBadgeBg
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                shape = MaterialTheme.shapes.extraSmall,
                            )
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                } else {
                    Text(
                        stringResource(R.string.vendor_no_data),
                        style = MaterialTheme.typography.labelSmall,
                        color = ext.textSecondary,
                    )
                }
            }

            if (summary.latestModelName != null && summary.latestTimestamp != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.vendor_latest_model, summary.latestModelName),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = ModelFormatters.formatDate(
                            summary.latestTimestamp,
                            summary.latestDatePrecision ?: "DAY",
                        ),
                        style = MonoText.small,
                        color = ext.textSecondary,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }
    }
}
