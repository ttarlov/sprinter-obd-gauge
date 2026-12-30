package com.revel.obdgauge.app.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

// OBD-96: the fuel tank capacity row, split out of SettingsScreen.kt (already at detekt's per-file
// function-count bar — same reason PreflightSettingsSection.kt is its own file).

private const val FIELD_WIDTH_DP = 72
private const val ROW_SPACING_DP = 8
private const val FIELD_PADDING_DP = 6

/**
 * Settings → Fuel tank: the capacity (US gallons) the fuel tile's "~NNN mi" range estimate
 * multiplies by. The shown default is a to-confirm seed (see `DEFAULT_TANK_CAPACITY_GALLONS`), so the
 * caption says to enter the real usable capacity. Same commit-on-parseable, local-text-while-focused
 * discipline as the threshold fields: a blank or non-positive entry commits nothing, so the last
 * valid capacity stays persisted.
 */
@Composable
internal fun FuelTankSection(
    capacityGallons: Double,
    onSetCapacity: (Double) -> Unit,
) {
    var text by remember { mutableStateOf(capacityGallons.toString()) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(capacityGallons, focused) {
        if (!focused) text = capacityGallons.toString()
    }
    val textColor = MaterialTheme.colorScheme.onBackground
    Column(verticalArrangement = Arrangement.spacedBy(ROW_SPACING_DP.dp)) {
        Text(text = "Fuel tank", style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = "Tank capacity (US gal)", modifier = Modifier.weight(1f))
            BasicTextField(
                value = text,
                onValueChange = { updated ->
                    text = updated
                    updated.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }?.let(onSetCapacity)
                },
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = textColor),
                cursorBrush = SolidColor(textColor),
                singleLine = true,
                modifier =
                    Modifier
                        .testTag("tank-capacity-field")
                        .width(FIELD_WIDTH_DP.dp)
                        .border(1.dp, MaterialTheme.colorScheme.outline)
                        .padding(FIELD_PADDING_DP.dp)
                        .onFocusChanged { focused = it.isFocused },
            )
        }
        Text(
            text = "24.5 is an unconfirmed default. Enter your usable capacity so the fuel tile's range reads true.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
