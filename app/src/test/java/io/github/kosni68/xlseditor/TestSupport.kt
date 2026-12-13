package io.github.kosni68.xlseditor

import android.os.Looper
import io.github.kosni68.xlseditor.editor.EditorViewModel
import org.apache.poi.ss.usermodel.BorderStyle
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.HorizontalAlignment
import org.apache.poi.ss.usermodel.IndexedColors
import org.apache.poi.ss.util.CellRangeAddress
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.Duration

/**
 * Runs the main looper until [condition] holds: the view model works on its own
 * thread and posts the results back to the main thread.
 */
fun awaitUntil(timeoutMs: Long = 20_000, condition: () -> Boolean) {
    val end = System.currentTimeMillis() + timeoutMs
    while (true) {
        // Also moves the fake clock on, so delayed main-thread work (debounces) runs.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
        if (condition()) return
        check(System.currentTimeMillis() < end) { "condition not met in $timeoutMs ms" }
        Thread.sleep(5)
    }
}

/** Waits until every queued workbook operation has been applied. */
fun EditorViewModel.settle() = awaitUntil { isIdle }

/** A small, realistic workbook: merged title, styled header, numbers, formulas, wrap. */
fun sampleWorkbook(dir: File): File {
    val file = File(dir, "Budget 2026.xlsx")
    XSSFWorkbook().use { wb ->
        val sheet = wb.createSheet("Budget")
        wb.createSheet("Notes")
        val title = wb.createCellStyle().apply {
            setFont(wb.createFont().apply { bold = true; fontHeightInPoints = 14 })
            alignment = HorizontalAlignment.CENTER
        }
        val header = wb.createCellStyle().apply {
            setFont(wb.createFont().apply { bold = true; color = IndexedColors.WHITE.index })
            fillForegroundColor = IndexedColors.SEA_GREEN.index
            fillPattern = FillPatternType.SOLID_FOREGROUND
            borderBottom = BorderStyle.MEDIUM
        }
        val money = wb.createCellStyle().apply { dataFormat = wb.createDataFormat().getFormat("#,##0.00\\ \"€\"") }
        val percent = wb.createCellStyle().apply { dataFormat = wb.createDataFormat().getFormat("0.0%") }
        val wrap = wb.createCellStyle().apply { wrapText = true }

        sheet.createRow(0).createCell(0).apply { setCellValue("Budget du foyer — décembre"); cellStyle = title }
        sheet.addMergedRegion(CellRangeAddress(0, 0, 0, 3))
        val head = sheet.createRow(2)
        listOf("Poste", "Prévu", "Réel", "Écart").forEachIndexed { i, text ->
            head.createCell(i).apply { setCellValue(text); cellStyle = header }
        }
        val lines = listOf(
            Triple("Loyer", 850.0, 850.0),
            Triple("Courses", 420.0, 463.27),
            Triple("Énergie", 120.0, 98.5),
            Triple("Transports", 90.0, 112.4),
            Triple("Loisirs", 150.0, 87.0),
        )
        lines.forEachIndexed { i, (label, planned, actual) ->
            val row = sheet.createRow(3 + i)
            row.createCell(0).setCellValue(label)
            row.createCell(1).apply { setCellValue(planned); cellStyle = money }
            row.createCell(2).apply { setCellValue(actual); cellStyle = money }
            row.createCell(3).apply { cellFormula = "(C${4 + i}-B${4 + i})/B${4 + i}"; cellStyle = percent }
        }
        val total = sheet.createRow(8)
        total.createCell(0).apply { setCellValue("Total"); cellStyle = header }
        total.createCell(1).apply { cellFormula = "SUM(B4:B8)"; cellStyle = money }
        total.createCell(2).apply { cellFormula = "SUM(C4:C8)"; cellStyle = money }
        sheet.createRow(10).createCell(0).apply {
            setCellValue("Les dépenses de transport incluent le passe Navigo et un plein d'essence.")
            cellStyle = wrap
        }
        sheet.getRow(10).heightInPoints = 45f
        sheet.setColumnWidth(0, 18 * 256)
        sheet.setColumnWidth(1, 13 * 256)
        sheet.setColumnWidth(2, 13 * 256)
        wb.creationHelper.createFormulaEvaluator().evaluateAll()
        file.outputStream().use(wb::write)
    }
    return file
}
