@file:Suppress("TooManyFunctions") // small pure tile formatters + the grid; one cohesive file.

package com.revel.obdgauge.app.van

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revel.obdgauge.app.ui.theme.GaugeAmber
import com.revel.obdgauge.app.ui.theme.GaugeRed
import com.revel.obdgauge.app.ui.theme.GaugeSparkline
import com.revel.obdgauge.app.ui.theme.GaugeStaleDim
import com.revel.obdgauge.app.ui.theme.MaintenancePanelBackground
import java.time.Duration
import java.time.Instant
import java.util.Locale
import kotlin.math.roundToInt

// OBD-104: the Van screen's admin-panel-style stat grid. Tile content is pure ([vanTiles]) so it is
// unit-tested; the composable only lays it out. Null readings are [VAN_NO_VALUE], never 0.
// Not carried by the widget payload (so no tile): FRIDGE V, COMPRESSOR, FRIDGE AREA °F·RH%.

private const val MINUS = "−"
private const val TILE_MIN_WIDTH_DP = 120
private const val MAX_COLUMNS = 5
private const val TILE_GAP_DP = 8
private const val TILE_CORNER_DP = 10
private const val TILE_VALUE_SP = 26
private const val TILE_LONG_VALUE_SP = 20
private const val LONG_VALUE_CHARS = 5
private const val XLONG_VALUE_CHARS = 8
private const val TILE_XLONG_VALUE_SP = 15
private const val TILE_LABEL_SP = 11
private const val TILE_PADDING_DP = 8
private const val DEC_VOLTS = 2
private const val DEC_AMPS = 1

enum class TileTone { NORMAL, AMBER, RED }

data class VanTile(
    val label: String,
    val value: String,
    val tag: String,
    val tone: TileTone = TileTone.NORMAL,
)

private fun signed(
    value: Double,
    decimals: Int,
): String = String.format(Locale.US, "%.${decimals}f", value).replace("-", MINUS)

/** Instantaneous house-bank power, volts × amps, rounded to whole watts; null if either is missing. */
fun formatPowerWatts(
    volts: Double?,
    amps: Double?,
): String =
    if (volts == null ||
        amps == null
    ) {
        VAN_NO_VALUE
    } else {
        (volts * amps).roundToInt().toString().replace("-", MINUS)
    }

private fun formatAmpsValue(amps: Double?): String = if (amps == null) VAN_NO_VALUE else signed(amps, DEC_AMPS)

private fun formatPlain(
    value: Double?,
    decimals: Int,
): String = if (value == null) VAN_NO_VALUE else signed(value, decimals)

private fun formatInside(cabin: VanCabin): String {
    if (cabin.tempF == null && cabin.rh == null) return VAN_NO_VALUE
    return "${formatWhole(cabin.tempF)}·${formatWhole(cabin.rh)}"
}

private fun formatLastRead(
    checkedInAt: Instant?,
    now: Instant,
): String {
    if (checkedInAt == null) return VAN_NO_VALUE
    val age = formatAge(Duration.between(checkedInAt, now))
    return if (age == "just now") age else "$age ago"
}

/** SOLAR ≥ LOAD: shore → "SHORE", sustainable → "∞", else the days-without-sun runway; none → em dash. */
private fun solarTile(forecast: VanForecast): Pair<String, String> =
    when {
        forecast.shorePlugged == true -> "SHORE" to "SOLAR ≥ LOAD"
        forecast.sustainable == true -> "∞" to "SOLAR ≥ LOAD"
        forecast.noSunDays != null -> formatPlain(forecast.noSunDays, 1) to "DAYS NO SUN"
        else -> VAN_NO_VALUE to "SOLAR ≥ LOAD"
    }

private fun TileTone.of(level: VanLevel) =
    when (level) {
        VanLevel.RED -> TileTone.RED
        VanLevel.AMBER -> TileTone.AMBER
        else -> TileTone.NORMAL
    }

/** Admin-panel order. */
fun vanTiles(
    status: VanStatus,
    now: Instant,
): List<VanTile> {
    val b = status.battery
    val (solarValue, solarLabel) = solarTile(status.forecast)
    val socLabel = if (status.forecast.socGuarded == true) "HOUSE SOC % (EST.)" else "HOUSE SOC %"
    return listOf(
        VanTile(socLabel, formatWhole(b.soc), "van-soc"),
        VanTile(solarLabel, solarValue, "van-solar"),
        VanTile("HOUSE V", formatPlain(b.volts, DEC_VOLTS), "van-volts"),
        VanTile("CURRENT A", formatAmpsValue(b.amps), "van-amps"),
        VanTile("POWER W", formatPowerWatts(b.volts, b.amps), "van-power"),
        VanTile("STARTER V", formatPlain(b.starter, 1), "van-starter", TileTone.NORMAL.of(starterLevel(b.starter))),
        VanTile(
            "FRIDGE °F",
            formatWhole(status.fridge.tempF),
            "van-fridge",
            TileTone.NORMAL.of(fridgeLevel(status.fridge.tempF)),
        ),
        VanTile("INSIDE °F · RH%", formatInside(status.cabin), "van-inside"),
        VanTile("LAST READ", formatLastRead(status.checkedInAt, now), "van-last-read"),
    )
}

/** Responsive: as many ≥120 dp columns as fit (2..5), rows of equal-weight tiles, no horizontal scroll. */
@Composable
internal fun VanStatGrid(
    tiles: List<VanTile>,
    dimmed: Boolean,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxWidth().testTag("van-grid")) {
        val columns =
            ((maxWidth + TILE_GAP_DP.dp) / (TILE_MIN_WIDTH_DP.dp + TILE_GAP_DP.dp)).toInt().coerceIn(
                2,
                MAX_COLUMNS,
            )
        Column(verticalArrangement = Arrangement.spacedBy(TILE_GAP_DP.dp)) {
            tiles.chunked(columns).forEach { row ->
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(TILE_GAP_DP.dp),
                ) {
                    row.forEach { StatTile(it, dimmed, Modifier.weight(1f).fillMaxHeight()) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun StatTile(
    tile: VanTile,
    dimmed: Boolean,
    modifier: Modifier,
) {
    val valueColor =
        when {
            dimmed -> GaugeStaleDim
            tile.tone == TileTone.RED -> GaugeRed
            tile.tone == TileTone.AMBER -> GaugeAmber
            else -> GaugeSparkline
        }
    Column(
        modifier =
            modifier
                .background(MaintenancePanelBackground, RoundedCornerShape(TILE_CORNER_DP.dp))
                .padding(TILE_PADDING_DP.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = tile.value,
            fontSize = valueSp(tile.value).sp,
            softWrap = false,
            fontWeight = FontWeight.Bold,
            color = valueColor,
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier.testTag(tile.tag),
        )
        Text(
            text = tile.label,
            fontSize = TILE_LABEL_SP.sp,
            letterSpacing = 0.5.sp,
            color = GaugeStaleDim,
            textAlign = TextAlign.Center,
        )
    }
}

/** Shrinks long values ("7h 20m ago") so a tile never wraps or clips. */
private fun valueSp(value: String): Int =
    when {
        value.length > XLONG_VALUE_CHARS -> TILE_XLONG_VALUE_SP
        value.length > LONG_VALUE_CHARS -> TILE_LONG_VALUE_SP
        else -> TILE_VALUE_SP
    }
