package com.yeah.modelpulse.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yeah.modelpulse.R
import com.yeah.modelpulse.data.local.ModelEntity
import com.yeah.modelpulse.data.resolve.BadgeType
import com.yeah.modelpulse.data.resolve.DatePrecision
import com.yeah.modelpulse.domain.model.Vendors
import com.yeah.modelpulse.ui.theme.ModelPulseTheme
import com.yeah.modelpulse.ui.theme.MonoText

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModelCard(
    model: ModelEntity,
    onClick: () -> Unit,
    onToggleStar: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val vendor = Vendors.byId(model.vendorId)
    val ext = ModelPulseTheme.extendedColors

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        border = BorderStroke(1.dp, ext.border),
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            // 左侧：厂商头像 + 徽章
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (vendor != null) {
                    VendorAvatar(vendor, size = 32.dp)
                } else {
                    UnknownVendorAvatar(model.vendorId)
                }
                if (model.badge != null) {
                    val isNew = model.badge == BadgeType.NEW
                    StatusBadge(
                        text = if (isNew) stringResource(R.string.badge_new) else stringResource(R.string.badge_updated),
                        isNew = isNew,
                    )
                }
            }

            // 主体
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = model.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${vendor?.displayName ?: model.vendorId} · ${ModelFormatters.formatModelTimestamp(model.sortTimestamp, model.datePrecision)}",
                            style = MonoText.small,
                            color = ext.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = onToggleStar, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = if (model.isStarred) Icons.Filled.Star else Icons.Outlined.Star,
                            contentDescription = stringResource(R.string.action_star),
                            tint = if (model.isStarred) MaterialTheme.colorScheme.primary else ext.textSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                if (!model.aiSummaryZh.isNullOrBlank()) {
                    Text(
                        text = model.aiSummaryZh,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // 标签行（等宽元数据）
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ModelFormatters.formatContext(model.contextLength)?.let { ctx ->
                        MetaTag(stringResource(R.string.meta_context, ctx))
                    }
                    MetaTag(
                        if (model.isOpenWeight) stringResource(R.string.meta_open_weight)
                        else stringResource(R.string.meta_closed_api),
                    )
                    ModelFormatters.formatPricePair(model.inputPricePerM, model.outputPricePerM)?.let { price ->
                        MetaTag(price)
                    }
                    model.capabilities.split(',').filter(String::isNotBlank).take(3).forEach { cap ->
                        MetaTag(ModelFormatters.capabilityLabelZh(cap))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ModelDetailSheet(
    model: ModelEntity,
    onDismiss: () -> Unit,
    onToggleStar: () -> Unit,
) {
    val vendor = Vendors.byId(model.vendorId)
    val ext = ModelPulseTheme.extendedColors
    val uriHandler = LocalUriHandler.current

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (vendor != null) VendorAvatar(vendor, size = 36.dp) else UnknownVendorAvatar(model.vendorId)
                Column(Modifier.weight(1f)) {
                    Text(model.displayName, style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = vendor?.displayName ?: model.vendorId,
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.textSecondary,
                    )
                }
                IconButton(onClick = onToggleStar) {
                    Icon(
                        imageVector = if (model.isStarred) Icons.Filled.Star else Icons.Outlined.Star,
                        contentDescription = stringResource(R.string.action_star),
                        tint = if (model.isStarred) MaterialTheme.colorScheme.primary else ext.textSecondary,
                    )
                }
            }

            if (!model.aiSummaryZh.isNullOrBlank()) {
                Text(model.aiSummaryZh, style = MaterialTheme.typography.bodyMedium)
            }

            HorizontalDivider(color = ext.border)

            // 时间线字段
            DetailRow(stringResource(R.string.detail_announced_at), model.announcedAt?.let { ModelFormatters.formatDate(it, DatePrecision.DAY) })
            DetailRow(stringResource(R.string.detail_api_at), model.apiAvailableAt?.let { ModelFormatters.formatDate(it, DatePrecision.SECOND) })
            DetailRow(stringResource(R.string.detail_weights_at), model.weightsReleasedAt?.let { ModelFormatters.formatDate(it, DatePrecision.DAY) })
            DetailRow(stringResource(R.string.detail_snapshot), model.latestSnapshotTag)
            DetailRow(stringResource(R.string.detail_context), ModelFormatters.formatContext(model.contextLength))
            DetailRow(stringResource(R.string.detail_pricing), ModelFormatters.formatPricePair(model.inputPricePerM, model.outputPricePerM))
            DetailRow(
                stringResource(R.string.detail_sources),
                model.sources.split(',').filter(String::isNotBlank).joinToString(" · ") { ModelFormatters.sourceLabel(it) },
            )

            val caps = model.capabilities.split(',').filter(String::isNotBlank)
            if (caps.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    caps.forEach { MetaTag(ModelFormatters.capabilityLabelZh(it)) }
                }
            }

            if (!model.sourceUrl.isNullOrBlank()) {
                Button(
                    onClick = { runCatching { uriHandler.openUri(model.sourceUrl) } },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.action_open_source))
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String?) {
    if (value.isNullOrBlank()) return
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = ModelPulseTheme.extendedColors.textSecondary)
        Text(value, style = MonoText.small, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun MetaTag(text: String) {
    Text(
        text = text,
        style = MonoText.small,
        color = ModelPulseTheme.extendedColors.textSecondary,
        modifier = Modifier
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f), MaterialTheme.shapes.extraSmall)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun UnknownVendorAvatar(vendorId: String) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .background(Color(0xFF64748B), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = vendorId.firstOrNull()?.uppercaseChar()?.toString() ?: "?",
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
        )
    }
}
