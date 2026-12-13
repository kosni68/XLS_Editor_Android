package io.github.kosni68.xlseditor.core

import org.apache.poi.hssf.usermodel.HSSFWorkbook
import org.apache.poi.ss.usermodel.BorderStyle
import org.apache.poi.ss.usermodel.CellStyle
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.Font
import org.apache.poi.ss.usermodel.HorizontalAlignment
import org.apache.poi.ss.usermodel.VerticalAlignment
import org.apache.poi.ss.usermodel.Workbook
import org.apache.poi.xssf.usermodel.XSSFCellStyle
import org.apache.poi.xssf.usermodel.XSSFColor
import org.apache.poi.xssf.usermodel.XSSFFont
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTBorderPr
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTFont
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTXf
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STPatternType

/** Formatting change applied to a selection. */
sealed interface StylePatch {
    data class Bold(val on: Boolean) : StylePatch
    data class Italic(val on: Boolean) : StylePatch
    data class Underline(val on: Boolean) : StylePatch
    data class Strikeout(val on: Boolean) : StylePatch
    data class Align(val align: HAlign) : StylePatch
    data class Wrap(val on: Boolean) : StylePatch

    /** Background colour; null removes the fill. */
    data class Fill(val color: PaletteColor?) : StylePatch

    /** Text colour; null goes back to automatic (black). */
    data class FontColor(val color: PaletteColor?) : StylePatch
    data class NumberFormat(val format: String) : StylePatch

    /** Back to the workbook's default style. */
    data object Clear : StylePatch
}

/** Number formats offered in the editor (Excel codes, shown with the device locale). */
object NumberFormats {
    const val GENERAL = "General"
    const val NUMBER = "#,##0.00"
    const val INTEGER = "#,##0"
    const val PERCENT = "0.00%"
    const val PERCENT_INTEGER = "0%"
    const val EURO = "#,##0.00\\ \"€\""
    const val DATE = "dd/mm/yyyy"
    const val DATE_TIME = "dd/mm/yyyy hh:mm"
    const val TIME = "hh:mm"
    const val TEXT = "@"
}

/** Reads cell styles into [CellStyleView]s, without touching the workbook. */
internal class StyleReader(private val workbook: Workbook) {
    private val colors = ColorResolver(workbook)
    private val cache = HashMap<Int, CellStyleView>()

    fun view(index: Int): CellStyleView = cache.getOrPut(index) {
        try {
            read(workbook.getCellStyleAt(index))
        } catch (_: RuntimeException) {
            CellStyleView()
        }
    }

    private fun read(style: CellStyle): CellStyleView {
        val font = workbook.getFontAt(style.fontIndex)
        return CellStyleView(
            bold = font.bold,
            italic = font.italic,
            underline = font.underline != Font.U_NONE,
            strikeout = font.strikeout,
            fontSizePt = (font.fontHeight / 20f).takeIf { it > 0f } ?: 11f,
            fontColor = fontColor(font),
            fillColor = fill(style),
            hAlign = when (style.alignment) {
                HorizontalAlignment.LEFT, HorizontalAlignment.FILL, HorizontalAlignment.JUSTIFY,
                HorizontalAlignment.DISTRIBUTED,
                -> HAlign.LEFT
                HorizontalAlignment.CENTER, HorizontalAlignment.CENTER_SELECTION -> HAlign.CENTER
                HorizontalAlignment.RIGHT -> HAlign.RIGHT
                else -> HAlign.GENERAL
            },
            vAlign = when (style.verticalAlignment) {
                VerticalAlignment.TOP -> VAlign.TOP
                VerticalAlignment.CENTER, VerticalAlignment.JUSTIFY, VerticalAlignment.DISTRIBUTED -> VAlign.CENTER
                else -> VAlign.BOTTOM
            },
            wrap = style.wrapText,
            borderLeft = border(style.borderLeft, style.leftBorderColor),
            borderTop = border(style.borderTop, style.topBorderColor),
            borderRight = border(style.borderRight, style.rightBorderColor),
            borderBottom = border(style.borderBottom, style.bottomBorderColor),
            numberFormat = style.dataFormatString ?: NumberFormats.GENERAL,
        ).let { view -> if (style is XSSFCellStyle) withXssfBorderColors(view, style) else view }
    }

