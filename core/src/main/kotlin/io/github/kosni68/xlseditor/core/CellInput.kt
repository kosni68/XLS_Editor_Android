package io.github.kosni68.xlseditor.core

import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Locale

/** What the user typed in a cell, once interpreted. */
sealed interface CellInput {
    data object Blank : CellInput
    data class Text(val value: String) : CellInput
    data class Bool(val value: Boolean) : CellInput

    /** Formula without its leading "=", in Excel's English syntax. */
    data class Formula(val formula: String) : CellInput

    /** Number, with the format to give a cell still in "General" ("0%", a date...). */
    data class Number(val value: Double, val format: String? = null) : CellInput

    data class Date(val value: LocalDateTime, val format: String) : CellInput
}

/**
 * Interprets typed text as Excel does: numbers with the device's separators
 * ("1 234,5" in France), percentages, euros, dates, booleans and formulas.
 */
class CellInputParser(locale: Locale) {
    private val decimal = DecimalFormatSymbols.getInstance(locale).decimalSeparator
    private val dayFirst = locale.country != "US"

    fun parse(raw: String, forceText: Boolean = false): CellInput {
        if (raw.isEmpty()) return CellInput.Blank
        if (forceText) return CellInput.Text(raw)
        if (raw.startsWith("'")) return CellInput.Text(raw.substring(1))
        if (raw.length > 1 && raw.startsWith("=")) return CellInput.Formula(FormulaLocalizer.toEnglish(raw.substring(1).trim()))
        val text = raw.trim()
        if (text.isEmpty()) return CellInput.Text(raw)
        when (text.uppercase()) {
            "TRUE", "VRAI" -> return CellInput.Bool(true)
            "FALSE", "FAUX" -> return CellInput.Bool(false)
        }
        if (text.endsWith("%")) {
            val number = parseNumber(text.dropLast(1).trim())
            if (number != null) {
                val format = if (number % 1.0 == 0.0) NumberFormats.PERCENT_INTEGER else NumberFormats.PERCENT
                return CellInput.Number(number / 100, format)
            }
        }
        val euro = text.removeSuffix("€").removePrefix("€").trim()
        if (euro != text) parseNumber(euro)?.let { return CellInput.Number(it, NumberFormats.EURO) }
        parseDate(text)?.let { return it }
        parseNumber(text)?.let { return CellInput.Number(it) }
        return CellInput.Text(raw)
    }

