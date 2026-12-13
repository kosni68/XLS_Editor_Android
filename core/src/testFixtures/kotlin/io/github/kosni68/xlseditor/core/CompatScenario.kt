package io.github.kosni68.xlseditor.core

import org.apache.poi.hssf.record.crypto.Biff8EncryptionKey
import org.apache.poi.hssf.usermodel.HSSFWorkbook
import org.apache.poi.poifs.crypt.EncryptionInfo
import org.apache.poi.poifs.crypt.EncryptionMode
import org.apache.poi.poifs.filesystem.POIFSFileSystem
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.Workbook
import org.apache.poi.ss.util.CellRangeAddress
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * Every code path of the app on both formats, with checks. Runs on the JVM inside a class
 * loader without the APIs Android lacks (java.awt, javax.xml.stream), and on a device
 * in the app's instrumented tests.
 */
object CompatScenario {
    /** Accounting format of French Excel: four sections, needs care on Android. */
    const val ACCOUNTING = "_-* #,##0.00\\ \"€\"_-;\\-* #,##0.00\\ \"€\"_-;_-* \"-\"??\\ \"€\"_-;_-@_-"

    @JvmStatic
    fun run(): String {
        val log = StringBuilder()
        for (format in SpreadsheetFormat.entries) {
            editSaveReopen(format, log)
            readForeignFile(format, log)
            encrypted(format, log)
        }
        return log.toString()
    }

