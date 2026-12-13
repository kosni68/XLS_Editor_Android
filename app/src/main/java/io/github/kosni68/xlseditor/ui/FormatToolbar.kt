package io.github.kosni68.xlseditor.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kosni68.xlseditor.R
import io.github.kosni68.xlseditor.core.CellStyleView
import io.github.kosni68.xlseditor.core.ExcelPalette
import io.github.kosni68.xlseditor.core.HAlign
import io.github.kosni68.xlseditor.core.NumberFormats
import io.github.kosni68.xlseditor.core.PaletteColor
import io.github.kosni68.xlseditor.core.StylePatch
import io.github.kosni68.xlseditor.editor.Selection

/** Actions of the bottom toolbar that are not style patches. */
interface ToolbarActions {
    fun copy()
    fun cut()
    fun paste()
    fun clearContents()
    fun applyStyle(patch: StylePatch)
    fun insertRows(below: Boolean)
    fun deleteRows()
    fun insertColumns(right: Boolean)
    fun deleteColumns()
}

private enum class ColorTarget { FILL, FONT }

@Composable
fun FormatToolbar(
    style: CellStyleView,
    selection: Selection,
    actions: ToolbarActions,
    modifier: Modifier = Modifier,
) {
    var colorTarget by rememberSaveable { mutableStateOf<ColorTarget?>(null) }
    var formatMenu by remember { mutableStateOf(false) }
    var structureMenu by remember { mutableStateOf(false) }

    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolButton(R.drawable.ic_content_copy, R.string.copy, actions::copy)
            ToolButton(R.drawable.ic_content_cut, R.string.cut, actions::cut)
            ToolButton(R.drawable.ic_content_paste, R.string.paste, actions::paste)
            GroupDivider()
            ToggleTool(R.drawable.ic_format_bold, R.string.bold, style.bold) { actions.applyStyle(StylePatch.Bold(it)) }
            ToggleTool(R.drawable.ic_format_italic, R.string.italic, style.italic) { actions.applyStyle(StylePatch.Italic(it)) }
            ToggleTool(R.drawable.ic_format_underlined, R.string.underline, style.underline) { actions.applyStyle(StylePatch.Underline(it)) }
            ToggleTool(R.drawable.ic_format_strikethrough, R.string.strikeout, style.strikeout) { actions.applyStyle(StylePatch.Strikeout(it)) }
            GroupDivider()
            ColorTool(R.drawable.ic_format_color_fill, R.string.fill_color, style.fillColor?.let(::Color)) { colorTarget = ColorTarget.FILL }
            ColorTool(R.drawable.ic_format_color_text, R.string.font_color, style.fontColor?.let(::Color) ?: Color.Black) { colorTarget = ColorTarget.FONT }
            GroupDivider()
            ToggleTool(R.drawable.ic_format_align_left, R.string.align_left, style.hAlign == HAlign.LEFT) {
                actions.applyStyle(StylePatch.Align(if (it) HAlign.LEFT else HAlign.GENERAL))
            }
            ToggleTool(R.drawable.ic_format_align_center, R.string.align_center, style.hAlign == HAlign.CENTER) {
                actions.applyStyle(StylePatch.Align(if (it) HAlign.CENTER else HAlign.GENERAL))
            }
            ToggleTool(R.drawable.ic_format_align_right, R.string.align_right, style.hAlign == HAlign.RIGHT) {
                actions.applyStyle(StylePatch.Align(if (it) HAlign.RIGHT else HAlign.GENERAL))
            }
            ToggleTool(R.drawable.ic_wrap_text, R.string.wrap_text, style.wrap) { actions.applyStyle(StylePatch.Wrap(it)) }
            GroupDivider()
            Box {
                val label = stringResource(R.string.number_format)
                TextButton(onClick = { formatMenu = true }, modifier = Modifier.semantics { contentDescription = label }) {
                    Text("123", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                NumberFormatMenu(formatMenu, style.numberFormat, onDismiss = { formatMenu = false }) {
                    formatMenu = false
                    actions.applyStyle(StylePatch.NumberFormat(it))
                }
            }
            ToolButton(R.drawable.ic_format_clear, R.string.clear_format) { actions.applyStyle(StylePatch.Clear) }
            GroupDivider()
            Box {
                ToolButton(R.drawable.ic_table, R.string.rows_columns) { structureMenu = true }
                StructureMenu(structureMenu, selection, actions, onDismiss = { structureMenu = false })
            }
            ToolButton(R.drawable.ic_backspace, R.string.clear_contents, actions::clearContents)
        }
    }

    colorTarget?.let { target ->
        ColorDialog(
            title = stringResource(if (target == ColorTarget.FILL) R.string.color_dialog_fill else R.string.color_dialog_font),
            noneLabel = stringResource(if (target == ColorTarget.FILL) R.string.no_fill else R.string.automatic_color),
            current = if (target == ColorTarget.FILL) style.fillColor else style.fontColor,
            onPick = { color ->
                colorTarget = null
                actions.applyStyle(if (target == ColorTarget.FILL) StylePatch.Fill(color) else StylePatch.FontColor(color))
            },
            onDismiss = { colorTarget = null },
        )
    }
}

