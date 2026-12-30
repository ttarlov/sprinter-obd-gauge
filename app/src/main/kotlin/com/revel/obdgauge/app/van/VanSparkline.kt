package com.revel.obdgauge.app.van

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
 * OBD-97: the 24 h SoC trace. A sibling of `gauge/ElevationSparkline` rather than a reuse: that one is
 * hard-wired to feet (`SPARKLINE_MIN_SPAN_FEET`) and an elevation-tile test tag, so its scaling would
 * be wrong for percent. Same look (teal line, soft fill, end dot), same no-axes discipline — the
 * number above carries the value, the line only the trend. [fractions] come from [socFractions];
 * fewer than two draws nothing (the caller reserves the height).
 */
@Composable
internal fun VanSparkline(
    fractions: List<Float>,
    height: Dp,
    strokeWidth: Dp,
    modifier: Modifier = Modifier,
    color: Color = GaugeSparkline,
) {
    Canvas(modifier = modifier.fillMaxWidth().height(height).testTag("van-sparkline")) {
        if (fractions.size < 2) return@Canvas
        val stroke = strokeWidth.toPx()
        val inset = stroke * 2f
        val plotHeight = size.height - inset * 2f
        val points =
            fractions.mapIndexed { index, fraction ->
                Offset(size.width * index / (fractions.size - 1), inset + plotHeight * (1f - fraction))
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
