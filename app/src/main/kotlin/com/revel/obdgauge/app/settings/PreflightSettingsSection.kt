package com.revel.obdgauge.app.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

// OBD-91: split out of SettingsScreen.kt — that file's own comments already flag it as sitting at
// detekt's per-file function-count bar (see the OBD-70 "inlined rather than its own private fun"
// note there), and `GaugeRenderCodec.kt`/`PreflightChecklistCodec.kt` already set the "the new
// feature's own file, called from the screen" precedent for exactly this situation.

private const val ROW_SPACING_DP = 8
private const val FIELD_WIDTH_DP = 200
private const val FIELD_HORIZONTAL_PADDING_DP = 4

/**
 * OBD-91: the Settings screen's "Preflight checklist" section — the enable [Switch] plus the
 * editable item list (add via text field, remove via a per-row button), mirroring
 * [SettingsScreen]'s existing `DisplaySection` toggle shape and `GaugesSection`'s per-row-button
 * list shape respectively. Stateless like every other section in this file — [items] in display
 * order, [onAddItem] receives the raw (not yet sanitized — `SettingsViewModel.addPreflightChecklist
 * Item` does that) typed text.
 */
@Composable
internal fun PreflightSection(
    enabled: Boolean,
    onSetEnabled: (Boolean) -> Unit,
    items: List<PreflightItem>,
    onAddItem: (String) -> Unit,
    onRemoveItem: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(ROW_SPACING_DP.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = "Preflight checklist", modifier = Modifier.weight(1f))
            Switch(
                checked = enabled,
                onCheckedChange = onSetEnabled,
                modifier = Modifier.testTag("preflight-enabled-switch"),
            )
        }
        Text(
            text = "Pops on launch and after an ignition cycle; tap an item to check it off.",
            style = MaterialTheme.typography.labelSmall,
        )
        items.forEach { item ->
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(text = item.text, modifier = Modifier.weight(1f))
                TextButton(
                    onClick = { onRemoveItem(item.id) },
                    modifier = Modifier.testTag("preflight-remove-${item.id}"),
                ) {
                    Text("Remove")
                }
            }
        }
        HorizontalDivider()
        PreflightAddItemRow(onAddItem)
    }
}

/**
 * The "type a new item, tap Add" row — local text-field state cleared on a successful add, same
 * "hand-rolled [BasicTextField], not Material3's OutlinedTextField" style `ThresholdField` already
 * uses in this file (lightweight; see that composable's own KDoc for why).
 */
@Composable
private fun PreflightAddItemRow(onAddItem: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val textColor = MaterialTheme.colorScheme.onBackground
    Row(verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = text,
            onValueChange = { text = it },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = textColor),
            cursorBrush = SolidColor(textColor),
            singleLine = true,
            modifier =
                Modifier
                    .testTag("preflight-add-item-field")
                    .width(FIELD_WIDTH_DP.dp)
                    .border(1.dp, MaterialTheme.colorScheme.outline)
                    .padding(FIELD_HORIZONTAL_PADDING_DP.dp),
        )
        TextButton(
            onClick = {
                onAddItem(text)
                text = ""
            },
            modifier = Modifier.testTag("preflight-add-item-button"),
        ) {
            Text("Add")
        }
    }
}
