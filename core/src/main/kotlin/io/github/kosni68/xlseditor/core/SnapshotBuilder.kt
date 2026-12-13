package io.github.kosni68.xlseditor.core

import org.apache.poi.ss.usermodel.Cell
import org.apache.poi.ss.usermodel.CellType
import org.apache.poi.ss.usermodel.FormulaEvaluator
import org.apache.poi.ss.usermodel.Sheet
import org.apache.poi.ss.usermodel.Workbook
import kotlin.math.abs

/** Builds [SheetSnapshot]s from the workbook, fully or for a few changed cells. */
internal class SnapshotBuilder(
    private val workbook: Workbook,
    private val format: SpreadsheetFormat,
    private val formatter: CellFormatter,
    private val styles: StyleReader,
    private val defaultStyleIndex: Int,
) {
    fun build(sheetIndex: Int, evaluator: FormulaEvaluator, evaluateAll: Boolean): SheetSnapshot {
        val sheet = workbook.getSheetAt(sheetIndex)
        val cells = HashMap<Long, CellView>()
        val formulaKeys = HashSet<Long>()
        for (row in sheet) {
            for (cell in row) {
                val view = view(cell, evaluator, evaluateAll) ?: continue
                val key = cellKey(cell.rowIndex, cell.columnIndex)
                cells[key] = view
                if (view.isFormula) formulaKeys += key
            }
        }
        return assemble(sheetIndex, sheet, cells, formulaKeys, columnSizes(sheet, cells), rowSizes(sheet))
    }

    /** Recomputes the [changed] cells and every formula of the sheet (their results may move). */
    fun refresh(
        old: SheetSnapshot,
        changed: Collection<CellPos>,
        evaluator: FormulaEvaluator,
        evaluateAll: Boolean,
    ): SheetSnapshot {
        val sheet = workbook.getSheetAt(old.sheetIndex)
        val cells = HashMap(old.cells)
        val formulaKeys = HashSet(old.formulaKeys)
        val keys = LinkedHashSet<Long>()
        changed.mapTo(keys) { cellKey(it.row, it.col) }
        keys += old.formulaKeys
        for (key in keys) {
            val cell = sheet.getRow(keyRow(key))?.getCell(keyCol(key))
            val view = cell?.let { view(it, evaluator, evaluateAll) }
            if (view == null) {
                cells.remove(key)
                formulaKeys.remove(key)
            } else {
                cells[key] = view
                if (view.isFormula) formulaKeys += key else formulaKeys -= key
            }
        }
        return assemble(old.sheetIndex, sheet, cells, formulaKeys, old.columns, old.rows)
    }

    private fun view(cell: Cell, evaluator: FormulaEvaluator, evaluateAll: Boolean): CellView? {
        val styleIndex = cell.cellStyle.index.toInt() and 0xFFFF
        val (text, kind) = formatter.display(cell, evaluator, evaluateAll)
        if (text.isEmpty() && kind == CellKind.BLANK && styleIndex == defaultStyleIndex) return null
        return CellView(text, kind, styleIndex, cell.cellType == CellType.FORMULA)
    }

    private fun assemble(
        sheetIndex: Int,
        sheet: Sheet,
        cells: Map<Long, CellView>,
        formulaKeys: Set<Long>,
        columns: AxisSizes,
        rows: AxisSizes,
    ): SheetSnapshot {
        val styleViews = HashMap<Int, CellStyleView>()
        var used: CellRange? = null
        for ((key, view) in cells) {
            if (view.styleIndex !in styleViews) styleViews[view.styleIndex] = styles.view(view.styleIndex)
            if (view.text.isEmpty()) continue
            val here = CellRange.cell(keyRow(key), keyCol(key))
            used = used?.union(here) ?: here
        }
        val merged = sheet.mergedRegions.mapNotNull {
            runCatching { CellRange(it.firstRow, it.firstColumn, it.lastRow, it.lastColumn) }.getOrNull()
        }
        return SheetSnapshot(
            sheetIndex = sheetIndex,
            sheetName = workbook.getSheetName(sheetIndex),
            cells = cells,
            styles = styleViews,
            defaultStyle = styles.view(defaultStyleIndex),
            columns = columns,
            rows = rows,
            merged = merged,
            usedRange = used,
            formulaKeys = formulaKeys,
        )
    }

    private fun columnSizes(sheet: Sheet, cells: Map<Long, CellView>): AxisSizes {
        val maxColumns = format.maxColumns
        val lastUsed = cells.keys.maxOfOrNull { keyCol(it) } ?: 0
        val scanLimit = minOf(maxColumns, maxOf(lastUsed + 64, 256))
        val default = widthPx(sheet, maxColumns - 1)
        val overrides = HashMap<Int, Double>()
        for (col in 0 until scanLimit) {
            val width = if (sheet.isColumnHidden(col)) 0.0 else widthPx(sheet, col)
            if (abs(width - default) > 0.01) overrides[col] = width
        }
        return AxisSizes(maxColumns, default, overrides)
    }

    private fun widthPx(sheet: Sheet, col: Int): Double =
        runCatching { sheet.getColumnWidthInPixels(col).toDouble() }.getOrDefault(DEFAULT_COLUMN_PX)
            .takeIf { it.isFinite() && it >= 0 } ?: DEFAULT_COLUMN_PX

    private fun rowSizes(sheet: Sheet): AxisSizes {
        val default = (sheet.defaultRowHeightInPoints * POINTS_TO_PX).takeIf { it > 0 } ?: DEFAULT_ROW_PX
        val overrides = HashMap<Int, Double>()
        for (row in sheet) {
            val height = if (row.zeroHeight) 0.0 else row.heightInPoints * POINTS_TO_PX
            if (abs(height - default) > 0.01) overrides[row.rowNum] = height
        }
        return AxisSizes(format.maxRows, default, overrides)
    }

    private companion object {
        const val POINTS_TO_PX = 96.0 / 72.0
        const val DEFAULT_COLUMN_PX = 64.0
        const val DEFAULT_ROW_PX = 20.0
    }
}
