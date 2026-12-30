package com.revel.obdgauge.app.van.widget

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.revel.obdgauge.app.ui.theme.GaugeAmber
import com.revel.obdgauge.app.ui.theme.GaugeGreen
import com.revel.obdgauge.app.ui.theme.GaugeNeedleAccent
import com.revel.obdgauge.app.ui.theme.GaugeRed
import com.revel.obdgauge.app.ui.theme.GaugeSparkline
import com.revel.obdgauge.app.ui.theme.GaugeStaleDim
import com.revel.obdgauge.app.ui.theme.GaugeTrackNeutral
import com.revel.obdgauge.app.ui.theme.MaintenanceTeal
import com.revel.obdgauge.app.ui.theme.VanWidgetBackground
import com.revel.obdgauge.app.ui.theme.VanWidgetInk
import com.revel.obdgauge.app.ui.theme.VanWidgetMapScrim
import com.revel.obdgauge.app.van.VAN_NO_VALUE
import com.revel.obdgauge.app.van.VanLevel
import com.revel.obdgauge.app.van.VanStatus
import com.revel.obdgauge.app.van.checkInLevel
import com.revel.obdgauge.app.van.formatAge
import com.revel.obdgauge.app.van.formatWhole
import com.revel.obdgauge.app.van.fridgeLevel
import com.revel.obdgauge.app.van.starterLevel
import java.time.Duration

// OBD-98: the widget's two layouts on one shared, pure-of-Context composable so the Glance unit tests
// render the real thing. Every number/threshold rule is the Van screen's own (VanPresentation/VanFormat):
// null → "—", signed amps, amber/red staleness off `checkedInAt`.

enum class VanWidgetLayout { COMPACT, LARGE }

/** Tap targets; [openMaps] is null when the cache has no GPS fix (the place then falls through to [openVan]). */
data class VanWidgetActions(
    val openVan: Action,
    val openMaps: Action? = null,
)

private val WidgetBackground = VanWidgetBackground
private val WidgetInk = VanWidgetInk
private val MutedLabel = GaugeStaleDim
private val BorderTeal = MaintenanceTeal

/** Dark scrim over the full-bleed map so the readouts stay legible; the map reads as a faint ghost layer. */
private val MapScrim = VanWidgetMapScrim

private const val CORNER_DP = 22
private const val BORDER_DP = 3
private const val INNER_CORNER_DP = CORNER_DP - BORDER_DP
private const val COMPACT_PAD_DP = 10
private const val LARGE_PAD_DP = 10
private const val SOC_COMPACT_SP = 30
private const val SOC_LARGE_SP = 36
private const val BODY_SP = 15
private const val LABEL_SP = 11
private const val AGE_SP = 13
private const val DOT_SP = 14
private const val PERCENT_FULL = 100f
private const val SETUP_SP = 14
private const val GAP_DP = 8
private const val HALF_GAP_DP = 4
private const val AMPS_SP = 12
private const val SOC_COLUMN_DP = 78
private const val CELLS_PER_ROW = 3

