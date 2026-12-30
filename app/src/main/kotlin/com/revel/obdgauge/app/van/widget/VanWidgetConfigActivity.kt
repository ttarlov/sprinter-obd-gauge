package com.revel.obdgauge.app.van.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.lifecycle.lifecycleScope
import com.revel.obdgauge.app.ui.theme.ObdGaugeTheme
import kotlinx.coroutines.launch

/**
 * OBD-101: the widget's configuration screen. Launched by the launcher on placement (and, the provider being
 * `reconfigurable`, from the widget's long-press menu). The checklist is stored in THIS widget's own Glance
 * state — keyed by the appWidgetId in the launching intent — so two widgets can show different fields.
 * Backing out leaves RESULT_CANCELED, which makes the launcher drop a widget that was just being placed.
 */
class VanWidgetConfigActivity : ComponentActivity() {
    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        appWidgetId =
            intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        lifecycleScope.launch {
            val glanceId = GlanceAppWidgetManager(this@VanWidgetConfigActivity).getGlanceIdBy(appWidgetId)
            val initial =
                VanWidgetFieldSelection.read(
                    getAppWidgetState<Preferences>(
                        this@VanWidgetConfigActivity,
                        PreferencesGlanceStateDefinition,
                        glanceId,
                    ),
                )
            setContent {
                ObdGaugeTheme {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        var selected by rememberSaveable(
                            stateSaver =
                                Saver(
                                    save = { VanWidgetFieldSelection.encode(it) },
                                    restore = { VanWidgetFieldSelection.decode(it) },
                                ),
                        ) { mutableStateOf(initial) }
                        FieldChecklist(
                            selected,
                            onToggle = { selected = VanWidgetFieldSelection.toggle(selected, it) },
                        ) {
                            save(selected)
                        }
                    }
                }
            }
        }
    }

    private fun save(fields: Set<VanWidgetField>) {
        lifecycleScope.launch {
            val glanceId = GlanceAppWidgetManager(this@VanWidgetConfigActivity).getGlanceIdBy(appWidgetId)
            updateAppWidgetState(this@VanWidgetConfigActivity, glanceId) {
                it[VanWidgetFieldSelection.KEY] = VanWidgetFieldSelection.encode(fields)
            }
            VanWidget().update(this@VanWidgetConfigActivity, glanceId)
            setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
            finish()
        }
    }
}

@Composable
private fun FieldChecklist(
    selected: Set<VanWidgetField>,
    onToggle: (VanWidgetField) -> Unit,
    onDone: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("Widget fields", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Charge level and the check-in age always show. Pick what else goes on this widget.",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(bottom = 12.dp),
        )
        VanWidgetField.entries.forEach { field ->
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onToggle(field) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = field in selected, onCheckedChange = { onToggle(field) })
                Text(field.label, style = MaterialTheme.typography.bodyLarge)
            }
        }
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) { Text("Save") }
    }
}
