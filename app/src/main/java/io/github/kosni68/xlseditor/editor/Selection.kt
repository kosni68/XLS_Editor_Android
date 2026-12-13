package io.github.kosni68.xlseditor.editor

import androidx.compose.runtime.Immutable
import io.github.kosni68.xlseditor.core.CellPos
import io.github.kosni68.xlseditor.core.CellRange
import io.github.kosni68.xlseditor.core.SheetSnapshot

/**
 * Selected cells. [anchor] is where the selection started and [focus] where it ends;
 * [range] is the rectangle between them, grown to cover the merged cells it cuts.
 * [active] is the cell the formula bar edits.
 */
@Immutable
data class Selection(
    val mode: Mode,
    val anchor: CellPos,
    val focus: CellPos,
    val active: CellPos,
    val range: CellRange,
) {
    enum class Mode { CELLS, ROWS, COLUMNS, ALL }

    val rowCount: Int get() = range.rowCount
    val colCount: Int get() = range.colCount

    companion object {
        val INITIAL = Selection(Mode.CELLS, CellPos(0, 0), CellPos(0, 0), CellPos(0, 0), CellRange.cell(0, 0))

        fun cell(sheet: SheetSnapshot, row: Int, col: Int): Selection {
            val r = row.coerceIn(0, sheet.maxRows - 1)
            val c = col.coerceIn(0, sheet.maxColumns - 1)
            val range = sheet.mergedAt(r, c) ?: CellRange.cell(r, c)
            return Selection(Mode.CELLS, CellPos(r, c), CellPos(r, c), range.topLeft, range)
        }

        fun range(sheet: SheetSnapshot, range: CellRange): Selection {
            if (range.firstRow == 0 && range.lastRow >= sheet.maxRows - 1) {
                return if (range.firstCol == 0 && range.lastCol >= sheet.maxColumns - 1) all(sheet) else columns(sheet, range.firstCol, range.lastCol)
            }
            if (range.firstCol == 0 && range.lastCol >= sheet.maxColumns - 1) return rows(sheet, range.firstRow, range.lastRow)
            val start = CellPos(range.firstRow, range.firstCol)
            val end = CellPos(range.lastRow, range.lastCol)
            val grown = grow(sheet, range)
            return Selection(Mode.CELLS, start, end, sheet.mergedAt(start.row, start.col)?.topLeft ?: start, grown)
        }

        fun rows(sheet: SheetSnapshot, from: Int, to: Int): Selection {
            val a = from.coerceIn(0, sheet.maxRows - 1)
            val b = to.coerceIn(0, sheet.maxRows - 1)
            return Selection(
                Mode.ROWS,
                CellPos(a, 0),
                CellPos(b, sheet.maxColumns - 1),
                CellPos(minOf(a, b), 0),
                CellRange(minOf(a, b), 0, maxOf(a, b), sheet.maxColumns - 1),
            )
        }

        fun columns(sheet: SheetSnapshot, from: Int, to: Int): Selection {
            val a = from.coerceIn(0, sheet.maxColumns - 1)
            val b = to.coerceIn(0, sheet.maxColumns - 1)
            return Selection(
                Mode.COLUMNS,
                CellPos(0, a),
                CellPos(sheet.maxRows - 1, b),
                CellPos(0, minOf(a, b)),
                CellRange(0, minOf(a, b), sheet.maxRows - 1, maxOf(a, b)),
            )
        }

        fun all(sheet: SheetSnapshot): Selection = Selection(
            Mode.ALL,
            CellPos(0, 0),
            CellPos(sheet.maxRows - 1, sheet.maxColumns - 1),
            CellPos(0, 0),
            CellRange(0, 0, sheet.maxRows - 1, sheet.maxColumns - 1),
        )

        /** Moves the end of [selection] to [to], keeping its anchor and mode. */
        fun extend(sheet: SheetSnapshot, selection: Selection, to: CellPos): Selection = when (selection.mode) {
            Mode.CELLS -> {
                val row = to.row.coerceIn(0, sheet.maxRows - 1)
                val col = to.col.coerceIn(0, sheet.maxColumns - 1)
                val anchorRange = sheet.mergedAt(selection.anchor.row, selection.anchor.col)
                    ?: CellRange.cell(selection.anchor.row, selection.anchor.col)
                val raw = anchorRange.union(CellRange.cell(row, col))
                selection.copy(focus = CellPos(row, col), range = grow(sheet, raw))
            }
            Mode.ROWS -> rows(sheet, selection.anchor.row, to.row)
            Mode.COLUMNS -> columns(sheet, selection.anchor.col, to.col)
            Mode.ALL -> selection
        }

        /** Grows [range] until no merged region sticks out of it. */
        fun grow(sheet: SheetSnapshot, range: CellRange): CellRange {
            if (sheet.merged.isEmpty()) return range
            var current = range
            repeat(32) {
                var next = current
                for (region in sheet.merged) {
                    if (region.intersects(next)) next = next.union(region)
                }
                if (next == current) return current
                current = next
            }
            return current
        }
    }
}