    /** Number written with either separator; spaces as thousand separators. */
    fun parseNumber(input: String): Double? {
        val spaced = input.replace(NO_BREAK_SPACE, ' ').replace(NARROW_NO_BREAK_SPACE, ' ').trim()
        // Spaces only as thousand separators: "06 12 34 56 78" stays text.
        if (spaced.contains(' ') && !SPACED_NUMBER.matches(spaced)) return null
        var text = spaced.replace(" ", "")
        if (text.isEmpty() || !NUMBER_CHARS.matches(text)) return null
        val lastComma = text.lastIndexOf(',')
        val lastDot = text.lastIndexOf('.')
        text = when {
            lastComma >= 0 && lastDot >= 0 -> {
                // The separator written last is the decimal one: "1.234,5" or "1,234.5".
                if (lastComma > lastDot) text.replace(".", "").replace(',', '.') else text.replace(",", "")
            }
            lastComma >= 0 -> {
                val groups = text.count { it == ',' }
                val digitsAfter = text.length - lastComma - 1
                if (decimal == ',' || groups > 1 || digitsAfter != 3) {
                    if (groups > 1) text.replace(",", "") else text.replace(',', '.')
                } else {
                    text.replace(",", "")
                }
            }
            lastDot >= 0 && text.count { it == '.' } > 1 -> text.replace(".", "")
            else -> text
        }
        if (!PLAIN_NUMBER.matches(text)) return null
        return text.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    private fun parseDate(text: String): CellInput.Date? {
        ISO_DATE.matchEntire(text)?.let { m ->
            val date = date(m.groupValues[1], m.groupValues[2], m.groupValues[3]) ?: return null
            return withTime(date, m.groupValues[4])
        }
        SLASH_DATE.matchEntire(text)?.let { m ->
            val (a, b, year) = Triple(m.groupValues[1], m.groupValues[2], m.groupValues[3])
            val fullYear = when (year.length) {
                2 -> (2000 + year.toInt()).let { if (it > 2029) it - 100 else it }.toString()
                else -> year
            }
            val date = if (dayFirst) date(fullYear, b, a) else date(fullYear, a, b)
            return date?.let { withTime(it, m.groupValues[4]) }
        }
        TIME.matchEntire(text)?.let { m ->
            val time = time(m.groupValues[1], m.groupValues[2], m.groupValues[3]) ?: return null
            // Excel stores a time alone as a fraction of 1899-12-31.
            return CellInput.Date(LocalDateTime.of(LocalDate.of(1899, 12, 31), time), NumberFormats.TIME)
        }
        return null
    }

    private fun withTime(date: LocalDate, timeText: String): CellInput.Date? {
        if (timeText.isBlank()) return CellInput.Date(date.atStartOfDay(), NumberFormats.DATE)
        val m = TIME.matchEntire(timeText.trim()) ?: return null
        val time = time(m.groupValues[1], m.groupValues[2], m.groupValues[3]) ?: return null
        return CellInput.Date(LocalDateTime.of(date, time), NumberFormats.DATE_TIME)
    }

    private fun date(year: String, month: String, day: String): LocalDate? =
        runCatching { LocalDate.of(year.toInt(), month.toInt(), day.toInt()) }.getOrNull()
            ?.takeIf { it.year in 1900..9999 }

    private fun time(hour: String, minute: String, second: String): LocalTime? =
        runCatching { LocalTime.of(hour.toInt(), minute.toInt(), second.ifEmpty { "0" }.toInt()) }.getOrNull()

    private companion object {
        val NO_BREAK_SPACE = Char(0xA0)
        val NARROW_NO_BREAK_SPACE = Char(0x202F)
        val SPACED_NUMBER = Regex("""[+-]?[0-9]{1,3}( [0-9]{3})+([.,][0-9]+)?""")
        val NUMBER_CHARS = Regex("""[+-]?[0-9.,]+([eE][+-]?[0-9]+)?""")
        val PLAIN_NUMBER = Regex("""[+-]?([0-9]+\.?[0-9]*|\.[0-9]+)([eE][+-]?[0-9]+)?""")
        val ISO_DATE = Regex("""(\d{4})-(\d{1,2})-(\d{1,2})(?:[ T](.+))?""")
        val SLASH_DATE = Regex("""(\d{1,2})[/.](\d{1,2})[/.](\d{4}|\d{2})(?:\s+(.+))?""")
        val TIME = Regex("""(\d{1,2}):(\d{2})(?::(\d{2}))?""")
    }
}

/**
 * Accepts formulas typed the French way: French function names ("SOMME") and ";"
 * between arguments with "," as decimal separator. POI only knows Excel's
 * English syntax, which is also how files store formulas.
 */
object FormulaLocalizer {
    private val FRENCH = mapOf(
        "SOMME" to "SUM", "MOYENNE" to "AVERAGE", "NB" to "COUNT", "NBVAL" to "COUNTA",
        "NB.VIDE" to "COUNTBLANK", "NB.SI" to "COUNTIF", "NB.SI.ENS" to "COUNTIFS",
        "SOMME.SI" to "SUMIF", "SOMME.SI.ENS" to "SUMIFS", "MOYENNE.SI" to "AVERAGEIF",
        "SOMMEPROD" to "SUMPRODUCT", "PRODUIT" to "PRODUCT", "MEDIANE" to "MEDIAN",
        "ECARTYPE" to "STDEV", "GRANDE.VALEUR" to "LARGE", "PETITE.VALEUR" to "SMALL", "RANG" to "RANK",
        "SI" to "IF", "SIERREUR" to "IFERROR", "ET" to "AND", "OU" to "OR", "NON" to "NOT",
        "CHOISIR" to "CHOOSE", "ARRONDI" to "ROUND", "ARRONDI.SUP" to "ROUNDUP", "ARRONDI.INF" to "ROUNDDOWN",
        "ENT" to "INT", "TRONQUE" to "TRUNC", "PLAFOND" to "CEILING", "PLANCHER" to "FLOOR",
        "PUISSANCE" to "POWER", "RACINE" to "SQRT", "SIGNE" to "SIGN", "ALEA" to "RAND",
        "ALEA.ENTRE.BORNES" to "RANDBETWEEN", "RECHERCHEV" to "VLOOKUP", "RECHERCHEH" to "HLOOKUP",
        "RECHERCHE" to "LOOKUP", "EQUIV" to "MATCH", "DECALER" to "OFFSET", "LIGNE" to "ROW",
        "COLONNE" to "COLUMN", "LIGNES" to "ROWS", "COLONNES" to "COLUMNS",
        "CONCATENER" to "CONCATENATE", "GAUCHE" to "LEFT", "DROITE" to "RIGHT", "STXT" to "MID",
        "NBCAR" to "LEN", "MAJUSCULE" to "UPPER", "MINUSCULE" to "LOWER", "NOMPROPRE" to "PROPER",
        "SUPPRESPACE" to "TRIM", "TEXTE" to "TEXT", "CNUM" to "VALUE", "SUBSTITUE" to "SUBSTITUTE",
        "REMPLACER" to "REPLACE", "TROUVE" to "FIND", "CHERCHE" to "SEARCH", "CAR" to "CHAR",
        "AUJOURDHUI" to "TODAY", "MAINTENANT" to "NOW", "ANNEE" to "YEAR", "MOIS" to "MONTH",
        "JOUR" to "DAY", "HEURE" to "HOUR", "SECONDE" to "SECOND", "JOURSEM" to "WEEKDAY",
        "FIN.MOIS" to "EOMONTH", "MOIS.DECALER" to "EDATE", "NB.JOURS.OUVRES" to "NETWORKDAYS",
        "SERIE.JOUR.OUVRE" to "WORKDAY", "NO.SEMAINE" to "WEEKNUM", "TEMPS" to "TIME",
        "ESTVIDE" to "ISBLANK", "ESTNUM" to "ISNUMBER", "ESTTEXTE" to "ISTEXT", "ESTERREUR" to "ISERROR",
        "ESTERR" to "ISERR", "ESTNA" to "ISNA", "VPM" to "PMT", "VA" to "PV", "VC" to "FV",
        "VRAI" to "TRUE", "FAUX" to "FALSE",
    )

