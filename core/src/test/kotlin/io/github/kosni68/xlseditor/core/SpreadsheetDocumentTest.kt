package io.github.kosni68.xlseditor.core

import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpreadsheetDocumentTest {
    private fun newDoc(format: SpreadsheetFormat) = SpreadsheetDocument.create(format, Locale.FRANCE)

    private fun SpreadsheetDocument.text(row: Int, col: Int) = snapshot().cell(row, col)?.text

    private fun SpreadsheetDocument.roundTrip(): SpreadsheetDocument {
        val bytes = ByteArrayOutputStream().also(::write).toByteArray()
        return SpreadsheetDocument.open(bytes.inputStream(), null, Locale.FRANCE)
    }

    @Test
    fun `full scenario on the plain JVM`() {
        val log = CompatScenario.run()
        println(log)
        assertTrue(log.contains("XLS edit/save/reopen OK"))
    }

    @Test
    fun `html saved as xls is recognised`() {
        val error = assertFailsWith<UnsupportedFileException> {
            SpreadsheetDocument.open("<html><body><table></table></body></html>".byteInputStream())
        }
        assertEquals(UnsupportedFileException.Reason.HTML, error.reason)
    }

    @Test
    fun `other bytes are refused`() {
        val error = assertFailsWith<UnsupportedFileException> {
            SpreadsheetDocument.open(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9).inputStream())
        }
        assertEquals(UnsupportedFileException.Reason.NOT_A_SPREADSHEET, error.reason)
    }

    @Test
    fun `xlsx formula without stored result is computed`() {
        val wb = XSSFWorkbook()
        val row = wb.createSheet("S").createRow(0)
        row.createCell(0).setCellValue(20.0)
        row.createCell(1).cellFormula = "A1/4"
        val bytes = ByteArrayOutputStream().also(wb::write).toByteArray()
        val doc = SpreadsheetDocument.open(bytes.inputStream(), null, Locale.FRANCE)
        assertEquals("5", doc.text(0, 1))
        assertFalse(doc.isModified)
    }

    @Test
    fun `stored results are shown until the first edit`() {
        for (format in SpreadsheetFormat.entries) {
            val doc = newDoc(format)
            doc.setCell(0, 0, "2")
            doc.setCell(0, 1, "=A1*10")
            val reopened = doc.roundTrip()
            assertEquals("20", reopened.text(0, 1))
            reopened.setCell(0, 0, "3")
            assertEquals("30", reopened.text(0, 1), "$format")
            assertTrue(reopened.isModified)
        }
    }

    @Test
    fun `clear keeps formatting and undo restores`() {
        for (format in SpreadsheetFormat.entries) {
            val doc = newDoc(format)
            doc.setCell(0, 0, "valeur")
            doc.applyStyle(CellRange.cell(0, 0), StylePatch.Bold(true))
            doc.clearContents(CellRange(0, 0, 10, 10))
            assertNull(doc.text(0, 0)?.takeIf { it.isNotEmpty() })
            assertTrue(doc.snapshot().styleAt(0, 0).bold, "$format bold kept")
            doc.undo()
            assertEquals("valeur", doc.text(0, 0))
            doc.redo()
            assertEquals("", doc.text(0, 0).orEmpty())
        }
    }

    @Test
    fun `invalid formula is refused and leaves the cell alone`() {
        val doc = newDoc(SpreadsheetFormat.XLSX)
        doc.setCell(0, 0, "avant")
        val error = assertFailsWith<EditException> { doc.setCell(0, 0, "=SOMME(A1") }
        assertEquals(EditException.Reason.INVALID_FORMULA, error.reason)
        assertEquals("avant", doc.text(0, 0))
        assertEquals("avant", doc.editText(0, 0))
    }

    @Test
    fun `paste text from another app`() {
        val doc = newDoc(SpreadsheetFormat.XLSX)
        val pasted = doc.pasteText("Nom\tQté\nPomme\t3\nPoire\t=B2*2\n", 4, 1)
        assertEquals(CellRange(4, 1, 6, 2), pasted)
        assertEquals("Pomme", doc.text(5, 1))
        assertEquals("3", doc.text(5, 2))
        assertEquals("=B2*2", doc.editText(6, 2))
        assertFailsWith<EditException> { doc.pasteText("", 0, 0) }
    }

    @Test
    fun `copy and paste move relative references only`() {
        for (format in SpreadsheetFormat.entries) {
            val doc = newDoc(format)
            doc.setCell(0, 0, "=\$A\$5+B1")
            doc.paste(doc.copy(CellRange.cell(0, 0)), 2, 3)
            assertEquals("=\$A\$5+E3", doc.editText(2, 3), "$format")
            // Moving out of the grid turns the reference into #REF!.
            doc.setCell(5, 5, "=A1")
            doc.paste(doc.copy(CellRange.cell(5, 5)), 0, 0)
            assertEquals("=#REF!", doc.editText(0, 0), "$format")
        }
    }

    @Test
    fun `sheet names are validated`() {
        val doc = newDoc(SpreadsheetFormat.XLSX)
        doc.addSheet()
        assertEquals(EditException.Reason.INVALID_SHEET_NAME, assertFailsWith<EditException> { doc.renameSheet(0, "a/b") }.reason)
        assertEquals(EditException.Reason.DUPLICATE_SHEET_NAME, assertFailsWith<EditException> { doc.renameSheet(0, "feuil2") }.reason)
        doc.deleteSheet(1)
        assertEquals(EditException.Reason.LAST_SHEET, assertFailsWith<EditException> { doc.deleteSheet(0) }.reason)
    }

    @Test
    fun `derived styles are reused`() {
        for (format in SpreadsheetFormat.entries) {
            val doc = newDoc(format)
            val before = doc.workbook.numCellStyles
            doc.applyStyle(CellRange(0, 0, 2, 2), StylePatch.Bold(true))
            doc.applyStyle(CellRange(5, 5, 5, 5), StylePatch.Bold(true))
            assertEquals(before + 1, doc.workbook.numCellStyles, "$format")
            // Already bold: nothing to do, nothing recorded.
            doc.applyStyle(CellRange(5, 5, 5, 5), StylePatch.Bold(true))
            doc.applyStyle(CellRange(0, 0, 0, 0), StylePatch.Clear)
            assertFalse(doc.snapshot().styleAt(0, 0).bold)
            assertTrue(doc.snapshot().styleAt(1, 1).bold)
        }
    }

    @Test
    fun `big selections only touch existing cells`() {
        val doc = newDoc(SpreadsheetFormat.XLSX)
        doc.setCell(3, 0, "x")
        doc.applyStyle(CellRange(0, 0, 1_048_575, 0), StylePatch.Italic(true))
        assertTrue(doc.snapshot().styleAt(3, 0).italic)
        assertEquals(1, doc.snapshot().cells.size)
    }

    @Test
    fun `text format keeps leading zeros`() {
        val doc = newDoc(SpreadsheetFormat.XLSX)
        doc.applyStyle(CellRange.cell(0, 0), StylePatch.NumberFormat(NumberFormats.TEXT))
        doc.setCell(0, 0, "00123")
        assertEquals("00123", doc.text(0, 0))
        assertEquals(CellKind.TEXT, doc.snapshot().cell(0, 0)?.kind)
    }

    @Test
    fun `edit text of each kind`() {
        val doc = newDoc(SpreadsheetFormat.XLSX)
        doc.setCell(0, 0, "12,5 %")
        doc.setCell(1, 0, "13/12/2026 08:30")
        doc.setCell(2, 0, "faux")
        doc.setCell(3, 0, "=1/0")
        doc.setCell(4, 0, "0,1")
        assertEquals("12,5%", doc.editText(0, 0))
        assertEquals("13/12/2026 08:30:00", doc.editText(1, 0))
        assertEquals("FAUX", doc.editText(2, 0))
        assertEquals("=1/0", doc.editText(3, 0))
        assertEquals("#DIV/0!", doc.text(3, 0))
        assertEquals("0,1", doc.editText(4, 0))
    }

    @Test
    fun `search finds displayed text`() {
        val doc = newDoc(SpreadsheetFormat.XLSX)
        doc.setCell(2, 1, "Pomme verte")
        doc.setCell(0, 3, "pomme")
        doc.setCell(1, 0, "Poire")
        assertEquals(listOf(CellPos(0, 3), CellPos(2, 1)), doc.snapshot().find("POMME"))
    }

    @Test
    fun `xls limits are enforced`() {
        val doc = newDoc(SpreadsheetFormat.XLS)
        assertEquals(EditException.Reason.OUT_OF_GRID, assertFailsWith<EditException> { doc.setCell(65_536, 0, "x") }.reason)
        assertEquals(EditException.Reason.OUT_OF_GRID, assertFailsWith<EditException> { doc.setCell(0, 256, "x") }.reason)
        doc.setCell(65_535, 255, "dernière")
        assertEquals("dernière", doc.roundTrip().text(65_535, 255))
    }
}
