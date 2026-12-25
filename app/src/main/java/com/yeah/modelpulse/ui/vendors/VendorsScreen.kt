package com.yeah.modelpulse.ui.vendors

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.yeah.modelpulse.R
import com.yeah.modelpulse.domain.model.Region
import com.yeah.modelpulse.domain.model.Vendor
import com.yeah.modelpulse.domain.model.Vendors
import com.yeah.modelpulse.ui.components.SettingsAction
import com.yeah.modelpulse.ui.components.VendorAvatar
import com.yeah.modelpulse.ui.theme.ModelPulseTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VendorsScreen(onOpenSettings: () -> Unit) {
    // index: 0 全部, 1 海外, 2 国产
    var regionIndex by rememberSaveable { mutableStateOf(0) }
    val region = when (regionIndex) {
        1 -> Region.OVERSEAS
        2 -> Region.DOMESTIC
        else -> null
    }
    val vendors = Vendors.inRegion(region)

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
                        onClick = { regionIndex = index },
                        shape = SegmentedButtonDefaults.itemShape(index, labels.size),
                    ) { Text(label) }
                }
            }
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(vendors, key = { it.id }) { VendorCard(it) }
            }
        }
    }
}

@Composable
private fun VendorCard(vendor: Vendor) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        border = BorderStroke(1.dp, ModelPulseTheme.extendedColors.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            VendorAvatar(vendor)
            Column(Modifier.weight(1f)) {
                Text(vendor.displayName, style = MaterialTheme.typography.titleSmall)
                Text(
                    vendor.series,
                    style = MaterialTheme.typography.bodySmall,
                    color = ModelPulseTheme.extendedColors.textSecondary,
                )
            }
            Text(
                stringResource(R.string.vendor_no_data),
                style = MaterialTheme.typography.labelSmall,
                color = ModelPulseTheme.extendedColors.textSecondary,
            )
        }
    }
}