    private fun fontColor(font: Font): Int? = when (font) {
        is XSSFFont -> font.ctFont.takeIf { it.sizeOfColorArray() > 0 }?.getColorArray(0)?.let(colors::ooxml)
        else -> font.color.toInt().takeIf { it != Font.COLOR_NORMAL.toInt() }?.let(colors::indexed)
    }

    private fun fill(style: CellStyle): Int? {
        if (style is XSSFCellStyle) {
            val styles = (workbook as XSSFWorkbook).stylesSource
            val fill = runCatching { styles.getFillAt(style.coreXf.fillId.toInt()) }.getOrNull() ?: return null
            val ct = fill.ctFill
            if (!ct.isSetPatternFill) return null
            val pattern = ct.patternFill
            val type = if (pattern.isSetPatternType) pattern.patternType else null
            if (type == null || type == STPatternType.NONE || !pattern.isSetFgColor) return null
            return colors.ooxml(pattern.fgColor)
        }
        if (style.fillPattern == FillPatternType.NO_FILL) return null
        return colors.indexed(style.fillForegroundColor.toInt())
    }

    private fun border(type: BorderStyle, colorIndex: Short): BorderLine? {
        val weight = when (type) {
            BorderStyle.NONE -> return null
            BorderStyle.MEDIUM, BorderStyle.MEDIUM_DASHED, BorderStyle.MEDIUM_DASH_DOT,
            BorderStyle.MEDIUM_DASH_DOT_DOT, BorderStyle.SLANTED_DASH_DOT,
            -> 2
            BorderStyle.THICK, BorderStyle.DOUBLE -> 3
            else -> 1
        }
        val color = if (workbook is HSSFWorkbook) colors.indexed(colorIndex.toInt()) else null
        return BorderLine(weight, color ?: OPAQUE)
    }

    /** .xlsx border colours are read from the border definition itself. */
    private fun withXssfBorderColors(view: CellStyleView, style: XSSFCellStyle): CellStyleView {
        val styles = (workbook as XSSFWorkbook).stylesSource
        val ct = runCatching { styles.getBorderAt(style.coreXf.borderId.toInt()).ctBorder }.getOrNull() ?: return view
        fun recolor(line: BorderLine?, pr: CTBorderPr?): BorderLine? {
            if (line == null || pr == null || !pr.isSetColor) return line
            return line.copy(argb = colors.ooxml(pr.color) ?: line.argb)
        }
        return view.copy(
            borderLeft = recolor(view.borderLeft, ct.left),
            borderTop = recolor(view.borderTop, ct.top),
            borderRight = recolor(view.borderRight, ct.right),
            borderBottom = recolor(view.borderBottom, ct.bottom),
        )
    }
}

/**
 * Applies [StylePatch]es by deriving new styles: existing styles are never modified,
 * since other cells share them. Derived styles and fonts are reused within a session.
 */
internal class StyleEditor(private val workbook: Workbook, private val reader: StyleReader) {
    private val styleCache = HashMap<Pair<Int, StylePatch>, Int>()
    private val fontCache = HashMap<Pair<Int, StylePatch>, Int>()

    /** Index of the style [baseIndex] with [patch] applied. */
    fun derive(baseIndex: Int, patch: StylePatch): Int {
        if (patch == StylePatch.Clear) return 0
        if (isNoOp(reader.view(baseIndex), patch)) return baseIndex
        return styleCache.getOrPut(baseIndex to patch) { create(baseIndex, patch) }
    }

    private fun isNoOp(view: CellStyleView, patch: StylePatch): Boolean = when (patch) {
        is StylePatch.Bold -> view.bold == patch.on
        is StylePatch.Italic -> view.italic == patch.on
        is StylePatch.Underline -> view.underline == patch.on
        is StylePatch.Strikeout -> view.strikeout == patch.on
        is StylePatch.Align -> view.hAlign == patch.align
        is StylePatch.Wrap -> view.wrap == patch.on
        is StylePatch.NumberFormat -> view.numberFormat == patch.format
        is StylePatch.Fill -> patch.color == null && view.fillColor == null
        is StylePatch.FontColor -> patch.color == null && view.fontColor == null
        StylePatch.Clear -> false
    }