    fun toEnglish(formula: String): String {
        val frenchSeparators = hasOutsideStrings(formula, ';')
        val out = StringBuilder(formula.length)
        var i = 0
        var braces = 0
        while (i < formula.length) {
            val c = formula[i]
            when {
                c == '"' || c == '\'' -> {
                    // String literal or quoted sheet name: copied as is.
                    val end = closingQuote(formula, i)
                    out.append(formula, i, end)
                    i = end
                    continue
                }
                c == '{' -> braces++
                c == '}' -> braces = maxOf(0, braces - 1)
                c.isLetter() || c == '_' -> {
                    var j = i
                    while (j < formula.length && (formula[j].isLetterOrDigit() || formula[j] == '.' || formula[j] == '_')) j++
                    val word = formula.substring(i, j)
                    val next = formula.getOrNull(j)
                    val previous = out.lastOrNull()
                    val isName = previous == null || !(previous.isLetterOrDigit() || previous == '!' || previous == '$')
                    val english = FRENCH[word.uppercase()]
                    if (english != null && isName && next != '!' && (next == '(' || english == "TRUE" || english == "FALSE")) {
                        out.append(english)
                    } else {
                        out.append(word)
                    }
                    i = j
                    continue
                }
                frenchSeparators && braces == 0 && c == ';' -> {
                    out.append(',')
                    i++
                    continue
                }
                frenchSeparators && braces == 0 && c == ',' &&
                    formula.getOrNull(i - 1)?.isDigit() == true && formula.getOrNull(i + 1)?.isDigit() == true -> {
                    out.append('.')
                    i++
                    continue
                }
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    private fun closingQuote(text: String, start: Int): Int {
        val quote = text[start]
        var i = start + 1
        while (i < text.length) {
            if (text[i] == quote) {
                if (text.getOrNull(i + 1) == quote) {
                    i += 2
                    continue
                }
                return i + 1
            }
            i++
        }
        return text.length
    }

    private fun hasOutsideStrings(text: String, ch: Char): Boolean {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '"' || c == '\'') {
                i = closingQuote(text, i)
                continue
            }
            if (c == ch) return true
            i++
        }
        return false
    }
}
