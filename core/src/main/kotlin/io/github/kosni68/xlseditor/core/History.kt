package io.github.kosni68.xlseditor.core

import org.apache.poi.ss.usermodel.Cell
import org.apache.poi.ss.usermodel.CellType
import org.apache.poi.ss.usermodel.RichTextString

/** Content and style of one cell, to undo a change or paste a copy. */
internal data class CellState(
    val row: Int,
    val col: Int,
    val exists: Boolean,
    val type: CellType = CellType.BLANK,
    val number: Double = 0.0,
    val text: String? = null,
    val bool: Boolean = false,
    val formula: String? = null,
    val error: Byte = 0,
    val style: Int = 0,
) {
    /** Formatted text runs, restored as is; not part of equality. */
    var rich: RichTextString? = null

    companion object {
        fun of(cell: Cell?, row: Int, col: Int): CellState {
            if (cell == null) return CellState(row, col, exists = false)
            val style = cell.cellStyle.index.toInt() and 0xFFFF
            return when (cell.cellType) {
                CellType.NUMERIC -> CellState(row, col, true, CellType.NUMERIC, number = cell.numericCellValue, style = style)
                CellType.STRING -> {
                    val rich = cell.richStringCellValue
                    CellState(row, col, true, CellType.STRING, text = rich.string, style = style).also { it.rich = rich }
                }
                CellType.BOOLEAN -> CellState(row, col, true, CellType.BOOLEAN, bool = cell.booleanCellValue, style = style)
                CellType.ERROR -> CellState(row, col, true, CellType.ERROR, error = cell.errorCellValue, style = style)
                CellType.FORMULA -> CellState(row, col, true, CellType.FORMULA, formula = cell.cellFormula, style = style)
                else -> CellState(row, col, true, CellType.BLANK, style = style)
            }
        }
    }
}

/** One undoable edit: the cells of a sheet before and after it. */
internal class Change(val sheet: Int, val before: List<CellState>, val after: List<CellState>) {
    val range: CellRange?
        get() = before.fold(null as CellRange?) { acc, s ->
            val here = CellRange.cell(s.row, s.col)
            acc?.union(here) ?: here
        }
}

/** Undo and redo stacks of cell edits. Structural edits (rows, columns, sheets) clear them. */
internal class History(private val limit: Int = 200) {
    private val undo = ArrayDeque<Change>()
    private val redo = ArrayDeque<Change>()

    val canUndo: Boolean get() = undo.isNotEmpty()
    val canRedo: Boolean get() = redo.isNotEmpty()

    fun push(change: Change) {
        undo.addLast(change)
        if (undo.size > limit) undo.removeFirst()
        redo.clear()
    }

    fun popUndo(): Change? = undo.removeLastOrNull()?.also { redo.addLast(it) }

    fun popRedo(): Change? = redo.removeLastOrNull()?.also { undo.addLast(it) }

    fun clear() {
        undo.clear()
        redo.clear()
    }
}

/** Cells copied from a document: pasted with their formulas and styles in the same document, as text elsewhere. */
class Clip internal constructor(
    internal val documentId: Long,
    val range: CellRange,
    internal val states: List<CellState>,
    /** Tab-separated text, as Excel puts on the clipboard. */
    val text: String,
)

/** Tab-separated values as Excel exchanges them through the clipboard. */
object Tsv {
    fun quote(value: String): String =
        if (value.any { it == '\t' || it == '\n' || it == '\r' || it == '"' }) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else {
            value
        }

    fun parse(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var fieldStart = true
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (quoted) {
                if (c == '"') {
                    if (text.getOrNull(i + 1) == '"') {
                        field.append('"')
                        i++
                    } else {
                        quoted = false
                    }
                } else {
                    field.append(c)
                }
            } else {
                when (c) {
                    '"' -> if (fieldStart) quoted = true else field.append(c)
                    '\t' -> {
                        row += field.toString()
                        field.setLength(0)
                        fieldStart = true
                        i++
                        continue
                    }
                    '\r' -> Unit
                    '\n' -> {
                        row += field.toString()
                        field.setLength(0)
                        rows += row
                        row = mutableListOf()
                        fieldStart = true
                        i++
                        continue
                    }
                    else -> field.append(c)
                }
            }
            fieldStart = false
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            row += field.toString()
            rows += row
        }
        return rows
    }
}
