package com.yeah.modelpulse.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yeah.modelpulse.R
import com.yeah.modelpulse.domain.model.Vendor
import com.yeah.modelpulse.ui.theme.ModelPulseTheme

/** 厂商圆形字母头像：厂商色只在这里点缀，不铺满卡片。 */
@Composable
fun VendorAvatar(vendor: Vendor, size: Dp = 32.dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(size)
            .background(Color(vendor.color), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = vendor.avatarLetter,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.42f).sp,
        )
    }
}

/** NEW / 更新 徽章。 */
@Composable
fun StatusBadge(text: String, isNew: Boolean, modifier: Modifier = Modifier) {
    val colors = ModelPulseTheme.extendedColors
    Text(
        text = text,
        modifier = modifier
            .background(if (isNew) colors.newBadgeBg else colors.updatedBadgeBg, MaterialTheme.shapes.extraSmall)
            .padding(horizontal = 6.dp, vertical = 1.dp),
        color = if (isNew) colors.newBadgeFg else colors.updatedBadgeFg,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
fun EmptyState(title: String, body: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = ModelPulseTheme.extendedColors.textSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun SettingsAction(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.action_settings))
    }
}
