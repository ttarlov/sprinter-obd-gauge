package com.revel.obdgauge.app.preflight

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.revel.obdgauge.app.settings.PreflightItem
import com.revel.obdgauge.app.ui.theme.GaugeGreen
import com.revel.obdgauge.app.ui.theme.GaugeRed
import androidx.compose.ui.unit.min as dpMin

// OBD-91: visual language deliberately reuses OBD-77's GaugeEditorOverlay/EditorCard recipe (dark
// `surface` ground + a whisper of the theme's ice-blue `primary` as tint/hairline border + a real
// elevation shadow) — this dashboard already has ONE floating-card idiom for "something important
// is asking for your attention over the gauges," and a second, differently-styled one would just
// read as inconsistent chrome. What's new here is the RED/GREEN item rows: a LOW-alpha fill + a
// stronger hairline border in the same hue, never a solid saturated block — a solid red/green fill
// at this size reads as a Material error/success toast (a system complaining), not an instrument
// panel gate a driver walks through once before pulling out. A trailing ✓ on a checked row means
// the state never depends on color alone.

private const val PREFLIGHT_SCRIM_ALPHA = 0.72f

private const val CARD_MAX_WIDTH_DP = 380
private const val CARD_MARGIN_DP = 24
private const val CARD_CORNER_DP = 20
private const val CARD_PADDING_DP = 20
private const val CARD_ELEVATION_DP = 24
private const val CARD_TINT_ALPHA = 0.07f
private const val CARD_BORDER_ALPHA = 0.35f
private const val CARD_BORDER_DP = 1

private const val ROW_SPACING_DP = 10
private const val ROW_HEIGHT_DP = 56
private const val ROW_CORNER_DP = 14
private const val ROW_HORIZONTAL_PADDING_DP = 16
private const val ROW_FILL_ALPHA = 0.16f
private const val ROW_BORDER_ALPHA = 0.55f
private const val ROW_BORDER_DP = 1

// A real ✕ glyph (not the letter "X") — matches RearrangeMode.kt/GaugePicker.kt's own dismiss
// glyph elsewhere on this dashboard, per this codebase's icon-free/plain-text-glyph style.
private const val DISMISS_GLYPH = "✕"
private const val CHECK_GLYPH = "✓"

/**
 * OBD-91: the preflight checklist popup — a dimmed full-screen scrim (the load-bearing focus
 * effect; blur is API-31+ only and is layered on separately by the caller — see this issue's KDoc
 * on `PreflightChecklistController` for why) with the checklist card centred over it. [items]
 * starts fully unchecked EVERY time this composable is (re)composed — there is no persisted
 * checked state (per-showing, per the issue's "out of scope" note); mounting/unmounting this
 * composable IS the reset, so the caller must only compose it while the overlay should show (never
 * keep it composed-but-invisible the way [com.revel.obdgauge.app.gauge.GaugeEditorOverlay] does for
 * its own collapse animation — this overlay has no such animation to preserve).
 *
 * Tapping an unchecked row turns it GREEN; a checked row doesn't un-check (one-directional, per
 * the issue's own "pressing turns them GREEN" wording — there's no spec for reverting a check).
 * The last item turning GREEN calls [onDismiss] automatically; the "✕" calls it directly. Both
 * paths are the exact same callback — the caller (`DashboardViewModel`) doesn't need to know which
 * one fired, only that the overlay is done.
 *
 * The scrim swallows every tap rather than dismissing on tap-outside (unlike
 * [com.revel.obdgauge.app.gauge.GaugeEditorOverlay]'s scrim): this is a deliberate "walk through it
 * or explicitly X out" gate, the same reasoning [com.revel.obdgauge.app.gauge.EngineOffPromptDialog]
 * gives for its own `onDismissRequest = {}`.
 */
@Composable
fun PreflightChecklistOverlay(
    items: List<PreflightItem>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var checkedIds by remember { mutableStateOf(emptySet<String>()) }
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(checkedIds, items) {
        // items.isNotEmpty(): an empty checklist (the user removed every item in Settings, feature
        // still on) has no "last item" to complete — it just sits there until the ✕, rather than
        // auto-dismissing itself the instant it appears.
        if (items.isNotEmpty() && checkedIds.size == items.size) currentOnDismiss()
    }
    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = PREFLIGHT_SCRIM_ALPHA))
                .pointerInput(Unit) { detectTapGestures {} }
                .testTag("preflight-checklist-scrim"),
        contentAlignment = Alignment.Center,
    ) {
        val cardWidth = dpMin(maxWidth - CARD_MARGIN_DP.dp * 2, CARD_MAX_WIDTH_DP.dp)
        PreflightCard(
            items = items,
            checkedIds = checkedIds,
            onCheck = { id -> checkedIds = checkedIds + id },
            onDismiss = currentOnDismiss,
            modifier = Modifier.width(cardWidth),
        )
    }
}

@Composable
private fun PreflightCard(
    items: List<PreflightItem>,
    checkedIds: Set<String>,
    onCheck: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(CARD_CORNER_DP.dp)
    val primary = MaterialTheme.colorScheme.primary
    Column(
        modifier =
            modifier
                .shadow(CARD_ELEVATION_DP.dp, shape)
                .background(MaterialTheme.colorScheme.surface, shape)
                .background(primary.copy(alpha = CARD_TINT_ALPHA), shape)
                .border(CARD_BORDER_DP.dp, primary.copy(alpha = CARD_BORDER_ALPHA), shape)
                // Swallows taps on the card's own chrome so they never fall through to the
                // dismissing... well, non-dismissing, but tap-swallowing scrim underneath.
                .pointerInput(Unit) { detectTapGestures {} }
                .padding(CARD_PADDING_DP.dp)
                .testTag("preflight-checklist-card"),
        verticalArrangement = Arrangement.spacedBy(ROW_SPACING_DP.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Preflight check",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("preflight-dismiss")) {
                Text(text = DISMISS_GLYPH, style = MaterialTheme.typography.titleLarge)
            }
        }
        items.forEach { item ->
            key(item.id) {
                val checked = item.id in checkedIds
                PreflightItemRow(
                    id = item.id,
                    text = item.text,
                    checked = checked,
                    onTap = { onCheck(item.id) },
                )
            }
        }
    }
}

/**
 * One full-width tappable row. Unchecked reads RED (a low-alpha fill + a stronger hairline border
 * in [GaugeRed], the tile threshold vocabulary's own "needs attention" hue); tapping it turns it
 * GREEN via [onTap] and disables further taps ([checked] gates `clickable`'s `enabled`) — a
 * checked row is done, not a toggle.
 */
@Composable
private fun PreflightItemRow(
    id: String,
    text: String,
    checked: Boolean,
    onTap: () -> Unit,
) {
    val tint = if (checked) GaugeGreen else GaugeRed
    val shape = RoundedCornerShape(ROW_CORNER_DP.dp)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(ROW_HEIGHT_DP.dp)
                .clip(shape)
                .background(tint.copy(alpha = ROW_FILL_ALPHA), shape)
                .border(ROW_BORDER_DP.dp, tint.copy(alpha = ROW_BORDER_ALPHA), shape)
                .clickable(enabled = !checked, onClick = onTap)
                .padding(horizontal = ROW_HORIZONTAL_PADDING_DP.dp)
                .testTag("preflight-item-$id"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = tint,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (checked) {
            Text(text = CHECK_GLYPH, color = tint, style = MaterialTheme.typography.titleMedium)
        }
    }
}
