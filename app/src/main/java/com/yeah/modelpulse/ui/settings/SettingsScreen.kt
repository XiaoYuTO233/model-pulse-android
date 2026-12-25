package com.yeah.modelpulse.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.yeah.modelpulse.R
import com.yeah.modelpulse.ui.theme.ModelPulseTheme

private data class SettingsSection(@param:StringRes val title: Int, @param:StringRes val desc: Int)

private val sections = listOf(
    SettingsSection(R.string.settings_section_ai, R.string.settings_ai_desc),
    SettingsSection(R.string.settings_section_network, R.string.settings_network_desc),
    SettingsSection(R.string.settings_section_sources, R.string.settings_sources_desc),
    SettingsSection(R.string.settings_section_data, R.string.settings_data_desc),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    Scaffold(
        contentWindowInsets = WindowInsets.navigationBars,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.action_settings)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding)) {
            items(sections) { section ->
                ListItem(
                    supportingContent = { Text(stringResource(section.desc)) },
                    trailingContent = {
                        Text(
                            stringResource(R.string.settings_coming_soon),
                            style = MaterialTheme.typography.labelSmall,
                            color = ModelPulseTheme.extendedColors.textSecondary,
                        )
                    },
                ) {
                    Text(stringResource(section.title))
                }
                HorizontalDivider(color = ModelPulseTheme.extendedColors.border)
            }
        }
    }
}
