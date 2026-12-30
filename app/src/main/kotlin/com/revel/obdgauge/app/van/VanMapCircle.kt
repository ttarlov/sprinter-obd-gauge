package com.revel.obdgauge.app.van

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.revel.obdgauge.app.ui.theme.GaugeStaleDim
import com.revel.obdgauge.app.ui.theme.GaugeTrackNeutral
import com.revel.obdgauge.app.ui.theme.MaintenanceTeal

// OBD-100: the circular frame around the Van map, plus the injectable slot and the placeholder stub.

internal const val VAN_MAP_DIAMETER_DP = 132
private const val MARKER_BLUE_ARGB = 0xFF3D9BFF
private const val BACKDROP_ARGB = 0xFF11151C
private const val RING_WIDTH_DP = 2
private const val STUB_ARROW_SIZE_DP = 36
private const val STUB_DOT_RADIUS_FRACTION = 0.3f
private const val STUB_STROKE_DP = 1.5f

/** The van marker blue — shared by the Compose stub and the real map's bitmap icon. */
internal val VanMarkerBlue = Color(MARKER_BLUE_ARGB)
internal val VanMapBackdrop = Color(BACKDROP_ARGB)

/**
 * The map slot. [VanScreen] defaults to [VanMapPlaceholder] so previews, the demo flavor and Roborazzi never touch
 * the Maps SDK (a real GoogleMap can't render under Robolectric); only [VanRoute] passes [GuardedVanMap].
 */
typealias VanMapSlot = @Composable (location: VanLocation, modifier: Modifier, onClick: () -> Unit) -> Unit

/** Clips [content] to a circle with a thin teal ring; the whole disc is the tap target. */
@Composable
internal fun VanMapCircle(
    location: VanLocation,
    onOpenMap: (lat: Double, lon: Double) -> Unit,
    map: VanMapSlot,
) {
    val center = mapCenter(location)
    val open = { if (center != null) onOpenMap(center.lat, center.lon) }
    Box(
        modifier =
            Modifier
                .size(VAN_MAP_DIAMETER_DP.dp)
                .testTag("van-map")
                .clip(CircleShape)
                .border(RING_WIDTH_DP.dp, MaintenanceTeal, CircleShape),
    ) {
        map(location, Modifier.size(VAN_MAP_DIAMETER_DP.dp), open)
    }
}

/** The blue heading arrow (or a dot when [bearingDeg] is null) drawn with Compose — stub + fallback. */
@Composable
internal fun VanMarkerGlyph(bearingDeg: Float?) {
    val size = STUB_ARROW_SIZE_DP.dp
    if (bearingDeg == null) {
        Canvas(Modifier.size(size)) {
            val r = this.size.minDimension * STUB_DOT_RADIUS_FRACTION
            drawCircle(Color.White, radius = r + STUB_STROKE_DP.dp.toPx())
            drawCircle(VanMarkerBlue, radius = r)
        }
    } else {
        Canvas(Modifier.size(size).rotate(bearingDeg)) {
            val w = this.size.width
            val h = this.size.height
            // Chevron arrow, nose up, with a notch at the tail.
            val path =
                Path().apply {
                    moveTo(w / 2, 0f)
                    lineTo(w, h)
                    lineTo(w / 2, h * ARROW_NOTCH)
                    lineTo(0f, h)
                    close()
                }
            drawPath(path, VanMarkerBlue)
            drawPath(path, Color.White, style = Stroke(STUB_STROKE_DP.dp.toPx()))
        }
    }
}

private const val ARROW_NOTCH = 0.72f

/** Dark circular stub: used by demo/screenshot tests and as the no-key / no-Play-Services fallback. */
@Composable
fun VanMapPlaceholder(
    location: VanLocation,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
) {
    val marker = mapMarker(location)
    Box(
        modifier =
            modifier.background(VanMapBackdrop).then(
                if (marker !=
                    null
                ) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        // Faint crosshair "streets" so the stub reads as a map, not an empty disc.
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2, size.height / 2)
            drawLine(GaugeTrackNeutral, Offset(0f, c.y), Offset(size.width, c.y), STUB_STROKE_DP.dp.toPx())
            drawLine(GaugeTrackNeutral, Offset(c.x, 0f), Offset(c.x, size.height), STUB_STROKE_DP.dp.toPx())
        }
        if (marker == null) {
            Text(text = "No GPS fix", style = MaterialTheme.typography.labelMedium, color = GaugeStaleDim)
        } else {
            VanMarkerGlyph(marker.bearingDeg)
        }
    }
}
