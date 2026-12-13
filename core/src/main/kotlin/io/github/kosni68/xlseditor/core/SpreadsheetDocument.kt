package io.github.kosni68.xlseditor.core

import org.apache.poi.hssf.record.crypto.Biff8EncryptionKey
import org.apache.poi.hssf.usermodel.HSSFEvaluationWorkbook
import org.apache.poi.hssf.usermodel.HSSFWorkbook
import org.apache.poi.poifs.crypt.EncryptionInfo
import org.apache.poi.poifs.crypt.EncryptionMode
import org.apache.poi.poifs.filesystem.POIFSFileSystem
import org.apache.poi.ss.formula.FormulaParseException
import org.apache.poi.ss.formula.FormulaParser
import org.apache.poi.ss.formula.FormulaParsingWorkbook
import org.apache.poi.ss.formula.FormulaRenderer
import org.apache.poi.ss.formula.FormulaRenderingWorkbook
import org.apache.poi.ss.formula.FormulaType
import org.apache.poi.ss.formula.ptg.AreaErrPtg
import org.apache.poi.ss.formula.ptg.AreaPtgBase
import org.apache.poi.ss.formula.ptg.RefErrorPtg
import org.apache.poi.ss.formula.ptg.RefPtgBase
import org.apache.poi.ss.usermodel.Cell
import org.apache.poi.ss.usermodel.CellType
import org.apache.poi.ss.usermodel.DateUtil
import org.apache.poi.ss.usermodel.FormulaEvaluator
import org.apache.poi.ss.usermodel.Sheet
import org.apache.poi.ss.usermodel.Workbook
import org.apache.poi.ss.util.WorkbookUtil
import org.apache.poi.xssf.usermodel.XSSFEvaluationWorkbook
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import java.io.InputStream
import java.io.OutputStream
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/** An edit the document refused, with the reason to show the user. */
class EditException(val reason: Reason, detail: String? = null, cause: Throwable? = null) :
    Exception(detail ?: reason.name, cause) {
    enum class Reason {
        INVALID_FORMULA, TEXT_TOO_LONG, ARRAY_FORMULA, TOO_MANY_STYLES, OUT_OF_GRID,
        INVALID_SHEET_NAME, DUPLICATE_SHEET_NAME, LAST_SHEET, NOTHING_TO_PASTE, TOO_LARGE, FAILED,
    }
}

/**
 * An open .xls or .xlsx workbook and the edits the app makes to it.
 *
 * Not thread-safe: callers use it from one thread at a time (POI objects are not
 * thread-safe either). Snapshots it returns are immutable and can go anywhere.
 */
