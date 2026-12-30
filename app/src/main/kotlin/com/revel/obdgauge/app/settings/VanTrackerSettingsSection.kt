package com.revel.obdgauge.app.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.revel.obdgauge.app.ui.theme.GaugeGreen
import com.revel.obdgauge.app.ui.theme.GaugeRed
import com.revel.obdgauge.app.van.VanConnectionTest
import com.revel.obdgauge.app.van.VanTrackerSettingsViewModel

// OBD-97: Settings → "Van tracker", split out of SettingsScreen.kt (already at detekt's per-file
// function-count bar — same reason FuelTankSettingsSection.kt is its own file).

private const val ROW_SPACING_DP = 8
private const val FIELD_PADDING_DP = 6

/** Hilt-wired wrapper handed to [SettingsScreen]'s `vanTrackerSection` slot by [SettingsRoute]. */
@Composable
internal fun VanTrackerSettingsRoute(viewModel: VanTrackerSettingsViewModel = viewModel()) {
    val saved by viewModel.token.collectAsStateWithLifecycle()
    val test by viewModel.test.collectAsStateWithLifecycle()
    VanTrackerSection(
        savedToken = saved,
        test = test,
        onTokenChange = viewModel::setToken,
        onTest = viewModel::testConnection,
    )
}

/**
 * The masked widget-token paste field plus "Test connection". [savedToken] is `null` until the store
 * first loads; the field adopts it once (never clobbering what's being typed). The token is
 * read-only by design (it can fetch status, nothing else) and is excluded from backup — the caption
 * says so, and why the 401 is expected until the site side ships.
 */
@Composable
internal fun VanTrackerSection(
    savedToken: String?,
    test: VanConnectionTest,
    onTokenChange: (String) -> Unit,
    onTest: (String) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var adopted by remember { mutableStateOf(false) }
    LaunchedEffect(savedToken) {
        if (!adopted && savedToken != null) {
            text = savedToken
            adopted = true
        }
    }
    val textColor = MaterialTheme.colorScheme.onBackground
    Column(verticalArrangement = Arrangement.spacedBy(ROW_SPACING_DP.dp)) {
        Text(text = "Van tracker", style = MaterialTheme.typography.titleMedium)
        BasicTextField(
            value = text,
            onValueChange = {
                text = it
                onTokenChange(it)
            },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = textColor),
            cursorBrush = SolidColor(textColor),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            modifier =
                Modifier
                    .testTag("van-token-field")
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline)
                    .padding(FIELD_PADDING_DP.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { onTest(text) },
                enabled = test != VanConnectionTest.Testing,
                modifier = Modifier.testTag("van-test-button"),
            ) { Text("Test connection") }
            val (label, color) = testDisplay(test)
            Text(text = label, color = color, modifier = Modifier.testTag("van-test-result"))
        }
        Text(
            text = "Paste the read-only widget token. It is stored on this phone only and excluded from backups.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun testDisplay(test: VanConnectionTest): Pair<String, androidx.compose.ui.graphics.Color> {
    val neutral = MaterialTheme.colorScheme.onBackground
    return when (test) {
        VanConnectionTest.Idle -> "" to neutral
        VanConnectionTest.Testing -> "Testing…" to neutral
        VanConnectionTest.Connected -> "✓ Connected" to GaugeGreen
        VanConnectionTest.Unauthorized -> "401 — token rejected" to GaugeRed
        is VanConnectionTest.NetworkError -> "Network error" to GaugeRed
        VanConnectionTest.BadVersion -> "Unsupported data version" to GaugeRed
    }
}