    private fun editSaveReopen(format: SpreadsheetFormat, log: StringBuilder) {
        val doc = SpreadsheetDocument.create(format, Locale.FRANCE)
        doc.setCell(0, 0, "Libellé")
        doc.setCell(0, 1, "Montant")
        doc.setCell(1, 0, "Café")
        doc.setCell(1, 1, "1 234,5")
        doc.setCell(2, 0, "Thé")
        doc.setCell(2, 1, "-12,25")
        doc.setCell(3, 0, "Total")
        doc.setCell(3, 1, "=SOMME(B2:B3)")
        doc.setCell(4, 1, "12,5 %")
        doc.setCell(5, 1, "13/12/2026")
        doc.setCell(6, 1, "vrai")
        doc.setCell(7, 1, "=MOYENNE(B2;B3)*2")
        val header = CellRange(0, 0, 0, 1)
        doc.applyStyle(header, StylePatch.Bold(true))
        doc.applyStyle(header, StylePatch.Fill(ExcelPalette.PICKER[17]))
        doc.applyStyle(header, StylePatch.FontColor(ExcelPalette.PICKER[5]))
        doc.applyStyle(header, StylePatch.Align(HAlign.CENTER))
        doc.applyStyle(CellRange(1, 1, 3, 1), StylePatch.NumberFormat(ACCOUNTING))

        var snap = doc.snapshot()
        expect(snap.cell(3, 1)?.text?.normalizeSpaces()?.startsWith("1 222,25") == true, "total ${snap.cell(3, 1)}")
        expect(snap.cell(2, 1)?.text?.normalizeSpaces()?.contains("12,25") == true, "negative ${snap.cell(2, 1)}")
        expect(snap.cell(4, 1)?.text == "12,50%", "percent ${snap.cell(4, 1)}")
        expect(snap.cell(5, 1)?.text == "13/12/2026", "date ${snap.cell(5, 1)}")
        expect(snap.cell(6, 1)?.text == "VRAI", "boolean ${snap.cell(6, 1)}")
        expect(snap.cell(7, 1)?.text == "1222,25", "average ${snap.cell(7, 1)}")
        val headerStyle = snap.styleAt(0, 0)
        expect(headerStyle.bold && headerStyle.fillColor == ExcelPalette.PICKER[17].argb, "header style $headerStyle")
        expect(headerStyle.fontColor == ExcelPalette.PICKER[5].argb, "header font $headerStyle")
        expect(headerStyle.hAlign == HAlign.CENTER, "header align $headerStyle")

        // Undo and redo of a value change.
        doc.setCell(1, 1, "100")
        expect(doc.snapshot().cell(3, 1)?.text?.normalizeSpaces()?.startsWith("87,75") == true, "after edit")
        doc.undo()
        expect(doc.snapshot().cell(3, 1)?.text?.normalizeSpaces()?.startsWith("1 222,25") == true, "after undo")
        doc.redo()
        doc.undo()

        // Copy a formula one column right: relative references follow.
        doc.setCell(1, 2, "1")
        doc.setCell(2, 2, "2")
        doc.paste(doc.copy(CellRange.cell(3, 1)), 3, 2)
        expect(doc.editText(3, 2) == "=SUM(C2:C3)", "pasted formula ${doc.editText(3, 2)}")
        expect(doc.snapshot().cell(3, 2)?.text?.normalizeSpaces()?.startsWith("3,00") == true, "pasted value ${doc.snapshot().cell(3, 2)}")

        // Rows and columns: formulas follow the cells.
        doc.insertRows(1, 2)
        expect(doc.editText(5, 1) == "=SUM(B4:B5)", "after insert rows ${doc.editText(5, 1)}")
        doc.deleteRows(1, 2)
        expect(doc.editText(3, 1) == "=SUM(B2:B3)", "after delete rows ${doc.editText(3, 1)}")
        doc.insertColumns(0, 1)
        expect(doc.editText(3, 2) == "=SUM(C2:C3)", "after insert column ${doc.editText(3, 2)}")
        expect(doc.editText(0, 1) == "Libellé", "moved text ${doc.editText(0, 1)}")
        doc.deleteColumns(0, 1)
        expect(doc.editText(3, 1) == "=SUM(B2:B3)", "after delete column ${doc.editText(3, 1)}")

        // Sheets.
        val second = doc.addSheet()
        doc.renameSheet(second, "Synthèse")
        doc.setCell(0, 0, "='Feuil1'!B4*2")
        expect(doc.snapshot().cell(0, 0)?.text == "2444,5", "cross-sheet ${doc.snapshot().cell(0, 0)}")
        doc.moveSheet(second, 0)
        expect(doc.sheetNames == listOf("Synthèse", "Feuil1"), "sheet order ${doc.sheetNames}")
        doc.selectSheet(1)

        val bytes = ByteArrayOutputStream().also(doc::write).toByteArray()
        doc.markSaved()
        val csv = ByteArrayOutputStream().also(doc::exportCsv).toString(Charsets.UTF_8.name())
        expect(csv.contains("Libellé;Montant"), "csv $csv")

        val reopened = SpreadsheetDocument.open(bytes.inputStream(), null, Locale.FRANCE)
        expect(reopened.format == format, "format ${reopened.format}")
        expect(reopened.sheetNames == listOf("Synthèse", "Feuil1"), "reopened sheets ${reopened.sheetNames}")
        reopened.selectSheet(1)
        snap = reopened.snapshot()
        expect(snap.cell(0, 0)?.text == "Libellé", "reopened text ${snap.cell(0, 0)}")
        expect(snap.cell(3, 1)?.text?.normalizeSpaces()?.startsWith("1 222,25") == true, "reopened total ${snap.cell(3, 1)}")
        val style = snap.styleAt(0, 1)
        expect(style.bold && style.fillColor == ExcelPalette.PICKER[17].argb, "reopened style $style")
        log.append("$format edit/save/reopen OK (${bytes.size} bytes)\n")
    }

