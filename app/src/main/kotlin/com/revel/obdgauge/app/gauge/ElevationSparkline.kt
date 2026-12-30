package com.revel.obdgauge.app.gauge

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import com.revel.obdgauge.app.ui.theme.GaugeSparkline

/**
 * OBD-93: the elevation tile's thin day trace — plain `Canvas`/`drawPath`, no charting dependency
 * (nothing here is newer than API 23's Canvas, so it renders identically on the Garmin). A 2 dp-ish
 * line in [GaugeSparkline] teal, a soft fill fading to transparent underneath, and a dot on the
 * newest point; no axes, labels or grid — the number above carries the value, the line only
 * carries the trend. Draws NOTHING for fewer than two points (0 or 1 point has no line to draw);
 * the caller still reserves the height so the tile doesn't jump when the second point arrives.
 */
@Composable
internal fun ElevationSparkline(
    series: List<Float>,
    height: Dp,
    strokeWidth: Dp,
    modifier: Modifier = Modifier,
    color: Color = GaugeSparkline,
) {
    Canvas(modifier = modifier.fillMaxWidth().height(height).testTag("gauge-$ELEVATION_PID_ID-sparkline")) {
        if (series.size < 2) return@Canvas
        val stroke = strokeWidth.toPx()
        val inset = stroke * 2f
        val plotHeight = size.height - inset * 2f
        val points =
            sparklineFractions(series).mapIndexed { index, fraction ->
                Offset(size.width * index / (series.size - 1), inset + plotHeight * (1f - fraction))
            }
        val line =
            Path().apply {
                points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
            }
        val fill =
            Path().apply {
                addPath(line)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
        drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = FILL_TOP_ALPHA), Color.Transparent)))
        drawPath(line, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(color, radius = stroke * END_DOT_RADIUS_IN_STROKES, center = points.last())
    }
}

private const val FILL_TOP_ALPHA = 0.28f
private const val END_DOT_RADIUS_IN_STROKES = 1.6f

/** The smallest vertical span the trace is stretched to, so a flat drive's GPS jitter isn't blown up to full height. */
internal const val SPARKLINE_MIN_SPAN_FEET = 60f

/**
 * Maps [series] (feet) to `0..1` plot heights (1 = top). Auto-scaled to the series' own min/max,
 * but never to less than [SPARKLINE_MIN_SPAN_FEET]: a narrower range is centred in that span, so a
 * flat stretch reads as a calm mid-height line rather than amplified noise.
 */
internal fun sparklineFractions(series: List<Float>): List<Float> {
    if (series.isEmpty()) return emptyList()
    val low = series.min()
    val high = series.max()
    val span = maxOf(high - low, SPARKLINE_MIN_SPAN_FEET)
    val floor = (low + high) / 2f - span / 2f
    return series.map { ((it - floor) / span).coerceIn(0f, 1f) }
}
