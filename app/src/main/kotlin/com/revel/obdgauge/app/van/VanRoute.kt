package com.revel.obdgauge.app.van

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.revel.obdgauge.app.van.widget.VanRefreshScheduler

/**
 * Hilt/ViewModel-wired entry point for [com.revel.obdgauge.app.MainActivity]'s Van arm — the
 * `MaintenanceRoute` split: [VanScreen] stays testable without Hilt. Refreshes once on entry (the
 * cache renders instantly underneath), then on pull-to-refresh.
 */
@Composable
fun VanRoute(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: VanViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(Unit) { viewModel.refresh() }
    VanScreen(
        state = state,
        onRefresh = {
            viewModel.refresh()
            // OBD-98: pull-to-refresh also refreshes the home-screen widget (no-op without one).
            VanRefreshScheduler.refreshNow(context)
        },
        onBack = onBack,
        modifier = modifier,
    )
}