    private fun create(baseIndex: Int, patch: StylePatch): Int {
        val base = workbook.getCellStyleAt(baseIndex)
        val style = cloneStyle(base)
        when (patch) {
            is StylePatch.Bold, is StylePatch.Italic, is StylePatch.Underline, is StylePatch.Strikeout,
            is StylePatch.FontColor,
            -> style.setFont(workbook.getFontAt(deriveFont(base.fontIndex, patch)))
            is StylePatch.Align -> style.alignment = when (patch.align) {
                HAlign.LEFT -> HorizontalAlignment.LEFT
                HAlign.CENTER -> HorizontalAlignment.CENTER
                HAlign.RIGHT -> HorizontalAlignment.RIGHT
                HAlign.GENERAL -> HorizontalAlignment.GENERAL
            }
            is StylePatch.Wrap -> style.wrapText = patch.on
            is StylePatch.Fill -> setFill(style, patch.color)
            is StylePatch.NumberFormat -> style.dataFormat = workbook.createDataFormat().getFormat(patch.format)
            StylePatch.Clear -> Unit
        }
        return style.index.toInt() and 0xFFFF
    }

    private fun cloneStyle(base: CellStyle): CellStyle {
        val wb = workbook
        if (wb is XSSFWorkbook && base is XSSFCellStyle) {
            // XSSFCellStyle.cloneStyleFrom would overwrite a shared cell style record
            // (cellStyleXfs); copying the cell format record alone is enough.
            val styles = wb.stylesSource
            val xf = base.coreXf.copy() as CTXf
            val size = styles.putCellXf(xf)
            return XSSFCellStyle(size - 1, xf.xfId.toInt(), styles, styles.theme)
        }
        return wb.createCellStyle().also { it.cloneStyleFrom(base) }
    }

    private fun setFill(style: CellStyle, color: PaletteColor?) {
        if (color == null) {
            style.fillPattern = FillPatternType.NO_FILL
            return
        }
        if (style is XSSFCellStyle) {
            style.setFillForegroundColor(XSSFColor(argbBytes(color.rgb), null))
        } else {
            style.fillForegroundColor = color.index
        }
        style.fillPattern = FillPatternType.SOLID_FOREGROUND
    }

    private fun deriveFont(baseIndex: Int, patch: StylePatch): Int = fontCache.getOrPut(baseIndex to patch) {
        val base = workbook.getFontAt(baseIndex)
        if (base is XSSFFont && workbook is XSSFWorkbook) {
            val copy = XSSFFont(base.ctFont.copy() as CTFont)
            applyFontPatch(copy, patch)
            copy.registerTo(workbook.stylesSource, false).toInt()
        } else {
            val font = workbook.createFont()
            font.fontName = base.fontName
            font.fontHeight = base.fontHeight
            font.bold = base.bold
            font.italic = base.italic
            font.underline = base.underline
            font.strikeout = base.strikeout
            font.typeOffset = base.typeOffset
            font.charSet = base.charSet
            font.color = base.color
            applyFontPatch(font, patch)
            font.index
        }
    }

    private fun applyFontPatch(font: Font, patch: StylePatch) {
        when (patch) {
            is StylePatch.Bold -> font.bold = patch.on
            is StylePatch.Italic -> font.italic = patch.on
            is StylePatch.Underline -> font.underline = if (patch.on) Font.U_SINGLE else Font.U_NONE
            is StylePatch.Strikeout -> font.strikeout = patch.on
            is StylePatch.FontColor -> setFontColor(font, patch.color)
            else -> Unit
        }
    }

    private fun setFontColor(font: Font, color: PaletteColor?) {
        if (font is XSSFFont) {
            val ct = font.ctFont
            while (ct.sizeOfColorArray() > 0) ct.removeColor(0)
            if (color != null) ct.addNewColor().rgb = argbBytes(color.rgb)
        } else {
            font.color = color?.index ?: Font.COLOR_NORMAL
        }
    }

    private fun argbBytes(rgb: Int) = byteArrayOf(
        0xFF.toByte(),
        (rgb shr 16).toByte(),
        (rgb shr 8).toByte(),
        rgb.toByte(),
    )
}