@Composable
fun VanWidgetContent(
    state: VanWidgetState,
    layout: VanWidgetLayout,
    actions: VanWidgetActions,
    config: VanWidgetConfig = VanWidgetConfig(),
    map: Bitmap? = null,
) {
    val pad = if (layout == VanWidgetLayout.COMPACT) COMPACT_PAD_DP else LARGE_PAD_DP
    // The map (when chosen + cached) is a full-bleed ghost layer: the map image fills the widget, a dark
    // scrim dims it so the readouts stay legible, and the content sits on top. No map → solid dark fill.
    val mapBg = if (VanWidgetField.MAP in config.fields) map else null
    // Thin teal outline: Glance has no border modifier, so the outer teal box shows through as a ring around
    // the inset inner box (its BORDER_DP padding is the line's width).
    Box(
        modifier =
            GlanceModifier
                .fillMaxSize()
                .background(ColorProvider(BorderTeal))
                .cornerRadius(CORNER_DP.dp)
                .clickable(actions.openVan),
    ) {
        Box(modifier = GlanceModifier.fillMaxSize().padding(BORDER_DP.dp)) {
            if (mapBg != null) {
                Image(
                    provider = ImageProvider(mapBg),
                    contentDescription = "Map of the van's last location",
                    modifier = GlanceModifier.fillMaxSize().cornerRadius(INNER_CORNER_DP.dp),
                    contentScale = ContentScale.Crop,
                )
                Box(
                    modifier =
                        GlanceModifier
                            .fillMaxSize()
                            .cornerRadius(INNER_CORNER_DP.dp)
                            .background(ColorProvider(MapScrim)),
                ) {}
            } else {
                Box(
                    modifier =
                        GlanceModifier
                            .fillMaxSize()
                            .cornerRadius(INNER_CORNER_DP.dp)
                            .background(ColorProvider(WidgetBackground)),
                ) {}
            }
            Box(
                modifier = GlanceModifier.fillMaxSize().padding(pad.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                when (state) {
                    VanWidgetState.NeedsSetup -> Message("Set up in app", layout)
                    VanWidgetState.NoData -> Message(VAN_NO_VALUE, layout)
                    is VanWidgetState.Data ->
                        if (layout == VanWidgetLayout.COMPACT) Compact(state) else Large(state, actions, config)
                }
            }
        }
    }
}

@Composable
private fun Message(
    text: String,
    layout: VanWidgetLayout,
) {
    Text(
        text = text,
        style =
            TextStyle(
                color = ColorProvider(if (text == VAN_NO_VALUE) MutedLabel else WidgetInk),
                fontSize =
                    (
                        if (layout == VanWidgetLayout.COMPACT &&
                            text == VAN_NO_VALUE
                        ) {
                            SOC_COMPACT_SP
                        } else {
                            SETUP_SP
                        }
                    ).sp,
                fontWeight = FontWeight.Bold,
            ),
    )
}

/** 2x1: the state of charge and whether to believe it. */
@Composable
private fun Compact(state: VanWidgetState.Data) {
    val view = ReadoutView.of(state)
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = view.socText,
            modifier = GlanceModifier.defaultWeight(),
            style =
                TextStyle(
                    color = ColorProvider(view.socColor),
                    fontSize = SOC_COMPACT_SP.sp,
                    fontWeight = FontWeight.Bold,
                ),
        )
        AgeBadge(view)
    }
}

/**
 * 4x2 (and taller): header (place + age), then SoC with its bar on the left and the chosen readouts in a
 * grid beside it. The map, when chosen, is the widget's full-bleed background (see [VanWidgetContent]),
 * not a cell here. The grid's row count follows the widget's real height, so a taller widget shows more.
 */
@Composable
private fun Large(
    state: VanWidgetState.Data,
    actions: VanWidgetActions,
    config: VanWidgetConfig,
) {
    val view = ReadoutView.of(state)
    val status = state.cached.status
    val fields = config.fields
    val heightDp =
        LocalSize.current.height.value
            .toInt()
    val rows = gridRows(status, fields, CELLS_PER_ROW, heightDp)
    val place = if (VanWidgetField.PLACE in fields) status.location.place ?: VAN_NO_VALUE else null
    // Top-aligned: header, then the SoC column and the field grid. Content sits over the map ghost layer.
    Column(modifier = GlanceModifier.fillMaxSize()) {
        PlaceRow(place, view, actions.openMaps)
        Spacer(GlanceModifier.height(HALF_GAP_DP.dp))
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            SocColumn(view, if (VanWidgetField.AMPS in fields) shortAmps(status.battery.amps) else null)
            Spacer(GlanceModifier.width(GAP_DP.dp))
            FieldGrid(rows, view, GlanceModifier.defaultWeight())
        }
    }
}

/** Big SoC, optionally its amps, and the charge bar. */
@Composable
private fun SocColumn(
    view: ReadoutView,
    ampsText: String?,
) {
    Column(modifier = GlanceModifier.width(SOC_COLUMN_DP.dp)) {
        Text(
            text = view.socText,
            style =
                TextStyle(
                    color = ColorProvider(view.socColor),
                    fontSize = SOC_LARGE_SP.sp,
                    fontWeight = FontWeight.Bold,
                ),
        )
        if (ampsText != null) {
            Text(
                text = ampsText,
                maxLines = 1,
                style =
                    TextStyle(
                        color = ColorProvider(view.ampsColor),
                        fontSize = AMPS_SP.sp,
                        fontWeight = FontWeight.Medium,
                    ),
            )
        }
        view.socFraction?.let {
            LinearProgressIndicator(
                progress = it,
                modifier = GlanceModifier.fillMaxWidth().padding(top = HALF_GAP_DP.dp),
                color = ColorProvider(view.barColor),
                backgroundColor = ColorProvider(GaugeTrackNeutral),
            )
        }
    }
}

