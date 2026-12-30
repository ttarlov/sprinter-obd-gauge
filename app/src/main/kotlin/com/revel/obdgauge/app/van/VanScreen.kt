package com.revel.obdgauge.app.van

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.revel.obdgauge.app.ui.theme.GaugeRed
import com.revel.obdgauge.app.ui.theme.GaugeSparkline
import com.revel.obdgauge.app.ui.theme.GaugeStaleDim
import java.time.Duration
import java.time.Instant

private const val SECTION_SPACING_DP = 16
private const val STATUS_DOT_DP = 10
private const val SPARKLINE_HEIGHT_DP = 72
private const val SPARKLINE_STROKE_DP = 2

/**
 * OBD-97's Van screen — stateless (state in, callbacks out), same split as `MaintenanceScreen`;
 * [VanRoute] wires the ViewModel. Reads like the dash it lives next to: forced-dark panels, big
 * bold digits, and the SAME green-less amber/red vocabulary as the gauge thresholds, with teal
 * reserved for structure and the SoC trace.
 *
 * The one memorable element is the SoC readout: house-battery charge is the number you open this
 * screen for, so it's the largest thing on it, with its own thin charge bar. Everything else is
 * deliberately quiet.
 *
 * Honesty rules: a missing reading renders [VAN_NO_VALUE], never 0; data that is only the cached
 * last-good response (not yet refreshed this session, offline, or token rejected) — or whose
 * check-in is over 6 h old — is greyed and labelled with its age, never presented as live.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VanScreen(
    state: VanUiState,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val now = Instant.ofEpochMilli(state.nowMillis)
    val status = state.cached?.status
    val level = checkInLevel(status?.checkedInAt, now)
    // Greyed unless this session has a successful fetch AND the check-in itself isn't an outage.
    val dimmed = !state.live || level == VanLevel.RED

    Surface(
        modifier = modifier.fillMaxSize().testTag("van-screen"),
        color = MaterialTheme.colorScheme.background,
    ) {
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        ) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(SECTION_SPACING_DP.dp),
                verticalArrangement = Arrangement.spacedBy(CARD_SPACING_DP.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onBack, modifier = Modifier.testTag("van-back-button")) { Text("< Back") }
                    Text(text = "Van", style = MaterialTheme.typography.headlineSmall)
                }
                if (status == null) {
                    EmptyState(state.error, state.refreshing)
                } else {
                    VanHeader(status, state, now, level)
                    VanStatGrid(vanTiles(status, now), dimmed)
                    TrendCard(status.series, dimmed)
                }
            }
        }
    }
}

@Composable
private fun EmptyState(
    error: VanError?,
    refreshing: Boolean,
) {
    Column(modifier = Modifier.fillMaxWidth().testTag("van-empty"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = "No van data yet", style = MaterialTheme.typography.titleMedium)
        Text(
            text = errorText(error) ?: if (refreshing) "Loading…" else "Pull down to refresh.",
            style = MaterialTheme.typography.bodyMedium,
            color = if (error == null) MaterialTheme.colorScheme.onBackground else GaugeRed,
        )
    }
}

@Composable
private fun VanHeader(
    status: VanStatus,
    state: VanUiState,
    now: Instant,
    level: VanLevel,
) {
    VanHeaderText(status, state, now, level, Modifier.fillMaxWidth())
}

@Composable
private fun VanHeaderText(
    status: VanStatus,
    state: VanUiState,
    now: Instant,
    level: VanLevel,
    modifier: Modifier,
) {
    val fetchedAt = state.cached?.fetchedAtEpochMillis
    Column(modifier = modifier.testTag("van-header"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = status.location.place ?: "Location unknown",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(STATUS_DOT_DP.dp).background(levelColor(level, !state.live), CircleShape))
            Text(
                text = checkInLabel(status.checkedInAt, now),
                style = MaterialTheme.typography.bodyLarge,
                color = levelColor(level, false),
                modifier = Modifier.testTag("van-checkin"),
            )
        }
        if (!state.live && fetchedAt != null) {
            val age = formatAge(Duration.between(Instant.ofEpochMilli(fetchedAt), now))
            Text(
                text = "Cached data from ${if (age == "just now") age else "$age ago"} — not live",
                style = MaterialTheme.typography.bodySmall,
                color = GaugeStaleDim,
                modifier = Modifier.testTag("van-cached-note"),
            )
        }
        errorText(state.error)?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = GaugeRed,
                modifier = Modifier.testTag("van-error"),
            )
        }
    }
}

@Composable
private fun TrendCard(
    series: List<VanSeriesPoint>,
    dimmed: Boolean,
) {
    val fractions = socFractions(series)
    Panel(Modifier.testTag("van-trend-card")) {
        CardLabel("Charge, last 24 h")
        if (fractions.size < 2) {
            Box(Modifier.fillMaxWidth().height(SPARKLINE_HEIGHT_DP.dp), contentAlignment = Alignment.CenterStart) {
                Text(text = "No history yet", style = MaterialTheme.typography.bodySmall, color = GaugeStaleDim)
            }
        } else {
            VanSparkline(
                fractions = fractions,
                height = SPARKLINE_HEIGHT_DP.dp,
                strokeWidth = SPARKLINE_STROKE_DP.dp,
                color = if (dimmed) GaugeStaleDim else GaugeSparkline,
            )
        }
    }
}