class SpreadsheetDocument private constructor(
    val workbook: Workbook,
    val format: SpreadsheetFormat,
    private val password: String?,
    val locale: Locale,
    newDocument: Boolean,
) {
    private val id = NEXT_ID.incrementAndGet()
    val formatter = CellFormatter(locale)
    private val parser = CellInputParser(locale)
    private val defaultStyleIndex = if (workbook is HSSFWorkbook && workbook.numCellStyles > 15) 15 else 0
    private val styleReader = StyleReader(workbook)
    private val styleEditor = StyleEditor(workbook, styleReader)
    private val builder = SnapshotBuilder(workbook, format, formatter, styleReader, defaultStyleIndex)
    private val history = History()
    private var evaluator: FormulaEvaluator = newEvaluator()

    /**
     * Formulas show the results stored in the file until the first edit; from then on
     * POI recomputes them (and falls back to the stored result when it cannot).
     */
    private var evaluate = newDocument
    private var cache: SheetSnapshot? = null

    var isModified: Boolean = false
        private set

    /** The file was encrypted; saving encrypts it again with the same password. */
    val isPasswordProtected: Boolean get() = password != null

    val sheetCount: Int get() = workbook.numberOfSheets
    val sheetNames: List<String> get() = List(sheetCount) { workbook.getSheetName(it) }

    var activeSheet: Int = workbook.activeSheetIndex.coerceIn(0, maxOf(0, workbook.numberOfSheets - 1))
        private set

    val canUndo: Boolean get() = history.canUndo
    val canRedo: Boolean get() = history.canRedo

    fun selectSheet(index: Int) {
        require(index in 0 until sheetCount) { "no sheet $index" }
        activeSheet = index
    }

    /** Snapshot of the active sheet, rebuilt only when needed. */
    fun snapshot(): SheetSnapshot =
        cache?.takeIf { it.sheetIndex == activeSheet }
            ?: builder.build(activeSheet, evaluator, evaluate).also { cache = it }

    /** Text to edit the cell in the formula bar ("=SUM(A1:A3)", "12,5"...). */
    fun editText(row: Int, col: Int): String =
        sheet().getRow(row)?.getCell(col)?.let(formatter::editText).orEmpty()

    // ---- Cell edits (undoable) --------------------------------------------------------

    /** Writes typed text in a cell, interpreted as Excel would. */
    fun setCell(row: Int, col: Int, raw: String) {
        checkInGrid(row, col)
        val sheet = sheet()
        val forceText = sheet.getRow(row)?.getCell(col)?.cellStyle?.dataFormatString == NumberFormats.TEXT
        val input = parser.parse(raw, forceText)
        if (input is CellInput.Formula) {
            validateFormula(input.formula, row)?.let { throw EditException(EditException.Reason.INVALID_FORMULA, it) }
        }
        record(listOf(CellPos(row, col))) { writeInput(sheet, row, col, input) }
    }

    /** Empties the cells of [range], keeping their formatting. */
    fun clearContents(range: CellRange) {
        val sheet = sheet()
        val targets = existingCells(sheet, range)
        if (targets.isEmpty()) return
        record(targets) {
            for (pos in targets) {
                val cell = sheet.getRow(pos.row)?.getCell(pos.col) ?: continue
                if (cell.cellType != CellType.BLANK) {
                    cell.setBlank()
                    evaluator.notifyUpdateCell(cell)
                }
            }
        }
    }

    /** Applies a formatting change to [range]. */
    fun applyStyle(range: CellRange, patch: StylePatch) {
        val sheet = sheet()
        val targets = if (range.cellCount <= MAX_STYLED_CELLS) allCells(range) else existingCells(sheet, range)
        record(targets) {
            for (pos in targets) {
                val existing = sheet.getRow(pos.row)?.getCell(pos.col)
                val base = existing?.let(::styleIndexOf) ?: defaultStyleIndex
                val target = if (patch == StylePatch.Clear) defaultStyleIndex else styleEditor.derive(base, patch)
                if (target == base) continue
                val cell = existing ?: (sheet.getRow(pos.row) ?: sheet.createRow(pos.row)).createCell(pos.col)
                cell.cellStyle = workbook.getCellStyleAt(target)
            }
        }
    }

    /** Copies [range] (limited to the filled area when it is very large). */
    fun copy(range: CellRange): Clip {
        val snapshot = snapshot()
        val effective = if (range.cellCount <= MAX_PLAIN_COPY) {
            range
        } else {
            val used = snapshot.usedRange ?: throw EditException(EditException.Reason.NOTHING_TO_PASTE)
            range.intersect(CellRange(0, 0, used.lastRow, used.lastCol))
                ?: throw EditException(EditException.Reason.NOTHING_TO_PASTE)
        }
        if (effective.cellCount > MAX_CLIP_CELLS) throw EditException(EditException.Reason.TOO_LARGE)
        val sheet = sheet()
        val states = ArrayList<CellState>(effective.cellCount.toInt())
        val text = StringBuilder()
        for (r in effective.firstRow..effective.lastRow) {
            val row = sheet.getRow(r)
            for (c in effective.firstCol..effective.lastCol) {
                states += CellState.of(row?.getCell(c), r, c)
                if (c > effective.firstCol) text.append('\t')
                text.append(Tsv.quote(snapshot.cell(r, c)?.text.orEmpty()))
            }
            if (r < effective.lastRow) text.append('\n')
        }
        return Clip(id, effective, states, text.toString())
    }

    /**
     * Pastes [clip] with its top-left corner at ([row], [col]): formulas follow
     * (relative references move), styles too. Returns the pasted range.
     */
    fun paste(clip: Clip, row: Int, col: Int): CellRange {
        if (clip.documentId != id) return pasteText(clip.text, row, col)
        checkInGrid(row, col)
        val dr = row - clip.range.firstRow
        val dc = col - clip.range.firstCol
        val sheet = sheet()
        val inGrid = clip.states.filter { it.row + dr < format.maxRows && it.col + dc < format.maxColumns }
        record(inGrid.map { CellPos(it.row + dr, it.col + dc) }) {
            for (state in inGrid) {
                val formula = state.formula?.let { shiftFormula(it, dr, dc) }
                restoreCell(sheet, state, state.row + dr, state.col + dc, formula)
            }
        }
        return CellRange(
            row,
            col,
            minOf(row + clip.range.rowCount - 1, format.maxRows - 1),
            minOf(col + clip.range.colCount - 1, format.maxColumns - 1),
        )
    }

    /** Pastes tab-separated text (from another app), each value typed as by the user. */
    fun pasteText(text: String, row: Int, col: Int): CellRange {
        checkInGrid(row, col)
        val values = Tsv.parse(text)
        if (values.isEmpty() || values.all { it.isEmpty() }) throw EditException(EditException.Reason.NOTHING_TO_PASTE)
        val cells = values.sumOf { it.size }.toLong()
        if (cells > MAX_CLIP_CELLS) throw EditException(EditException.Reason.TOO_LARGE)
        val sheet = sheet()
        val positions = ArrayList<Pair<CellPos, String>>()
        values.forEachIndexed { dr, line ->
            line.forEachIndexed { dc, value ->
                val pos = CellPos(row + dr, col + dc)
                if (pos.row < format.maxRows && pos.col < format.maxColumns) positions += pos to value
            }
        }
        record(positions.map { it.first }) {
            for ((pos, value) in positions) {
                val input = parser.parse(value)
                try {
                    writeInput(sheet, pos.row, pos.col, input)
                } catch (_: FormulaParseException) {
                    writeInput(sheet, pos.row, pos.col, CellInput.Text(value))
                }
            }
        }
        val width = values.maxOf { it.size }.coerceAtLeast(1)
        return CellRange(
            row,
            col,
            minOf(row + values.size - 1, format.maxRows - 1),
            minOf(col + width - 1, format.maxColumns - 1),
        )
    }

    fun undo(): CellRange? = history.popUndo()?.let { replay(it, it.before) }

    fun redo(): CellRange? = history.popRedo()?.let { replay(it, it.after) }

    // ---- Structural edits (not undoable) ------------------------------------------------

    fun insertRows(at: Int, count: Int) {
        require(count > 0)
        val sheet = sheet()
        val last = sheet.lastRowNum
        if (last >= at && last + count >= format.maxRows) throw EditException(EditException.Reason.OUT_OF_GRID)
        guard { if (at <= last) sheet.shiftRows(at, last, count, true, false) }
        structureChanged()
    }

    fun deleteRows(from: Int, count: Int) {
        require(count > 0)
        val sheet = sheet()
        val end = from + count - 1
        guard {
            removeMergedRegions(sheet) { it.firstRow <= end && it.lastRow >= from }
            for (r in from..minOf(end, sheet.lastRowNum)) sheet.getRow(r)?.let(sheet::removeRow)
            val last = sheet.lastRowNum
            if (end < last) sheet.shiftRows(end + 1, last, -count, true, false)
        }
        structureChanged()
    }

    fun insertColumns(at: Int, count: Int) {
        require(count > 0)
        val sheet = sheet()
        val last = lastColumn(sheet)
        if (last >= at && last + count >= format.maxColumns) throw EditException(EditException.Reason.OUT_OF_GRID)
        guard {
            if (at <= last) sheet.shiftColumns(at, last, count)
            shiftColumnWidths(sheet, at, count)
        }
        structureChanged()
    }

    fun deleteColumns(from: Int, count: Int) {
        require(count > 0)
        val sheet = sheet()
        val end = from + count - 1
        guard {
            removeMergedRegions(sheet) { it.firstCol <= end && it.lastCol >= from }
            for (row in sheet) {
                for (c in from..end) row.getCell(c)?.let(row::removeCell)
            }
            val last = lastColumn(sheet)
            if (end < last) sheet.shiftColumns(end + 1, last, -count)
            shiftColumnWidths(sheet, from, -count)
        }
        structureChanged()
    }

    fun addSheet(): Int {
        val base = if (locale.language == "fr") "Feuil" else "Sheet"
        var n = sheetCount + 1
        while (workbook.getSheetIndex("$base$n") >= 0) n++
        workbook.createSheet("$base$n")
        sheetsChanged()
        activeSheet = sheetCount - 1
        return activeSheet
    }

    fun renameSheet(index: Int, name: String) {
        val clean = name.trim()
        try {
            WorkbookUtil.validateSheetName(clean)
        } catch (e: IllegalArgumentException) {
            throw EditException(EditException.Reason.INVALID_SHEET_NAME, e.message, e)
        }
        val existing = workbook.getSheetIndex(clean)
        if (existing >= 0 && existing != index) throw EditException(EditException.Reason.DUPLICATE_SHEET_NAME)
        if (workbook.getSheetName(index) == clean) return
        workbook.setSheetName(index, clean)
        sheetsChanged()
    }

    fun deleteSheet(index: Int) {
        if (sheetCount <= 1) throw EditException(EditException.Reason.LAST_SHEET)
        val activeName = workbook.getSheetName(activeSheet)
        workbook.removeSheetAt(index)
        sheetsChanged()
        activeSheet = workbook.getSheetIndex(activeName).takeIf { it >= 0 } ?: minOf(index, sheetCount - 1)
    }

    fun moveSheet(from: Int, to: Int) {
        if (from == to || to !in 0 until sheetCount) return
        val activeName = workbook.getSheetName(activeSheet)
        workbook.setSheetOrder(workbook.getSheetName(from), to)
        sheetsChanged()
        activeSheet = workbook.getSheetIndex(activeName)
    }

    // ---- Files --------------------------------------------------------------------------

    /** Writes the workbook in its format (encrypted again when it was). */
    fun write(out: OutputStream) {
        prepareForSave()
        val secret = password
        when {
            secret == null -> workbook.write(out)
            workbook is HSSFWorkbook -> {
                Biff8EncryptionKey.setCurrentUserPassword(secret)
                try {
                    workbook.write(out)
                } finally {
                    Biff8EncryptionKey.setCurrentUserPassword(null)
                }
            }
            else -> POIFSFileSystem().use { fs ->
                val encryptor = EncryptionInfo(EncryptionMode.agile).encryptor
                encryptor.confirmPassword(secret)
                encryptor.getDataStream(fs).use { workbook.write(it) }
                fs.writeFilesystem(out)
            }
        }
    }

    /** To call once what [write] produced is safely stored. */
    fun markSaved() {
        isModified = false
    }

    /** The active sheet as CSV (displayed values, ";" where "," is the decimal separator). */
    fun exportCsv(out: OutputStream) {
        val snapshot = snapshot()
        val separator = if (DecimalFormatSymbols.getInstance(locale).decimalSeparator == ',') ';' else ','
        val writer = out.bufferedWriter(Charsets.UTF_8)
        writer.write(BYTE_ORDER_MARK.toString()) // lets Excel detect UTF-8
        val used = snapshot.usedRange
        if (used != null) {
            for (r in 0..used.lastRow) {
                val line = (0..used.lastCol).joinToString(separator.toString()) { c ->
                    csvQuote(snapshot.cell(r, c)?.text.orEmpty(), separator)
                }
                writer.write(line)
                writer.write("\r\n")
            }
        }
        writer.flush()
    }

    // ---- Internals ----------------------------------------------------------------------

    private fun sheet(): Sheet = workbook.getSheetAt(activeSheet)

    private fun newEvaluator(): FormulaEvaluator =
        workbook.creationHelper.createFormulaEvaluator().also { runCatching { it.setIgnoreMissingWorkbooks(true) } }

    private fun styleIndexOf(cell: Cell): Int = cell.cellStyle.index.toInt() and 0xFFFF

    private fun checkInGrid(row: Int, col: Int) {
        if (row !in 0 until format.maxRows || col !in 0 until format.maxColumns) {
            throw EditException(EditException.Reason.OUT_OF_GRID)
        }
    }

    /** Runs a cell edit, records it for undo and refreshes the snapshot; rolls back on failure. */
    private fun record(cells: List<CellPos>, action: () -> Unit) {
        if (cells.isEmpty()) return
        val sheet = sheet()
        val before = cells.map { CellState.of(sheet.getRow(it.row)?.getCell(it.col), it.row, it.col) }
        try {
            action()
        } catch (e: Exception) {
            runCatching { before.forEach { restoreCell(sheet, it, it.row, it.col, null) } }
            throw translate(e)
        }
        val after = cells.map { CellState.of(sheet.getRow(it.row)?.getCell(it.col), it.row, it.col) }
        if (before == after) return
        history.push(Change(activeSheet, before, after))
        cellsChanged(cells)
    }

    private fun cellsChanged(cells: Collection<CellPos>) {
        isModified = true
        evaluate = true
        cache = cache?.takeIf { it.sheetIndex == activeSheet }?.let { builder.refresh(it, cells, evaluator, evaluateAll = true) }
    }

    private fun replay(change: Change, states: List<CellState>): CellRange? {
        if (change.sheet !in 0 until sheetCount) return null
        activeSheet = change.sheet
        val sheet = sheet()
        states.forEach { restoreCell(sheet, it, it.row, it.col, null) }
        cellsChanged(states.map { CellPos(it.row, it.col) })
        return change.range
    }

    private fun writeInput(sheet: Sheet, row: Int, col: Int, input: CellInput) {
        val r = sheet.getRow(row) ?: sheet.createRow(row)
        val cell = r.getCell(col) ?: r.createCell(col)
        if (cell.cellType == CellType.FORMULA && input !is CellInput.Formula) cell.setBlank()
        when (input) {
            CellInput.Blank -> cell.setBlank()
            is CellInput.Text -> cell.setCellValue(input.value)
            is CellInput.Bool -> cell.setCellValue(input.value)
            is CellInput.Formula -> cell.cellFormula = input.formula
            is CellInput.Number -> {
                cell.setCellValue(input.value)
                input.format?.let { suggestFormat(cell, it) }
            }
            is CellInput.Date -> {
                val value = if (input.value.toLocalDate() == TIME_ONLY_DAY) {
                    input.value.toLocalTime().toSecondOfDay() / 86_400.0
                } else {
                    DateUtil.getExcelDate(input.value, isDate1904())
                }
                cell.setCellValue(value)
                suggestFormat(cell, input.format)
            }
        }
        evaluator.notifyUpdateCell(cell)
    }

    /** Gives a number format to a cell still in "General" (typing "12 %" makes a percentage). */
    private fun suggestFormat(cell: Cell, format: String) {
        if (cell.cellStyle.dataFormat.toInt() != 0) return
        cell.cellStyle = workbook.getCellStyleAt(styleEditor.derive(styleIndexOf(cell), StylePatch.NumberFormat(format)))
    }

    private fun restoreCell(sheet: Sheet, state: CellState, row: Int, col: Int, formula: String?) {
        val r = sheet.getRow(row)
        if (!state.exists) {
            val cell = r?.getCell(col) ?: return
            evaluator.notifyDeleteCell(cell)
            r.removeCell(cell)
            return
        }
        val cell = (r ?: sheet.createRow(row)).let { it.getCell(col) ?: it.createCell(col) }
        if (cell.cellType == CellType.FORMULA && state.type != CellType.FORMULA) cell.setBlank()
        when (state.type) {
            CellType.NUMERIC -> cell.setCellValue(state.number)
            CellType.STRING -> {
                val rich = state.rich
                if (rich != null) cell.setCellValue(rich) else cell.setCellValue(state.text.orEmpty())
            }
            CellType.BOOLEAN -> cell.setCellValue(state.bool)
            CellType.ERROR -> cell.setCellErrorValue(state.error)
            CellType.FORMULA -> cell.cellFormula = formula ?: state.formula
            else -> cell.setBlank()
        }
        if (state.style < workbook.numCellStyles) cell.cellStyle = workbook.getCellStyleAt(state.style)
        evaluator.notifyUpdateCell(cell)
    }

    private fun parsingWorkbook(): Any = when (val wb = workbook) {
        is XSSFWorkbook -> XSSFEvaluationWorkbook.create(wb)
        is HSSFWorkbook -> HSSFEvaluationWorkbook.create(wb)
        else -> error("unsupported workbook ${wb.javaClass}")
    }

    /** Null when [formula] is valid, else the parser's message. */
    private fun validateFormula(formula: String, row: Int): String? = try {
        FormulaParser.parse(formula, parsingWorkbook() as FormulaParsingWorkbook, FormulaType.CELL, activeSheet, row)
        null
    } catch (e: RuntimeException) {
        e.message.orEmpty()
    }

    /** Moves the relative references of [formula] by ([dr], [dc]), as Excel does on paste. */
    internal fun shiftFormula(formula: String, dr: Int, dc: Int): String {
        if (dr == 0 && dc == 0) return formula
        return try {
            val book = parsingWorkbook()
            val ptgs = FormulaParser.parse(formula, book as FormulaParsingWorkbook, FormulaType.CELL, activeSheet, -1)
            for (i in ptgs.indices) {
                when (val ptg = ptgs[i]) {
                    is RefPtgBase -> {
                        val row = if (ptg.isRowRelative) ptg.row + dr else ptg.row
                        val col = if (ptg.isColRelative) ptg.column + dc else ptg.column
                        if (row in 0 until format.maxRows && col in 0 until format.maxColumns) {
                            ptg.row = row
                            ptg.column = col
                        } else {
                            ptgs[i] = RefErrorPtg()
                        }
                    }
                    is AreaPtgBase -> {
                        val firstRow = if (ptg.isFirstRowRelative) ptg.firstRow + dr else ptg.firstRow
                        val lastRow = if (ptg.isLastRowRelative) ptg.lastRow + dr else ptg.lastRow
                        val firstCol = if (ptg.isFirstColRelative) ptg.firstColumn + dc else ptg.firstColumn
                        val lastCol = if (ptg.isLastColRelative) ptg.lastColumn + dc else ptg.lastColumn
                        val rowsOk = firstRow in 0 until format.maxRows && lastRow in 0 until format.maxRows
                        val colsOk = firstCol in 0 until format.maxColumns && lastCol in 0 until format.maxColumns
                        if (rowsOk && colsOk) {
                            ptg.firstRow = firstRow
                            ptg.lastRow = lastRow
                            ptg.firstColumn = firstCol
                            ptg.lastColumn = lastCol
                        } else {
                            ptgs[i] = AreaErrPtg()
                        }
                    }
                }
            }
            FormulaRenderer.toFormulaString(book as FormulaRenderingWorkbook, ptgs)
        } catch (_: RuntimeException) {
            formula
        }
    }

    private fun existingCells(sheet: Sheet, range: CellRange): List<CellPos> {
        val out = ArrayList<CellPos>()
        for (r in range.firstRow..minOf(range.lastRow, sheet.lastRowNum)) {
            val row = sheet.getRow(r) ?: continue
            for (cell in row) {
                if (cell.columnIndex in range.firstCol..range.lastCol) out += CellPos(r, cell.columnIndex)
            }
        }
        return out
    }

    private fun allCells(range: CellRange): List<CellPos> {
        val out = ArrayList<CellPos>(range.cellCount.toInt())
        for (r in range.firstRow..range.lastRow) for (c in range.firstCol..range.lastCol) out += CellPos(r, c)
        return out
    }

    private fun lastColumn(sheet: Sheet): Int = sheet.maxOfOrNull { it.lastCellNum.toInt() - 1 } ?: -1

    private fun removeMergedRegions(sheet: Sheet, predicate: (CellRange) -> Boolean) {
        for (i in sheet.numMergedRegions - 1 downTo 0) {
            val region = sheet.getMergedRegion(i)
            val range = runCatching {
                CellRange(region.firstRow, region.firstColumn, region.lastRow, region.lastColumn)
            }.getOrNull() ?: continue
            if (predicate(range)) sheet.removeMergedRegion(i)
        }
    }

    /** Moves column widths along with the columns (POI only moves the cells). */
    private fun shiftColumnWidths(sheet: Sheet, at: Int, delta: Int) {
        val defaultWidth = sheet.getColumnWidth(format.maxColumns - 1)
        val limit = minOf(format.maxColumns, maxOf(lastColumn(sheet) + 1, 256) + kotlin.math.abs(delta))
        val widths = (0 until limit).map { sheet.getColumnWidth(it) to sheet.isColumnHidden(it) }
        for (c in at until limit) {
            val source = c - delta
            val (width, hidden) = when {
                delta > 0 && c < at + delta -> defaultWidth to false
                source in 0 until limit -> widths[source]
                else -> defaultWidth to false
            }
            if (sheet.getColumnWidth(c) != width) sheet.setColumnWidth(c, width.coerceIn(0, 255 * 256))
            if (sheet.isColumnHidden(c) != hidden) sheet.setColumnHidden(c, hidden)
        }
    }

    private inline fun guard(action: () -> Unit) {
        try {
            action()
        } catch (e: Exception) {
            throw translate(e)
        }
    }

    private fun structureChanged() {
        history.clear()
        evaluator.clearAllCachedResultValues()
        cache = null
        isModified = true
        evaluate = true
    }

    private fun sheetsChanged() {
        history.clear()
        evaluator = newEvaluator()
        cache = null
        isModified = true
        evaluate = true
    }

    private fun isDate1904(): Boolean = when (val wb = workbook) {
        is XSSFWorkbook -> wb.isDate1904
        is HSSFWorkbook -> wb.internalWorkbook.isUsing1904DateWindowing
        else -> false
    }

    private fun prepareForSave() {
        runCatching {
            workbook.setActiveSheet(activeSheet)
            for (i in 0 until sheetCount) workbook.getSheetAt(i).isSelected = i == activeSheet
        }
        if (!evaluate) return
        // Store up-to-date results for apps that read them without recalculating;
        // Excel recalculates anyway on opening.
        for (sheet in workbook) {
            for (row in sheet) {
                for (cell in row) {
                    if (cell.cellType != CellType.FORMULA) continue
                    try {
                        evaluator.evaluateFormulaCell(cell)
                    } catch (_: Throwable) {
                        // Unsupported function or external link: keep the stored result.
                    }
                }
            }
        }
        runCatching { workbook.setForceFormulaRecalculation(true) }
    }

    private fun translate(e: Exception): Exception {
        if (e is EditException) return e
        val message = e.message.orEmpty()
        val reason = when {
            e is FormulaParseException -> EditException.Reason.INVALID_FORMULA
            message.contains("array", ignoreCase = true) -> EditException.Reason.ARRAY_FORMULA
            message.contains("maximum length", ignoreCase = true) -> EditException.Reason.TEXT_TOO_LONG
            message.contains("cell styles", ignoreCase = true) -> EditException.Reason.TOO_MANY_STYLES
            else -> EditException.Reason.FAILED
        }
        return EditException(reason, message, e)
    }

    private fun csvQuote(value: String, separator: Char): String =
        if (value.any { it == separator || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else {
            value
        }

    companion object {
        private val NEXT_ID = AtomicLong()
        private val TIME_ONLY_DAY: LocalDate = LocalDate.of(1899, 12, 31)
        private val BYTE_ORDER_MARK = Char(0xFEFF)
        private const val MAX_STYLED_CELLS = 50_000L
        private const val MAX_PLAIN_COPY = 10_000L
        private const val MAX_CLIP_CELLS = 200_000L

        /** Opens a workbook; [password] for encrypted files. */
        fun open(input: InputStream, password: String? = null, locale: Locale = Locale.getDefault()): SpreadsheetDocument {
            val loaded = WorkbookLoader.load(input, password)
            return SpreadsheetDocument(loaded.workbook, loaded.format, loaded.password, locale, newDocument = false)
        }

        /** A new workbook with one empty sheet. */
        fun create(format: SpreadsheetFormat, locale: Locale = Locale.getDefault()): SpreadsheetDocument {
            val workbook: Workbook = if (format == SpreadsheetFormat.XLS) HSSFWorkbook() else XSSFWorkbook()
            workbook.createSheet(if (locale.language == "fr") "Feuil1" else "Sheet1")
            return SpreadsheetDocument(workbook, format, null, locale, newDocument = true)
        }
    }
}
