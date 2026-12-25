package com.yeah.modelpulse.ui.compare

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.yeah.modelpulse.R
import com.yeah.modelpulse.ui.components.EmptyState
import com.yeah.modelpulse.ui.components.SettingsAction

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompareScreen(onOpenSettings: () -> Unit) {
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tab_compare)) },
                actions = { SettingsAction(onOpenSettings) },
            )
        },
    ) { padding ->
        EmptyState(
            title = stringResource(R.string.compare_empty_title),
            body = stringResource(R.string.compare_empty_body),
            modifier = Modifier.padding(padding),
        )
    }
}