@Composable
private fun GroupDivider() {
    VerticalDivider(Modifier.height(24.dp).padding(horizontal = 4.dp))
}

@Composable
private fun ToolButton(@DrawableRes icon: Int, @StringRes label: Int, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(painterResource(icon), stringResource(label))
    }
}

@Composable
private fun ToggleTool(@DrawableRes icon: Int, @StringRes label: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    IconToggleButton(
        checked = checked,
        onCheckedChange = onChange,
        colors = IconButtonDefaults.iconToggleButtonColors(
            checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Icon(painterResource(icon), stringResource(label))
    }
}

@Composable
private fun ColorTool(@DrawableRes icon: Int, @StringRes label: Int, color: Color?, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), stringResource(label), modifier = Modifier.offset(y = (-2).dp))
            Box(
                Modifier
                    .offset(y = 11.dp)
                    .size(width = 18.dp, height = 4.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(color ?: Color.Transparent)
                    .border(0.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(1.dp)),
            )
        }
    }
}

private val NUMBER_FORMATS = listOf(
    NumberFormats.GENERAL to R.string.format_general,
    NumberFormats.NUMBER to R.string.format_number,
    NumberFormats.INTEGER to R.string.format_integer,
    NumberFormats.PERCENT to R.string.format_percent,
    NumberFormats.PERCENT_INTEGER to R.string.format_percent_integer,
    NumberFormats.EURO to R.string.format_euro,
    NumberFormats.DATE to R.string.format_date,
    NumberFormats.DATE_TIME to R.string.format_date_time,
    NumberFormats.TIME to R.string.format_time,
    NumberFormats.TEXT to R.string.format_text,
)

@Composable
private fun NumberFormatMenu(expanded: Boolean, current: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        NUMBER_FORMATS.forEach { (format, label) ->
            DropdownMenuItem(
                text = { Text(stringResource(label)) },
                onClick = { onPick(format) },
                trailingIcon = if (format.equals(current, ignoreCase = true)) {
                    { Icon(painterResource(R.drawable.ic_check), null) }
                } else {
                    null
                },
            )
        }
    }
}

@Composable
private fun StructureMenu(expanded: Boolean, selection: Selection, actions: ToolbarActions, onDismiss: () -> Unit) {
    val rowsAllowed = selection.mode == Selection.Mode.CELLS || selection.mode == Selection.Mode.ROWS
    val columnsAllowed = selection.mode == Selection.Mode.CELLS || selection.mode == Selection.Mode.COLUMNS
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (rowsAllowed) {
            val n = selection.rowCount
            MenuEntry(pluralStringResource(R.plurals.insert_rows_above, n, n)) { onDismiss(); actions.insertRows(below = false) }
            MenuEntry(pluralStringResource(R.plurals.insert_rows_below, n, n)) { onDismiss(); actions.insertRows(below = true) }
            MenuEntry(pluralStringResource(R.plurals.delete_rows, n, n)) { onDismiss(); actions.deleteRows() }
        }
        if (rowsAllowed && columnsAllowed) HorizontalDivider()
        if (columnsAllowed) {
            val n = selection.colCount
            MenuEntry(pluralStringResource(R.plurals.insert_columns_left, n, n)) { onDismiss(); actions.insertColumns(right = false) }
            MenuEntry(pluralStringResource(R.plurals.insert_columns_right, n, n)) { onDismiss(); actions.insertColumns(right = true) }
            MenuEntry(pluralStringResource(R.plurals.delete_columns, n, n)) { onDismiss(); actions.deleteColumns() }
        }
    }
}

@Composable
private fun MenuEntry(text: String, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(text) }, onClick = onClick)
}

@Composable
fun ColorDialog(title: String, noneLabel: String, current: Int?, onPick: (PaletteColor?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onPick(null) }) { Text(noneLabel) }
                ExcelPalette.PICKER.chunked(5).forEach { line ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        line.forEach { color -> Swatch(color, selected = current == color.argb) { onPick(color) } }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Swatch(color: PaletteColor, selected: Boolean, onClick: () -> Unit) {
    val fill = Color(color.argb)
    val hex = "#%06X".format(color.rgb and 0xFFFFFF)
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(fill)
            .border(if (selected) 3.dp else 1.dp, MaterialTheme.colorScheme.outline, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = hex },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                painterResource(R.drawable.ic_check),
                contentDescription = null,
                tint = if (fill.luminance() > 0.5f) Color.Black else Color.White,
                modifier = Modifier.width(20.dp),
            )
        }
    }
}