/** Place name (taps to Maps when there is a fix) on the left, age badge on the right. */
@Composable
private fun PlaceRow(
    place: String?,
    view: ReadoutView,
    openMaps: Action?,
) {
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val base = GlanceModifier.defaultWeight()
        Text(
            text = place ?: "",
            modifier = if (openMaps != null) base.clickable(openMaps) else base,
            maxLines = 1,
            style =
                TextStyle(
                    color = ColorProvider(MaintenanceTeal),
                    fontSize = BODY_SP.sp,
                    fontWeight = FontWeight.Bold,
                ),
        )
        AgeBadge(view)
    }
}

@Composable
internal fun Readout(
    label: String,
    value: String,
    color: Color,
    modifier: GlanceModifier,
) {
    Column(modifier = modifier) {
        Text(text = label, maxLines = 1, style = TextStyle(color = ColorProvider(MutedLabel), fontSize = LABEL_SP.sp))
        Text(
            text = value,
            maxLines = 1,
            style = TextStyle(color = ColorProvider(color), fontSize = BODY_SP.sp, fontWeight = FontWeight.Bold),
        )
    }
}

/** The age dot + compact age: THE liveness signal. Red dot on a failed refresh, amber/red when stale. */
@Composable
private fun AgeBadge(view: ReadoutView) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text = "●", style = TextStyle(color = ColorProvider(view.dotColor), fontSize = DOT_SP.sp))
        Spacer(GlanceModifier.width(HALF_GAP_DP.dp))
        Text(
            text = view.ageText,
            style =
                TextStyle(
                    color = ColorProvider(view.dotColor),
                    fontSize = AGE_SP.sp,
                    fontWeight = FontWeight.Medium,
                ),
        )
    }
}

/**
 * All derived strings/colors for a [VanWidgetState.Data] in one place. "Dimmed" (values go grey) when
 * the data is stale (amber/red) or the last refresh failed — a stale cache is never dressed as live.
 */
internal class ReadoutView private constructor(
    status: VanStatus,
    val level: VanLevel,
    val refreshFailed: Boolean,
    age: Duration?,
) {
    private val dimmed = refreshFailed || level == VanLevel.AMBER || level == VanLevel.RED
    private val soc = status.battery.soc

    val socText: String = if (soc == null) VAN_NO_VALUE else "${formatWhole(soc)}%"
    val socFraction: Float? = soc?.let { (it.toFloat() / PERCENT_FULL).coerceIn(0f, 1f) }
    val socColor: Color = if (dimmed) GaugeStaleDim else WidgetInk
    val barColor: Color = if (dimmed) GaugeStaleDim else GaugeSparkline
    val ampsColor: Color =
        when {
            dimmed || status.battery.amps == null -> GaugeStaleDim
            status.battery.amps < 0 -> GaugeNeedleAccent
            else -> GaugeSparkline
        }
    private val starterColor: Color = levelInk(starterLevel(status.battery.starter), dimmed)
    private val fridgeColor: Color = levelInk(fridgeLevel(status.fridge.tempF), dimmed)
    private val plainColor: Color = if (dimmed) GaugeStaleDim else WidgetInk

    /** Starter and fridge keep the Van screen's amber/red thresholds; the other readouts are plain ink. */
    fun cellColor(cell: VanFieldCell): Color =
        when (cell.field) {
            VanWidgetField.STARTER -> starterColor
            VanWidgetField.FRIDGE -> fridgeColor
            else -> plainColor
        }

    val ageText: String = age?.let(::formatAge) ?: VAN_NO_VALUE
    val dotColor: Color =
        when {
            refreshFailed -> GaugeRed
            level == VanLevel.RED -> GaugeRed
            level == VanLevel.AMBER -> GaugeAmber
            level == VanLevel.NORMAL -> GaugeGreen
            else -> GaugeStaleDim
        }

    companion object {
        fun of(state: VanWidgetState.Data): ReadoutView {
            val status = state.cached.status
            val checkedIn = status.checkedInAt
            return ReadoutView(
                status = status,
                level = checkInLevel(checkedIn, state.now),
                refreshFailed = state.refreshFailed,
                age = checkedIn?.let { Duration.between(it, state.now) },
            )
        }

        private fun levelInk(
            level: VanLevel,
            dimmed: Boolean,
        ): Color =
            when {
                dimmed -> GaugeStaleDim
                level == VanLevel.RED -> GaugeRed
                level == VanLevel.AMBER -> GaugeAmber
                else -> WidgetInk
            }
    }
}