    /** A workbook written by POI directly, with merged cells and widths, as from another app. */
    private fun readForeignFile(format: SpreadsheetFormat, log: StringBuilder) {
        val wb: Workbook = if (format == SpreadsheetFormat.XLS) HSSFWorkbook() else XSSFWorkbook()
        val sheet = wb.createSheet("Données")
        val style = wb.createCellStyle()
        style.fillForegroundColor = 13 // yellow
        style.fillPattern = FillPatternType.SOLID_FOREGROUND
        val row = sheet.createRow(0)
        row.createCell(0).apply {
            setCellValue("Titre fusionné")
            cellStyle = style
        }
        sheet.addMergedRegion(CellRangeAddress(0, 0, 0, 2))
        sheet.setColumnWidth(0, 30 * 256)
        sheet.createRow(1).createCell(0).setCellValue(42.0)
        sheet.createRow(2).createCell(0).cellFormula = "A2*2"
        // Excel stores formula results in the file; do the same.
        wb.creationHelper.createFormulaEvaluator().evaluateAll()
        val bytes = ByteArrayOutputStream().also(wb::write).toByteArray()

        val doc = SpreadsheetDocument.open(bytes.inputStream(), null, Locale.FRANCE)
        val snap = doc.snapshot()
        expect(snap.merged == listOf(CellRange(0, 0, 0, 2)), "merged ${snap.merged}")
        expect(snap.styleAt(0, 0).fillColor == (OPAQUE_BLACK or 0xFFFF00), "yellow ${snap.styleAt(0, 0)}")
        expect(snap.columns.size(0) > snap.columns.size(1) * 2, "width ${snap.columns.size(0)}")
        expect(snap.cell(2, 0)?.text == "84", "formula ${snap.cell(2, 0)}")
        log.append("$format foreign file OK\n")
    }

    private fun encrypted(format: SpreadsheetFormat, log: StringBuilder) {
        val password = "secret"
        val bytes = encryptedWorkbook(format, password)
        try {
            SpreadsheetDocument.open(bytes.inputStream(), null, Locale.FRANCE)
            error("$format: opened without password")
        } catch (e: PasswordRequiredException) {
            expect(!e.wrongPassword, "first attempt")
        }
        try {
            SpreadsheetDocument.open(bytes.inputStream(), "wrong", Locale.FRANCE)
            error("$format: opened with a wrong password")
        } catch (e: PasswordRequiredException) {
            expect(e.wrongPassword, "wrong password")
        }
        val doc = SpreadsheetDocument.open(bytes.inputStream(), password, Locale.FRANCE)
        expect(doc.isPasswordProtected, "protected flag")
        expect(doc.snapshot().cell(0, 0)?.text == "confidentiel", "decrypted ${doc.snapshot().cell(0, 0)}")
        doc.setCell(1, 0, "modifié")
        val saved = ByteArrayOutputStream().also(doc::write).toByteArray()
        try {
            SpreadsheetDocument.open(saved.inputStream(), null, Locale.FRANCE)
            error("$format: saved file lost its password")
        } catch (_: PasswordRequiredException) {
            // Expected: still encrypted.
        }
        val again = SpreadsheetDocument.open(saved.inputStream(), password, Locale.FRANCE)
        expect(again.snapshot().cell(1, 0)?.text == "modifié", "saved encrypted edit")
        log.append("$format password OK\n")
    }

    private fun encryptedWorkbook(format: SpreadsheetFormat, password: String): ByteArray {
        val wb: Workbook = if (format == SpreadsheetFormat.XLS) HSSFWorkbook() else XSSFWorkbook()
        wb.createSheet("A").createRow(0).createCell(0).setCellValue("confidentiel")
        val out = ByteArrayOutputStream()
        if (wb is HSSFWorkbook) {
            Biff8EncryptionKey.setCurrentUserPassword(password)
            try {
                wb.write(out)
            } finally {
                Biff8EncryptionKey.setCurrentUserPassword(null)
            }
        } else {
            POIFSFileSystem().use { fs ->
                val encryptor = EncryptionInfo(EncryptionMode.agile).encryptor
                encryptor.confirmPassword(password)
                encryptor.getDataStream(fs).use { wb.write(it) }
                fs.writeFilesystem(out)
            }
        }
        return out.toByteArray()
    }

    private const val OPAQUE_BLACK = 0xFF000000.toInt()

    /** French grouping uses no-break spaces; tests compare with plain ones. */
    fun String.normalizeSpaces(): String = replace(Char(0xA0), ' ').replace(Char(0x202F), ' ')

    private fun expect(condition: Boolean, message: String) {
        check(condition) { message }
    }
}
