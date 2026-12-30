package com.revel.obdgauge.app.van

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revel.obdgauge.app.ui.theme.GaugeAmber
import com.revel.obdgauge.app.ui.theme.GaugeRed
import com.revel.obdgauge.app.ui.theme.GaugeStaleDim
import com.revel.obdgauge.app.ui.theme.GaugeTrackNeutral
import com.revel.obdgauge.app.ui.theme.MaintenancePanelBackground
import com.revel.obdgauge.app.ui.theme.MaintenanceTeal

// OBD-97: the Van screen's shared building blocks, split out of VanScreen.kt (detekt's per-file
// function-count bar — same reason settings/FuelTankSettingsSection.kt is its own file).

internal const val CARD_SPACING_DP = 12
private const val PANEL_CORNER_RADIUS_DP = 12
private const val PANEL_BORDER_WIDTH_DP = 1
private const val PANEL_PADDING_DP = 14
private const val LABEL_LETTER_SPACING_SP = 0.5

@Composable
internal fun CardLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaintenanceTeal,
        letterSpacing = LABEL_LETTER_SPACING_SP.sp,
    )
}

@Composable
internal fun Panel(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(MaintenancePanelBackground, RoundedCornerShape(PANEL_CORNER_RADIUS_DP.dp))
                .border(PANEL_BORDER_WIDTH_DP.dp, GaugeTrackNeutral, RoundedCornerShape(PANEL_CORNER_RADIUS_DP.dp))
                .padding(PANEL_PADDING_DP.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

/** Threshold/staleness color; [dimmed] collapses everything to the stale grey. */
@Composable
internal fun levelColor(
    level: VanLevel,
    dimmed: Boolean,
): Color =
    when {
        dimmed -> GaugeStaleDim
        level == VanLevel.RED -> GaugeRed
        level == VanLevel.AMBER -> GaugeAmber
        else -> MaterialTheme.colorScheme.onBackground
    }
