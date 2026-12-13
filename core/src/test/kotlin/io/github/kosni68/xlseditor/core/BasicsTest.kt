package io.github.kosni68.xlseditor.core

import org.junit.Test
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CellRefsTest {
    @Test
    fun `column names`() {
        assertEquals("A", columnName(0))
        assertEquals("Z", columnName(25))
        assertEquals("AA", columnName(26))
        assertEquals("AZ", columnName(51))
        assertEquals("XFD", columnName(16_383))
    }

    @Test
    fun `A1 references`() {
        assertEquals(CellPos(11, 1), parseA1("B12"))
        assertEquals(CellPos(0, 0), parseA1("\$a\$1"))
        assertEquals(CellPos(0, 16_383), parseA1("XFD1"))
        assertNull(parseA1("B0"))
        assertNull(parseA1("12B"))
        assertEquals("C3:D4", CellRange(2, 2, 3, 3).toString())
    }

    @Test
    fun `ranges`() {
        val a = CellRange(0, 0, 4, 4)
        val b = CellRange(3, 3, 9, 9)
        assertEquals(CellRange(3, 3, 4, 4), a.intersect(b))
        assertEquals(CellRange(0, 0, 9, 9), a.union(b))
        assertNull(a.intersect(CellRange(5, 5, 6, 6)))
        assertEquals(CellRange(1, 1, 3, 3), CellRange.between(3, 3, 1, 1))
    }

    @Test
    fun `cell keys round-trip`() {
        val key = cellKey(1_048_575, 16_383)
        assertEquals(1_048_575, keyRow(key))
        assertEquals(16_383, keyCol(key))
    }
}

class AxisSizesTest {
    private val axis = AxisSizes(count = 1_000_000, defaultSize = 20.0, overrides = mapOf(2 to 50.0, 5 to 0.0))

    @Test
    fun `positions add overrides`() {
        assertEquals(0.0, axis.start(0))
        assertEquals(40.0, axis.start(2))
        assertEquals(90.0, axis.start(3))
        assertEquals(130.0, axis.start(5))
        assertEquals(130.0, axis.start(6)) // row 5 is hidden
        assertEquals(1_000_000 * 20.0 + 30.0 - 20.0, axis.total)
    }

    @Test
    fun `index at position`() {
        assertEquals(0, axis.indexAt(-5.0))
        assertEquals(2, axis.indexAt(45.0))
        assertEquals(2, axis.indexAt(89.9))
        assertEquals(3, axis.indexAt(90.0))
        assertEquals(6, axis.indexAt(130.0)) // skips the hidden row
        assertEquals(7, axis.indexAt(150.0))
        assertEquals(999_999, axis.indexAt(1e12))
    }
}

class CellInputParserTest {
    private val fr = CellInputParser(Locale.FRANCE)
    private val us = CellInputParser(Locale.US)

    @Test
    fun `numbers the French way`() {
        assertEquals(CellInput.Number(1234.5), fr.parse("1 234,5"))
        assertEquals(CellInput.Number(1234.5), fr.parse("1234.5"))
        assertEquals(CellInput.Number(1234567.0), fr.parse("1.234.567"))
        assertEquals(CellInput.Number(-12.25), fr.parse("-12,25"))
        assertEquals(CellInput.Number(1.234), fr.parse("1,234"))
        assertEquals(CellInput.Number(1500.0), fr.parse("1.5e3"))
    }

    @Test
    fun `numbers the US way`() {
        assertEquals(CellInput.Number(1234.0), us.parse("1,234"))
        assertEquals(CellInput.Number(1234.5), us.parse("1,234.5"))
        assertEquals(CellInput.Number(1.5), us.parse("1,5"))
    }

    @Test
    fun `percent euro boolean`() {
        assertEquals(CellInput.Number(0.125, NumberFormats.PERCENT), fr.parse("12,5 %"))
        assertEquals(CellInput.Number(0.2, NumberFormats.PERCENT_INTEGER), fr.parse("20%"))
        assertEquals(CellInput.Number(12.5, NumberFormats.EURO), fr.parse("12,50 €"))
        assertEquals(CellInput.Bool(true), fr.parse("Vrai"))
        assertEquals(CellInput.Bool(false), fr.parse("FALSE"))
    }

    @Test
    fun `text stays text`() {
        assertEquals(CellInput.Text("06 12 34 56 78"), fr.parse("06 12 34 56 78"))
        assertEquals(CellInput.Text("12-5"), fr.parse("12-5"))
        assertEquals(CellInput.Text("0042"), fr.parse("'0042"))
        assertEquals(CellInput.Text("1,5"), fr.parse("1,5", forceText = true))
        assertEquals(CellInput.Text("Bonjour"), fr.parse("Bonjour"))
        assertEquals(CellInput.Blank, fr.parse(""))
        assertEquals(CellInput.Text("="), fr.parse("="))
    }

    @Test
    fun `dates and times`() {
        val date = fr.parse("13/12/2026") as CellInput.Date
        assertEquals("2026-12-13T00:00", date.value.toString())
        assertEquals(NumberFormats.DATE, date.format)
        assertEquals("2026-12-13T00:00", (fr.parse("13.12.2026") as CellInput.Date).value.toString())
        assertEquals("2026-12-13T08:30", (fr.parse("2026-12-13 08:30") as CellInput.Date).value.toString())
        assertEquals(NumberFormats.TIME, (fr.parse("14:05") as CellInput.Date).format)
        assertEquals("2026-12-01T00:00", (us.parse("12/1/2026") as CellInput.Date).value.toString())
        assertEquals(CellInput.Text("31/02/2026"), fr.parse("31/02/2026"))
    }

