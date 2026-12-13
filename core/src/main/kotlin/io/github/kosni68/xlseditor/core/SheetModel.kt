package io.github.kosni68.xlseditor.core

import java.util.Arrays

/** Horizontal alignment as drawn on screen. */
enum class HAlign { GENERAL, LEFT, CENTER, RIGHT }

/** Vertical alignment as drawn on screen. */
enum class VAlign { TOP, CENTER, BOTTOM }

/** One side of a cell border: weight 1 (thin) to 3 (thick), colour as ARGB. */
data class BorderLine(val weight: Int, val argb: Int)

/** What the grid needs to draw a cell style; colours are ARGB, null when automatic. */
data class CellStyleView(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strikeout: Boolean = false,
    val fontSizePt: Float = 11f,
    val fontColor: Int? = null,
    val fillColor: Int? = null,
    val hAlign: HAlign = HAlign.GENERAL,
    val vAlign: VAlign = VAlign.BOTTOM,
    val wrap: Boolean = false,
    val borderLeft: BorderLine? = null,
    val borderTop: BorderLine? = null,
    val borderRight: BorderLine? = null,
    val borderBottom: BorderLine? = null,
    val numberFormat: String = "General",
)

/** Kind of value shown in a cell; drives the default alignment. */
enum class CellKind { TEXT, NUMBER, BOOLEAN, ERROR, BLANK }

/** Display data of one cell. */
data class CellView(
    val text: String,
    val kind: CellKind,
    val styleIndex: Int,
    val isFormula: Boolean = false,
)

/**
 * Sizes along one axis (rows or columns) in sheet units (Excel pixels at 100 %):
 * a default size plus sparse overrides, so a million rows cost nothing.
 */
class AxisSizes(val count: Int, val defaultSize: Double, overrides: Map<Int, Double>) {
    private val indices: IntArray
    private val sizes: DoubleArray

    /** deltaBefore[k]: sum of (size - default) of the first k overrides. */
    private val deltaBefore: DoubleArray

    init {
        val sorted = overrides.filterKeys { it in 0 until count }.toSortedMap()
        indices = sorted.keys.toIntArray()
        sizes = sorted.values.map { it.coerceAtLeast(0.0) }.toDoubleArray()
        deltaBefore = DoubleArray(indices.size + 1)
        for (k in indices.indices) deltaBefore[k + 1] = deltaBefore[k] + (sizes[k] - defaultSize)
    }

    /** Total length of the axis. */
    val total: Double = start(count)

    fun size(index: Int): Double {
        val k = Arrays.binarySearch(indices, index)
        return if (k >= 0) sizes[k] else defaultSize
    }

    /** Offset where item [index] starts; [count] gives the total length. */
    fun start(index: Int): Double {
        val k = Arrays.binarySearch(indices, index)
        val before = if (k >= 0) k else -k - 1
        return index * defaultSize + deltaBefore[before]
    }

    fun end(index: Int): Double = start(index) + size(index)

    /** Item under offset [position], clamped to the axis. */
    fun indexAt(position: Double): Int {
        if (position <= 0.0) return 0
        if (position >= total) return count - 1
        var lo = 0
        var hi = count - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (start(mid) <= position) lo = mid else hi = mid - 1
        }
        return lo
    }

    /** Overridden indices, for tests and diagnostics. */
    fun overrides(): Map<Int, Double> = indices.indices.associate { indices[it] to sizes[it] }
}

/** Immutable picture of one sheet, ready to draw. */
class SheetSnapshot internal constructor(
    val sheetIndex: Int,
    val sheetName: String,
    val cells: Map<Long, CellView>,
    val styles: Map<Int, CellStyleView>,
    val defaultStyle: CellStyleView,
    val columns: AxisSizes,
    val rows: AxisSizes,
    val merged: List<CellRange>,
    /** Bounding box of the cells that hold a value, null for an empty sheet. */
    val usedRange: CellRange?,
    internal val formulaKeys: Set<Long>,
) {
    val maxRows: Int get() = rows.count
    val maxColumns: Int get() = columns.count

    fun cell(row: Int, col: Int): CellView? = cells[cellKey(row, col)]

    fun style(index: Int): CellStyleView = styles[index] ?: defaultStyle

    fun styleAt(row: Int, col: Int): CellStyleView = cell(row, col)?.let { style(it.styleIndex) } ?: defaultStyle

    /** Merged region holding the cell, if any. */
    fun mergedAt(row: Int, col: Int): CellRange? = merged.firstOrNull { it.contains(row, col) }

    /** Cells whose displayed text contains [query] (case ignored), in reading order. */
    fun find(query: String): List<CellPos> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        return cells.entries
            .filter { it.value.text.contains(needle, ignoreCase = true) }
            .map { CellPos(keyRow(it.key), keyCol(it.key)) }
            .sortedWith(compareBy({ it.row }, { it.col }))
    }
}
