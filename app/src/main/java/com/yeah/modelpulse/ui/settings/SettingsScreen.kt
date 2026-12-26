package com.yeah.modelpulse.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yeah.modelpulse.R
import com.yeah.modelpulse.ui.theme.ModelPulseTheme
import com.yeah.modelpulse.ui.theme.MonoText

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    val apiKeyState = rememberTextFieldState()
    var modelIdInput by rememberSaveable(state.prefs.aiModelId) { mutableStateOf(state.prefs.aiModelId) }
    var proxyInput by rememberSaveable(state.prefs.customProxyPrefix) { mutableStateOf(state.prefs.customProxyPrefix) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) viewModel.exportToUri(uri)
    }

    LaunchedEffect(state.message) {
        state.message?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.navigationBars,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.action_settings)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 1. DeepSeek AI 配置
            item {
                SectionHeader(stringResource(R.string.settings_section_ai))
                SwitchRow(
                    title = stringResource(R.string.settings_ai_enable),
                    subtitle = stringResource(R.string.settings_ai_desc),
                    checked = state.prefs.aiEnabled,
                    onCheckedChange = viewModel::setAiEnabled,
                )
                OutlinedSecureTextField(
                    state = apiKeyState,
                    label = {
                        Text(
                            if (state.prefs.hasApiKey) stringResource(R.string.settings_api_key_saved_hint)
                            else stringResource(R.string.settings_api_key_hint),
                        )
                    },
                    textObfuscationMode = TextObfuscationMode.RevealLastTyped,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )
                val currentKeyText = apiKeyState.text.toString()
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    Button(
                        onClick = {
                            viewModel.saveApiKey(currentKeyText)
                            apiKeyState.clearText()
                        },
                        enabled = currentKeyText.isNotBlank(),
                    ) {
                        Text(stringResource(R.string.action_save_key))
                    }
                    if (state.prefs.hasApiKey) {
                        OutlinedButton(onClick = { viewModel.saveApiKey("") }) {
                            Text(stringResource(R.string.action_clear_key))
                        }
                    }
                    OutlinedButton(
                        onClick = { viewModel.testConnection(currentKeyText) },
                        enabled = !state.isTestingConnection && (currentKeyText.isNotBlank() || state.prefs.hasApiKey),
                    ) {
                        Text(
                            if (state.isTestingConnection) stringResource(R.string.action_testing)
                            else stringResource(R.string.action_test_connection),
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                ) {
                    OutlinedTextField(
                        value = modelIdInput,
                        onValueChange = { modelIdInput = it },
                        label = { Text(stringResource(R.string.settings_ai_model_id)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(onClick = { viewModel.saveModelId(modelIdInput) }) {
                        Text(stringResource(R.string.action_save))
                    }
                }
                Text(
                    text = stringResource(
                        R.string.settings_ai_usage,
                        state.prefs.aiUsageMonth,
                        state.prefs.aiMonthlyCalls,
                        state.prefs.aiMonthlyPromptTokens,
                        state.prefs.aiMonthlyCompletionTokens,
                    ),
                    style = MonoText.small,
                    color = ModelPulseTheme.extendedColors.textSecondary,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            item { HorizontalDivider(color = ModelPulseTheme.extendedColors.border) }

            // 2. 网络与镜像
            item {
                SectionHeader(stringResource(R.string.settings_section_network))
                SwitchRow(
                    title = stringResource(R.string.settings_use_mirror),
                    subtitle = stringResource(R.string.settings_network_desc),
                    checked = state.prefs.useMirror,
                    onCheckedChange = viewModel::setUseMirror,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                ) {
                    OutlinedTextField(
                        value = proxyInput,
                        onValueChange = { proxyInput = it },
                        label = { Text(stringResource(R.string.settings_proxy_prefix)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(onClick = { viewModel.saveProxyPrefix(proxyInput) }) {
                        Text(stringResource(R.string.action_save))
                    }
                }
            }

            item { HorizontalDivider(color = ModelPulseTheme.extendedColors.border) }

            // 3. 数据源状态面板
            item { SectionHeader(stringResource(R.string.settings_section_sources)) }
            items(state.sources, key = { it.id }) { src ->
                val statusText = when (src.lastOk) {
                    true -> stringResource(
                        R.string.source_status_ok,
                        src.lastCount ?: 0,
                        src.lastDurationMs ?: 0L,
                    )
                    false -> stringResource(
                        R.string.source_status_fail,
                        src.lastError ?: "未知错误",
                    )
                    null -> stringResource(R.string.source_status_never)
                }
                SwitchRow(
                    title = src.displayName,
                    subtitle = if (src.lastOk == true && !src.lastError.isNullOrBlank()) {
                        stringResource(R.string.source_status_partial, statusText, src.lastError)
                    } else statusText,
                    checked = src.enabled,
                    onCheckedChange = { viewModel.setSourceEnabled(src.id, it) },
                    isError = src.lastOk == false,
                )
            }

            // 疑似重复候选
            if (state.pendingMatches.isNotEmpty()) {
                item {
                    HorizontalDivider(color = ModelPulseTheme.extendedColors.border)
                    SectionHeader(stringResource(R.string.settings_pending_matches, state.pendingMatches.size))
                }
                items(state.pendingMatches, key = { "${it.modelIdA}|${it.modelIdB}" }) { match ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("${match.nameA}  ↔  ${match.nameB}", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = stringResource(R.string.settings_pending_match_sub, (match.similarity * 100).toInt()),
                                style = MonoText.small,
                                color = ModelPulseTheme.extendedColors.textSecondary,
                            )
                        }
                        TextButton(onClick = { viewModel.mergePendingMatch(match) }) {
                            Text(stringResource(R.string.action_merge_short))
                        }
                    }
                }
            }

            item { HorizontalDivider(color = ModelPulseTheme.extendedColors.border) }

            // 4. 数据管理
            item {
                SectionHeader(stringResource(R.string.settings_section_data))
                SwitchRow(
                    title = stringResource(R.string.settings_show_other_vendors),
                    subtitle = stringResource(R.string.settings_show_other_vendors_desc),
                    checked = state.prefs.showOtherVendors,
                    onCheckedChange = viewModel::setShowOtherVendors,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    OutlinedButton(onClick = viewModel::clearAllBadges) {
                        Text(stringResource(R.string.action_clear_badges))
                    }
                    OutlinedButton(onClick = viewModel::clearCache) {
                        Text(stringResource(R.string.action_clear_cache))
                    }
                    OutlinedButton(onClick = { exportLauncher.launch("model-pulse-export.json") }) {
                        Text(stringResource(R.string.action_export_json))
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(bottom = 4.dp),
    )
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    isError: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) MaterialTheme.colorScheme.error else ModelPulseTheme.extendedColors.textSecondary,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
