package io.github.kosni68.xlseditor.core

import org.apache.poi.ss.usermodel.Cell
import org.apache.poi.ss.usermodel.CellType
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.DateUtil
import org.apache.poi.ss.usermodel.FormulaError
import org.apache.poi.ss.usermodel.FormulaEvaluator
import org.apache.poi.xssf.usermodel.XSSFCell
import java.math.BigDecimal
import java.text.DecimalFormatSymbols
import java.time.LocalDateTime
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.abs

/**
 * Text shown for a cell, as Excel would display it.
 *
 * POI's DataFormatter hands number formats with several sections ("positive;negative;zero",
 * the usual accounting and currency formats) to its CellFormat class, which needs java.awt
 * and fails on Android with an Error that DataFormatter does not catch. This class picks
 * the section itself and only gives DataFormatter single-section formats.
 */
class CellFormatter(val locale: Locale) {
    private val dataFormatter = DataFormatter(locale)
    private val french = locale.language == "fr"
    val trueText = if (french) "VRAI" else "TRUE"
    val falseText = if (french) "FAUX" else "FALSE"
    private val decimalSeparator = DecimalFormatSymbols.getInstance(locale).decimalSeparator

    /** Excel built-in format 14 follows the system short date: dd/mm/yyyy in France. */
    private val shortDateFormat: String = excelShortDate(locale)

    /**
     * Displayed text and kind of [cell]. Formulas are recomputed with [evaluator] when
     * [evaluateAll] is set, otherwise only when the file stores no result for them.
     */
    fun display(cell: Cell, evaluator: FormulaEvaluator?, evaluateAll: Boolean = evaluator != null): Pair<String, CellKind> {
        return when (cell.cellType) {
            CellType.NUMERIC -> formatNumericCell(cell, cell.numericCellValue) to CellKind.NUMBER
            CellType.STRING -> cell.stringCellValue to CellKind.TEXT
            CellType.BOOLEAN -> booleanText(cell.booleanCellValue) to CellKind.BOOLEAN
            CellType.ERROR -> errorText(cell.errorCellValue.toInt()) to CellKind.ERROR
            CellType.FORMULA -> displayFormula(cell, evaluator, evaluateAll)
            else -> "" to CellKind.BLANK
        }
    }

    private fun displayFormula(cell: Cell, evaluator: FormulaEvaluator?, evaluateAll: Boolean): Pair<String, CellKind> {
        val mustEvaluate = evaluateAll || (cell is XSSFCell && !cell.ctCell.isSetV)
        val type = if (mustEvaluate && evaluator != null) {
            // Unsupported functions or external links: keep the result Excel stored.
            try {
                evaluator.evaluateFormulaCell(cell)
            } catch (_: Throwable) {
                cell.cachedFormulaResultType
            }
        } else {
            cell.cachedFormulaResultType
        }
        return try {
            when (type) {
                CellType.NUMERIC -> formatNumericCell(cell, cell.numericCellValue) to CellKind.NUMBER
                CellType.STRING -> cell.stringCellValue to CellKind.TEXT
                CellType.BOOLEAN -> booleanText(cell.booleanCellValue) to CellKind.BOOLEAN
                CellType.ERROR -> errorText(cell.errorCellValue.toInt()) to CellKind.ERROR
                else -> "" to CellKind.BLANK
            }
        } catch (_: RuntimeException) {
            "" to CellKind.BLANK
        }
    }

    private fun formatNumericCell(cell: Cell, value: Double): String {
        val style = cell.cellStyle
        val index = style.dataFormat.toInt() and 0xFFFF
        return formatNumber(value, index, style.dataFormatString)
    }