    @Test
    fun `formulas in French`() {
        assertEquals(CellInput.Formula("SUM(A1:A3)"), fr.parse("=SOMME(A1:A3)"))
        assertEquals(CellInput.Formula("IF(A1>1.5,\"oui\",\"non\")"), fr.parse("=si(A1>1,5;\"oui\";\"non\")"))
        assertEquals(CellInput.Formula("SUM(A1,B1)"), fr.parse("=SUM(A1,B1)"))
    }
}

class FormulaLocalizerTest {
    @Test
    fun `keeps strings and sheet names`() {
        assertEquals("CONCATENATE(\"SOMME;\",'NB'!A1)", FormulaLocalizer.toEnglish("CONCATENER(\"SOMME;\";'NB'!A1)"))
    }

    @Test
    fun `nested functions and booleans`() {
        assertEquals("IFERROR(VLOOKUP(A1,B:C,2,FALSE),0)", FormulaLocalizer.toEnglish("SIERREUR(RECHERCHEV(A1;B:C;2;FAUX);0)"))
        assertEquals("ROUND(AVERAGE(A1:A9),2)", FormulaLocalizer.toEnglish("ARRONDI(MOYENNE(A1:A9);2)"))
    }

    @Test
    fun `cell references are not function names`() {
        // "SI1" is a cell (column SI), not the function SI.
        assertEquals("SI1+ET2", FormulaLocalizer.toEnglish("SI1+ET2"))
    }
}

class CellFormatterTest {
    private val fr = CellFormatter(Locale.FRANCE)

    private fun String.plain() = replace(Char(0xA0), ' ').replace(Char(0x202F), ' ')

    @Test
    fun `accounting format picks the right section`() {
        val format = CompatScenario.ACCOUNTING
        assertEquals("1 234,50 €", fr.formatNumber(1234.5, 164, format).plain())
        assertEquals("-1 234,50 €", fr.formatNumber(-1234.5, 164, format).plain().replace(" -", "-"))
        assertEquals("- €", fr.formatNumber(0.0, 164, format).plain())
    }

    @Test
    fun `two sections and conditions`() {
        assertEquals("(12)", fr.formatNumber(-12.0, 164, "0;(0)"))
        assertEquals("12", fr.formatNumber(12.0, 164, "0;(0)"))
        assertEquals("grand", fr.formatNumber(500.0, 164, "[>100]\"grand\";\"petit\""))
        assertEquals("petit", fr.formatNumber(5.0, 164, "[>100]\"grand\";\"petit\""))
        assertEquals("", fr.formatNumber(0.0, 164, "0;-0;;@"))
        assertEquals("5,00", fr.formatNumber(5.0, 164, "[Red]0.00;[Blue]-0.00"))
    }

    @Test
    fun `general percent and built-in dates`() {
        assertEquals("1234,5", fr.formatNumber(1234.5, 0, "General"))
        assertEquals("12,50%", fr.formatNumber(0.125, 10, "0.00%"))
        // Built-in format 14 follows the locale: day first in France.
        assertEquals("13/12/2026", fr.formatNumber(46_369.0, 14, "m/d/yy"))
        assertEquals("dd/mm/yyyy", CellFormatter.excelShortDate(Locale.FRANCE))
    }

    @Test
    fun `plain numbers for editing`() {
        assertEquals("0,1", fr.plainNumber(0.1))
        assertEquals("1234567890123", fr.plainNumber(1_234_567_890_123.0))
        assertEquals("-3", fr.plainNumber(-3.0))
        assertEquals("0", fr.plainNumber(-0.0))
    }
}

class TsvTest {
    @Test
    fun `parses quoted fields`() {
        val rows = Tsv.parse("a\tb\n\"x\ty\"\t\"l1\nl2\"\n\"he said \"\"hi\"\"\"\t\n")
        assertEquals(listOf(listOf("a", "b"), listOf("x\ty", "l1\nl2"), listOf("he said \"hi\"", "")), rows)
    }

    @Test
    fun `quotes only when needed`() {
        assertEquals("plain", Tsv.quote("plain"))
        assertEquals("\"a\tb\"", Tsv.quote("a\tb"))
    }
}

class ColorResolverTest {
    @Test
    fun `tint lightens and darkens`() {
        assertEquals(0xFFFFFF, ColorResolver.applyTint(0x000000, 1.0))
        val grey = ColorResolver.applyTint(0xFFFFFF, -0.5)
        assertTrue((grey and 0xFF) in 127..128 && grey == (grey and 0xFF) * 0x010101, "grey ${grey.toString(16)}")
        assertEquals(0x4472C4, ColorResolver.applyTint(0x4472C4, 0.0))
    }

    @Test
    fun `argb bytes`() {
        assertEquals(0x123456, ColorResolver.rgbOf(byteArrayOf(0xFF.toByte(), 0x12, 0x34, 0x56)))
        assertEquals(0x123456, ColorResolver.rgbOf(byteArrayOf(0x12, 0x34, 0x56)))
    }
}
