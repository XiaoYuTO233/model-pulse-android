package com.yeah.modelpulse.ui.vendors

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yeah.modelpulse.R
import com.yeah.modelpulse.ui.components.EmptyState
import com.yeah.modelpulse.ui.components.ModelCard
import com.yeah.modelpulse.ui.components.ModelDetailSheet
import com.yeah.modelpulse.ui.components.VendorAvatar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VendorDetailScreen(
    vendorId: String,
    onBack: () -> Unit,
    viewModel: VendorsViewModel = hiltViewModel(),
) {
    LaunchedEffect(vendorId) { viewModel.bindVendor(vendorId) }
    val state by viewModel.detailState.collectAsStateWithLifecycle()

    Scaffold(
        contentWindowInsets = WindowInsets.navigationBars,
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        state.vendor?.let { VendorAvatar(it, size = 28.dp) }
                        Text(state.vendor?.displayName ?: vendorId)
                    }
                },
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
        if (state.models.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.vendor_no_data),
                body = stringResource(R.string.vendor_detail_empty_body),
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

    state.selectedModel?.let { model ->
        ModelDetailSheet(
            model = model,
            observations = state.selectedModelObservations,
            sameVendorCandidates = state.models.filter { it.id != model.id },
            onDismiss = viewModel::closeDetail,
            onToggleStar = { viewModel.toggleStar(model) },
            onMergeInto = { targetId -> viewModel.mergeInto(model.id, targetId) },
            onSplitObservation = { src, rawId -> viewModel.splitObservation(src, rawId) },
        )
    }
}
