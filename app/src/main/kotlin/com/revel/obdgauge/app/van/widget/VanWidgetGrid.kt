package com.revel.obdgauge.app.van.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceModifier
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import com.revel.obdgauge.app.van.VanStatus

// OBD-101: the 4x2 widget's grid of chosen readouts, split out of VanWidgetContent.

private const val CELL_ROW_DP = 32
private const val CELL_GAP_DP = 4

/** Padding + header + slack above the grid: rows fit in (height - this) / CELL_ROW_DP. 110dp -> 1 row. */
private const val ROWS_RESERVED_DP = 70

@Composable
internal fun FieldGrid(
    rows: List<GridRow>,
    view: ReadoutView,
    modifier: GlanceModifier,
) {
    Column(modifier = modifier) {
        rows.forEach { row ->
            when (row) {
                is GridRow.Cells ->
                    Row(modifier = GlanceModifier.fillMaxWidth().padding(bottom = CELL_GAP_DP.dp)) {
                        row.cells.forEach {
                            Readout(it.label, it.value, view.cellColor(it), GlanceModifier.defaultWeight())
                        }
                    }
                is GridRow.Line ->
                    Readout(row.cell.label, row.cell.value, view.cellColor(row.cell), GlanceModifier.fillMaxWidth())
            }
        }
    }
}

internal sealed interface GridRow {
    data class Cells(
        val cells: List<VanFieldCell>,
    ) : GridRow

    /** Forecast is a sentence, so it takes a full-width line rather than a grid cell. */
    data class Line(
        val cell: VanFieldCell,
    ) : GridRow
}

/**
 * The chosen readouts as rows, capped to what [heightDp] fits (at least one row). The forecast line, when
 * chosen, goes right after the first row of cells so it survives a short widget.
 */
internal fun gridRows(
    status: VanStatus,
    fields: Set<VanWidgetField>,
    perRow: Int,
    heightDp: Int,
): List<GridRow> {
    val cells =
        VanWidgetField.entries
            .filter { it in fields && it != VanWidgetField.FORECAST }
            .mapNotNull { fieldCell(it, status) }
    val forecast = if (VanWidgetField.FORECAST in fields) fieldCell(VanWidgetField.FORECAST, status) else null
    val rows = cells.chunked(perRow).map<List<VanFieldCell>, GridRow> { GridRow.Cells(it) }.toMutableList()
    if (forecast != null) rows.add(minOf(1, rows.size), GridRow.Line(forecast))
    val capacity = maxOf(1, (heightDp - ROWS_RESERVED_DP) / CELL_ROW_DP)
    return rows.take(capacity)
}
