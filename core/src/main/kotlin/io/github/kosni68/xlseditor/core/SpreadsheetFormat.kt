package io.github.kosni68.xlseditor.core

/** File formats the editor reads and writes. */
enum class SpreadsheetFormat(
    val extension: String,
    val mimeType: String,
    /** Grid limits of the format (Excel 97-2003 or Excel 2007+). */
    val maxRows: Int,
    val maxColumns: Int,
) {
    XLS("xls", "application/vnd.ms-excel", 65_536, 256),
    XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", 1_048_576, 16_384),
    ;

    companion object {
        /**
         * MIME types offered in the file picker and accepted from other apps; lower case,
         * as Android matches them (and as its own MIME table spells them).
         */
        val OPENABLE_MIME_TYPES = listOf(
            XLS.mimeType,
            XLSX.mimeType,
            "application/vnd.ms-excel.sheet.macroenabled.12",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.template",
            "application/vnd.ms-excel.template.macroenabled.12",
        )
    }
}