    /** Formats [value] with the Excel number format [format] (built-in index [formatIndex]). */
    fun formatNumber(value: Double, formatIndex: Int, format: String?): String {
        if (value.isNaN() || value.isInfinite()) return errorText(FormulaError.NUM.code.toInt())
        val text = try {
            when {
                formatIndex == 14 -> dataFormatter.formatRawCellContents(value, -1, shortDateFormat)
                formatIndex == 22 -> dataFormatter.formatRawCellContents(value, -1, "$shortDateFormat hh:mm")
                format.isNullOrBlank() -> dataFormatter.formatRawCellContents(value, -1, "General")
                else -> {
                    val choice = FormatSections.choose(format, value)
                    when {
                        choice == null -> FormatSections.literal(format, value)
                            ?: dataFormatter.formatRawCellContents(value, formatIndex, format)
                        choice.format.isBlank() -> ""
                        else -> {
                            val shown = if (choice.absolute) abs(value) else value
                            FormatSections.literal(choice.format, shown)
                                ?: dataFormatter.formatRawCellContents(shown, -1, choice.format)
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            null
        }
        return text?.trim() ?: plainNumber(value)
    }

    /** Text placed in the formula bar to edit [cell]. */
    fun editText(cell: Cell): String = when (cell.cellType) {
        CellType.FORMULA -> "=" + cell.cellFormula
        CellType.NUMERIC -> numberEditText(cell)
        CellType.STRING -> cell.stringCellValue
        CellType.BOOLEAN -> booleanText(cell.booleanCellValue)
        CellType.ERROR -> errorText(cell.errorCellValue.toInt())
        else -> ""
    }

    private fun numberEditText(cell: Cell): String {
        val value = cell.numericCellValue
        val isDate = try {
            DateUtil.isCellDateFormatted(cell)
        } catch (_: RuntimeException) {
            false
        }
        if (isDate) {
            val dateTime = try {
                cell.localDateTimeCellValue
            } catch (_: RuntimeException) {
                null
            }
            if (dateTime != null) return dateEditText(value, dateTime)
        }
        val format = cell.cellStyle.dataFormatString.orEmpty()
        return if (FormatSections.hasUnquoted(format, '%')) plainNumber(value * 100) + "%" else plainNumber(value)
    }

    private fun dateEditText(value: Double, dateTime: LocalDateTime): String {
        val datePattern = if (french) "dd/MM/yyyy" else "yyyy-MM-dd"
        val hasTime = dateTime.toLocalTime().toSecondOfDay() != 0
        val pattern = when {
            value < 1.0 -> "HH:mm:ss"
            hasTime -> "$datePattern HH:mm:ss"
            else -> datePattern
        }
        return dateTime.format(DateTimeFormatter.ofPattern(pattern, locale))
    }

    /** Shortest plain decimal writing of [value], with the locale decimal separator. */
    fun plainNumber(value: Double): String {
        if (value.isNaN() || value.isInfinite()) return value.toString()
        val text = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
        val normalized = if (text == "-0") "0" else text
        return if (decimalSeparator == '.') normalized else normalized.replace('.', decimalSeparator)
    }

    fun booleanText(value: Boolean) = if (value) trueText else falseText

    fun errorText(code: Int): String = try {
        FormulaError.forInt(code).string
    } catch (_: IllegalArgumentException) {
        "#N/A"
    }

    companion object {
        /** Excel spelling of the locale's short date ("dd/mm/yyyy" in France). */
        fun excelShortDate(locale: Locale): String {
            val pattern = try {
                DateTimeFormatterBuilder.getLocalizedDateTimePattern(
                    FormatStyle.SHORT,
                    null,
                    IsoChronology.INSTANCE,
                    locale,
                )
            } catch (_: RuntimeException) {
                return "dd/mm/yyyy"
            }
            val out = StringBuilder()
            var i = 0
            while (i < pattern.length) {
                val c = pattern[i]
                var run = 1
                while (i + run < pattern.length && pattern[i + run] == c) run++
                when (c) {
                    'd' -> out.append(if (run >= 2) "dd" else "d")
                    'M', 'L' -> out.append(if (run >= 2) "mm" else "m")
                    'y', 'u' -> out.append("yyyy")
                    '\'' -> Unit
                    else -> repeat(run) { out.append(c) }
                }
                i += run
            }
            return out.toString().ifBlank { "dd/mm/yyyy" }
        }
    }
}

/** Splits and picks the sections of an Excel number format ("pos;neg;zero;text"). */
internal object FormatSections {
    private val CONDITION = Regex("""\[(<=|>=|<>|<|>|=)\s*(-?[0-9]*\.?[0-9]+(?:[eE][+-]?[0-9]+)?)\s*]""")
    private val COLOR = Regex("""\[(?i:black|blue|cyan|green|magenta|red|white|yellow|color\s*[0-9]+)]""")

    data class Choice(val format: String, val absolute: Boolean)

    /** Sections of [format], split on the semicolons outside quotes, escapes and brackets. */
    fun split(format: String): List<String> {
        val sections = mutableListOf<String>()
        val current = StringBuilder()
        var i = 0
        var inQuote = false
        var inBracket = false
        while (i < format.length) {
            val c = format[i]
            when {
                inQuote -> {
                    current.append(c)
                    if (c == '"') inQuote = false
                }
                c == '"' -> {
                    current.append(c)
                    inQuote = true
                }
                c == '\\' && i + 1 < format.length -> {
                    current.append(c).append(format[i + 1])
                    i++
                }
                inBracket -> {
                    current.append(c)
                    if (c == ']') inBracket = false
                }
                c == '[' -> {
                    current.append(c)
                    inBracket = true
                }
                c == ';' -> {
                    sections += current.toString()
                    current.setLength(0)
                }
                else -> current.append(c)
            }
            i++
        }
        sections += current.toString()
        return sections
    }

    /** True when [ch] appears outside quotes, escapes and brackets. */
    fun hasUnquoted(format: String, ch: Char): Boolean {
        var inQuote = false
        var inBracket = false
        var i = 0
        while (i < format.length) {
            val c = format[i]
            when {
                inQuote -> if (c == '"') inQuote = false
                c == '"' -> inQuote = true
                c == '\\' -> i++
                inBracket -> if (c == ']') inBracket = false
                c == '[' -> inBracket = true
                c == ch -> return true
            }
            i++
        }
        return false
    }

    /**
     * Section to use for [value], or null when the format has a single plain section
     * that DataFormatter handles as is.
     */
    fun choose(format: String, value: Double): Choice? {
        val all = split(format)
        if (all.size == 1 && CONDITION.find(all[0]) == null) return null
        val numeric = if (all.size > 1 && hasUnquoted(all.last(), '@')) all.dropLast(1) else all
        val sections = numeric.take(3)
        val conditions = sections.map { condition(it) }
        if (conditions.any { it != null }) {
            sections.forEachIndexed { i, section ->
                val test = conditions[i]
                if (test != null && test(value)) return Choice(clean(section), absolute = false)
            }
            val fallback = sections.indices.firstOrNull { conditions[it] == null }
            return Choice(clean(sections[fallback ?: sections.lastIndex]), absolute = false)
        }
        return when {
            sections.size == 1 -> Choice(clean(sections[0]), absolute = false)
            value > 0.0 -> Choice(clean(sections[0]), absolute = false)
            value < 0.0 -> Choice(clean(sections[1]), absolute = true)
            sections.size >= 3 -> Choice(clean(sections[2]), absolute = false)
            else -> Choice(clean(sections[0]), absolute = false)
        }
    }

    /**
     * Text of a section without digit placeholders ("grand", or `"-"??` for zero in
     * accounting formats), which DataFormatter does not render; null for other sections.
     */
    fun literal(section: String, value: Double): String? {
        val out = StringBuilder()
        var inBracket = false
        var i = 0
        while (i < section.length) {
            val c = section[i]
            when {
                inBracket -> if (c == ']') inBracket = false
                c == '[' -> inBracket = true
                c == '"' -> {
                    val end = section.indexOf('"', i + 1).let { if (it < 0) section.length else it }
                    out.append(section, i + 1, end)
                    i = end
                }
                c == '\\' -> {
                    if (i + 1 < section.length) out.append(section[i + 1])
                    i++
                }
                c == '_' -> {
                    out.append(' ')
                    i++
                }
                c == '*' -> i++
                // "?" shows a space for an insignificant zero digit.
                c == '?' -> if (value == 0.0) out.append(' ') else return null
                c == '0' || c == '#' || c == '@' || c == '%' || c.isLetter() -> return null
                else -> out.append(c)
            }
            i++
        }
        return out.toString().replace(MULTIPLE_SPACES, " ").trim()
    }

    private val MULTIPLE_SPACES = Regex(" {2,}")

    private fun condition(section: String): ((Double) -> Boolean)? {
        val match = CONDITION.find(section) ?: return null
        val bound = match.groupValues[2].toDoubleOrNull() ?: return null
        return when (match.groupValues[1]) {
            "<" -> { v -> v < bound }
            "<=" -> { v -> v <= bound }
            ">" -> { v -> v > bound }
            ">=" -> { v -> v >= bound }
            "=" -> { v -> v == bound }
            else -> { v -> v != bound }
        }
    }

    private fun clean(section: String): String = section.replace(CONDITION, "").replace(COLOR, "")
}
