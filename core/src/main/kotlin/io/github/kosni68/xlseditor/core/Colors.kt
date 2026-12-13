package io.github.kosni68.xlseditor.core

import org.apache.poi.hssf.record.PaletteRecord
import org.apache.poi.hssf.usermodel.HSSFWorkbook
import org.apache.poi.ss.usermodel.Workbook
import org.apache.poi.xssf.model.ThemesTable
import org.apache.poi.xssf.usermodel.CustomIndexedColorMap
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTColor
import kotlin.math.max
import kotlin.math.min

/** Colour offered in the colour pickers: palette index (for .xls) and RGB (for .xlsx). */
data class PaletteColor(val index: Short, val rgb: Int) {
    val argb: Int get() = OPAQUE or rgb
}

/** Default Excel 97-2003 palette, without java.awt (absent on Android). */
object ExcelPalette {
    private val DEFAULT = intArrayOf(
        0x000000, 0xFFFFFF, 0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0xFF00FF, 0x00FFFF, // 0-7
        0x000000, 0xFFFFFF, 0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0xFF00FF, 0x00FFFF, // 8-15
        0x800000, 0x008000, 0x000080, 0x808000, 0x800080, 0x008080, 0xC0C0C0, 0x808080, // 16-23
        0x9999FF, 0x993366, 0xFFFFCC, 0xCCFFFF, 0x660066, 0xFF8080, 0x0066CC, 0xCCCCFF, // 24-31
        0x000080, 0xFF00FF, 0xFFFF00, 0x00FFFF, 0x800080, 0x800000, 0x008080, 0x0000FF, // 32-39
        0x00CCFF, 0xCCFFFF, 0xCCFFCC, 0xFFFF99, 0x99CCFF, 0xFF99CC, 0xCC99FF, 0xFFCC99, // 40-47
        0x3366FF, 0x33CCCC, 0x99CC00, 0xFFCC00, 0xFF9900, 0xFF6600, 0x666699, 0x969696, // 48-55
        0x003366, 0x339966, 0x003300, 0x333300, 0x993300, 0x993366, 0x333399, 0x333333, // 56-63
    )

    /** RGB of a palette index, or null for the automatic and system colours. */
    fun rgb(index: Int): Int? = DEFAULT.getOrNull(index)

    /** Colours of the pickers, taken from the palette so both formats show them exactly. */
    val PICKER: List<PaletteColor> = listOf(
        8, 63, 23, 22, 9,
        10, 53, 51, 13, 50,
        17, 21, 12, 18, 20,
        45, 47, 43, 42, 44,
    ).map { PaletteColor(it.toShort(), DEFAULT[it]) }
}

internal const val OPAQUE = 0xFF000000.toInt()

/** Resolves the colours of a workbook (palette, theme and tint) to ARGB. */
internal class ColorResolver(workbook: Workbook) {
    // Not InternalWorkbook.getCustomPalette(): it inserts a palette record when the file has
    // none, right after BOF, which breaks encrypted .xls files (FilePass must follow BOF).
    private val hssfPalette: PaletteRecord? = (workbook as? HSSFWorkbook)?.let {
        runCatching { it.internalWorkbook.findFirstRecordBySid(PaletteRecord.sid) as? PaletteRecord }.getOrNull()
    }
    private val xssf = workbook as? XSSFWorkbook
    private val theme: ThemesTable? = xssf?.let { runCatching { it.stylesSource.theme }.getOrNull() }
    private val customIndexed = xssf?.let { it.stylesSource.indexedColors as? CustomIndexedColorMap }

    /** ARGB of palette entry [index]; null for automatic colours (64 and above). */
    fun indexed(index: Int): Int? {
        if (index < 0 || index >= 64) return null
        val custom = hssfPalette?.getColor(index) ?: customIndexed?.getRGB(index)
        val rgb = if (custom != null && custom.size >= 3) rgbOf(custom) else ExcelPalette.rgb(index)
        return rgb?.let { OPAQUE or it }
    }

    /** ARGB of an OOXML colour (rgb, theme or indexed, with tint), null when automatic. */
    fun ooxml(color: CTColor?): Int? {
        if (color == null) return null
        if (color.isSetAuto && color.auto) return null
        val base = when {
            color.isSetRgb -> color.rgb?.let(::rgbOf)
            color.isSetTheme -> runCatching { theme?.getThemeColor(color.theme.toInt())?.ctColor?.rgb }
                .getOrNull()?.let(::rgbOf)
            color.isSetIndexed -> indexed(color.indexed.toInt())?.and(0xFFFFFF)
            else -> null
        } ?: return null
        val tinted = if (color.isSetTint) applyTint(base, color.tint) else base
        return OPAQUE or tinted
    }

    companion object {
        /** RGB from 3 bytes (RGB) or 4 bytes (ARGB, alpha ignored). */
        fun rgbOf(bytes: ByteArray): Int {
            val offset = if (bytes.size >= 4) bytes.size - 3 else 0
            if (bytes.size < 3) return 0
            return ((bytes[offset].toInt() and 0xFF) shl 16) or
                ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
                (bytes[offset + 2].toInt() and 0xFF)
        }

        /** Excel tint: lightens (tint > 0) or darkens (tint < 0) in HLS space. */
        fun applyTint(rgb: Int, tint: Double): Int {
            if (tint == 0.0) return rgb
            val r = ((rgb shr 16) and 0xFF) / 255.0
            val g = ((rgb shr 8) and 0xFF) / 255.0
            val b = (rgb and 0xFF) / 255.0
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            var l = (maxC + minC) / 2
            val delta = maxC - minC
            var h = 0.0
            var s = 0.0
            if (delta > 0) {
                s = if (l < 0.5) delta / (maxC + minC) else delta / (2 - maxC - minC)
                h = when (maxC) {
                    r -> ((g - b) / delta).mod(6.0)
                    g -> (b - r) / delta + 2
                    else -> (r - g) / delta + 4
                } / 6
            }
            l = if (tint < 0) l * (1 + tint) else l * (1 - tint) + tint
            l = l.coerceIn(0.0, 1.0)
            return hlsToRgb(h, l, s)
        }

        private fun hlsToRgb(h: Double, l: Double, s: Double): Int {
            if (s == 0.0) {
                val v = (l * 255).toInt().coerceIn(0, 255)
                return (v shl 16) or (v shl 8) or v
            }
            val q = if (l < 0.5) l * (1 + s) else l + s - l * s
            val p = 2 * l - q
            fun channel(t0: Double): Int {
                var t = t0
                if (t < 0) t += 1
                if (t > 1) t -= 1
                val v = when {
                    t < 1.0 / 6 -> p + (q - p) * 6 * t
                    t < 0.5 -> q
                    t < 2.0 / 3 -> p + (q - p) * (2.0 / 3 - t) * 6
                    else -> p
                }
                return (v * 255 + 0.5).toInt().coerceIn(0, 255)
            }
            return (channel(h + 1.0 / 3) shl 16) or (channel(h) shl 8) or channel(h - 1.0 / 3)
        }
    }
}
