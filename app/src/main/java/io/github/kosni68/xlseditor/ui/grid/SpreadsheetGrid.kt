package io.github.kosni68.xlseditor.ui.grid

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.VectorConverter
import io.github.kosni68.xlseditor.core.CellKind
import io.github.kosni68.xlseditor.core.CellPos
import io.github.kosni68.xlseditor.core.CellRange
import io.github.kosni68.xlseditor.core.CellStyleView
import io.github.kosni68.xlseditor.core.HAlign
import io.github.kosni68.xlseditor.core.SheetSnapshot
import io.github.kosni68.xlseditor.core.VAlign
import io.github.kosni68.xlseditor.core.columnName
import io.github.kosni68.xlseditor.editor.Selection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** What a touch landed on. */
sealed interface GridHit {
    data class Cell(val row: Int, val col: Int) : GridHit
    data class ColumnHeader(val col: Int) : GridHit
    data class RowHeader(val row: Int) : GridHit
    data object Corner : GridHit
}

@Immutable
data class GridColors(
    val headerBackground: Color,
    val headerText: Color,
    val headerLine: Color,
    val headerSelected: Color,
    val headerSelectedText: Color,
    val headerFullySelected: Color,
    val headerFullySelectedText: Color,
    val selection: Color,
    val selectionFill: Color,
    val searchHighlight: Color,
)

@Composable
fun gridColors(): GridColors {
    val scheme = MaterialTheme.colorScheme
    return remember(scheme) {
        GridColors(
            headerBackground = scheme.surfaceContainer,
            headerText = scheme.onSurfaceVariant,
            headerLine = scheme.outlineVariant,
            headerSelected = scheme.secondaryContainer,
            headerSelectedText = scheme.onSecondaryContainer,
            headerFullySelected = scheme.primary,
            headerFullySelectedText = scheme.onPrimary,
            selection = SELECTION_GREEN,
            selectionFill = SELECTION_GREEN.copy(alpha = 0.14f),
            searchHighlight = Color(0x66FFD54F),
        )
    }
}

/**
 * The sheet itself: draws only the visible cells of [sheet] on a canvas, so the size of
 * the sheet does not matter, and turns touches into scrolling, zooming and selection.
 */
@Composable
fun SpreadsheetGrid(
    sheet: SheetSnapshot,
    selection: Selection,
    state: GridState,
    onTap: (GridHit) -> Unit,
    onDoubleTap: (GridHit) -> Unit,
    onLongPress: (GridHit) -> Unit,
    onDragTo: (CellPos) -> Unit,
    modifier: Modifier = Modifier,
    highlight: CellPos? = null,
) {
    val textMeasurer = rememberTextMeasurer(cacheSize = 512)
    val colors = gridColors()
    val headerStyle = MaterialTheme.typography.labelMedium.copy(color = colors.headerText)
    val scope = rememberCoroutineScope()
    val decay = rememberSplineBasedDecay<Offset>()
    val haptics = LocalHapticFeedback.current
    val callbacks = rememberUpdatedState(GridCallbacks(onTap, onDoubleTap, onLongPress, onDragTo))
    val selectionState = rememberUpdatedState(selection)

    Canvas(
        modifier
            .clipToBounds()
            .pointerInput(state) { gridGestures(state, selectionState, callbacks, scope, decay, haptics) },
    ) {
        GridPainter(this, sheet, selection, state, textMeasurer, colors, headerStyle, highlight).draw()
    }
}

private class GridCallbacks(
    val onTap: (GridHit) -> Unit,
    val onDoubleTap: (GridHit) -> Unit,
    val onLongPress: (GridHit) -> Unit,
    val onDragTo: (CellPos) -> Unit,
)

private val SELECTION_GREEN = Color(0xFF1E8E4E)
private val GRID_LINE = Color(0xFFDADCE0)
private val SHEET_BACKGROUND = Color.White
private val DEFAULT_TEXT = Color(0xFF000000)
private val UNIT_DENSITY = Density(1f, 1f)

/** Sheet units of padding between a cell border and its text. */
private const val CELL_PADDING = 3.0

/** Columns scanned on each side for text that overflows into the visible area. */
private const val OVERFLOW_LOOKAROUND = 12
private const val MAX_DRAWN_CHARS = 2_000

// ---- Drawing --------------------------------------------------------------------------------

private class GridPainter(
    private val scope: DrawScope,
    private val sheet: SheetSnapshot,
    private val selection: Selection,
    private val state: GridState,
    private val measurer: TextMeasurer,
    private val colors: GridColors,
    private val headerStyle: TextStyle,
    private val highlight: CellPos?,
) {
    private val columns = sheet.columns
    private val rows = sheet.rows
    private val density = scope.density
    private val zoom = state.zoom
    private val scale = density * zoom
    private val scrollX = state.scrollX
    private val scrollY = state.scrollY
    private val size: Size = scope.size

    private val headerHeight = with(scope) { 24.dp.toPx() }
    private val headerWidth: Float
    private val firstRow: Int
    private val lastRow: Int
    private val firstCol: Int
    private val lastCol: Int
    private val visibleMerged: List<CellRange>

    init {
        firstRow = rows.indexAt(scrollY)
        lastRow = rows.indexAt(scrollY + (size.height - headerHeight) / scale)
        val digits = maxOf(3, (lastRow + 1).toString().length)
        val digitWidth = measurer.measure("0", headerStyle).size.width
        headerWidth = digits * digitWidth + with(scope) { 14.dp.toPx() }
        firstCol = columns.indexAt(scrollX)
        lastCol = columns.indexAt(scrollX + (size.width - headerWidth) / scale)
        state.updateLayout(columns, rows, density, size.width, size.height, headerWidth, headerHeight)
        val visible = CellRange(firstRow, firstCol, lastRow, lastCol)
        visibleMerged = sheet.merged.filter { it.intersects(visible) }
    }

    private fun x(col: Int): Float = headerWidth + ((columns.start(col) - scrollX) * scale).toFloat()
    private fun y(row: Int): Float = headerHeight + ((rows.start(row) - scrollY) * scale).toFloat()
    private fun xEnd(col: Int): Float = headerWidth + ((columns.end(col) - scrollX) * scale).toFloat()
    private fun yEnd(row: Int): Float = headerHeight + ((rows.end(row) - scrollY) * scale).toFloat()
    private fun rect(range: CellRange) = Rect(x(range.firstCol), y(range.firstRow), xEnd(range.lastCol), yEnd(range.lastRow))

    fun draw() = with(scope) {
        clipRect(headerWidth, headerHeight, size.width, size.height) {
            drawRect(SHEET_BACKGROUND)
            drawGridLines()
            drawFills()
            drawMerged()
            drawBorders()
            drawTexts()
            highlight?.let { drawHighlight(it) }
            drawSelection()
        }
        drawHeaders()
    }

    private fun mergedAt(row: Int, col: Int): CellRange? = visibleMerged.firstOrNull { it.contains(row, col) }

    private fun DrawScope.drawGridLines() {
        val bottom = minOf(size.height, yEnd(lastRow))
        val right = minOf(size.width, xEnd(lastCol))
        for (c in firstCol..lastCol) {
            val px = xEnd(c)
            drawLine(GRID_LINE, Offset(px, headerHeight), Offset(px, bottom), strokeWidth = 1f)
        }
        for (r in firstRow..lastRow) {
            val py = yEnd(r)
            drawLine(GRID_LINE, Offset(headerWidth, py), Offset(right, py), strokeWidth = 1f)
        }
    }

    private fun DrawScope.drawFills() {
        for (r in firstRow..lastRow) {
            if (rows.size(r) <= 0.0) continue
            for (c in firstCol..lastCol) {
                val cell = sheet.cell(r, c) ?: continue
                val fill = sheet.style(cell.styleIndex).fillColor ?: continue
                if (mergedAt(r, c) != null) continue
                drawRect(Color(fill), Offset(x(c), y(r)), Size(xEnd(c) - x(c), yEnd(r) - y(r)))
            }
        }
    }

    private fun DrawScope.drawMerged() {
        for (region in visibleMerged) {
            val bounds = rect(region)
            val fill = sheet.styleAt(region.firstRow, region.firstCol).fillColor
            drawRect(if (fill != null) Color(fill) else SHEET_BACKGROUND, bounds.topLeft, bounds.size)
            if (fill == null) drawRect(GRID_LINE, bounds.topLeft, bounds.size, style = Stroke(1f))
        }
    }

    private fun DrawScope.drawBorders() {
        val unit = maxOf(1f, scale * 0.75f)
        for (r in firstRow..lastRow) {
            for (c in firstCol..lastCol) {
                val cell = sheet.cell(r, c) ?: continue
                val style = sheet.style(cell.styleIndex)
                if (style.borderLeft == null && style.borderTop == null && style.borderRight == null && style.borderBottom == null) continue
                val area = mergedAt(r, c)?.let { rect(it) } ?: Rect(x(c), y(r), xEnd(c), yEnd(r))
                style.borderLeft?.let { drawLine(Color(it.argb), area.topLeft, area.bottomLeft, it.weight * unit) }
                style.borderTop?.let { drawLine(Color(it.argb), area.topLeft, area.topRight, it.weight * unit) }
                style.borderRight?.let { drawLine(Color(it.argb), area.topRight, area.bottomRight, it.weight * unit) }
                style.borderBottom?.let { drawLine(Color(it.argb), area.bottomLeft, area.bottomRight, it.weight * unit) }
            }
        }
    }

    private fun DrawScope.drawTexts() {
        val from = maxOf(0, firstCol - OVERFLOW_LOOKAROUND)
        val to = minOf(sheet.maxColumns - 1, lastCol + OVERFLOW_LOOKAROUND)
        for (r in firstRow..lastRow) {
            if (rows.size(r) <= 0.0) continue
            for (c in from..to) {
                val cell = sheet.cell(r, c) ?: continue
                if (cell.text.isEmpty()) continue
                val merged = mergedAt(r, c)
                if (merged != null && (merged.firstRow != r || merged.firstCol != c)) continue
                if (c !in firstCol..lastCol && merged == null && cell.kind != CellKind.TEXT) continue
                drawCellText(r, c, cell.text, cell.kind, sheet.style(cell.styleIndex), merged)
            }
        }
        // Merged regions whose top-left cell is above or left of the view.
        for (region in visibleMerged) {
            if (region.firstRow >= firstRow && region.firstCol >= from) continue
            val cell = sheet.cell(region.firstRow, region.firstCol) ?: continue
            if (cell.text.isEmpty()) continue
            drawCellText(region.firstRow, region.firstCol, cell.text, cell.kind, sheet.style(cell.styleIndex), region)
        }
    }

    private fun DrawScope.drawCellText(row: Int, col: Int, rawText: String, kind: CellKind, style: CellStyleView, merged: CellRange?) {
        val fontPx = style.fontSizePt * 96f / 72f * density
        if (fontPx * zoom < 3f) return
        val area = merged?.let { rect(it) } ?: Rect(x(col), y(row), xEnd(col), yEnd(row))
        if (area.width <= 0f || area.height <= 0f) return
        val padding = (CELL_PADDING * scale).toFloat()
        val wrap = style.wrap
        val text = rawText.take(MAX_DRAWN_CHARS).let { if (wrap) it else it.replace('\n', ' ').replace('\r', ' ') }
        val textStyle = TextStyle(
            color = style.fontColor?.let { Color(it) } ?: DEFAULT_TEXT,
            fontSize = fontPx.sp,
            fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Normal,
            fontStyle = if (style.italic) FontStyle.Italic else FontStyle.Normal,
            textDecoration = when {
                style.underline && style.strikeout -> TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
                style.underline -> TextDecoration.Underline
                style.strikeout -> TextDecoration.LineThrough
                else -> null
            },
        )
        val layout: TextLayoutResult = if (wrap) {
            val width = ((area.width - 2 * padding) / zoom).toInt().coerceAtLeast(1)
            measurer.measure(text, textStyle, TextOverflow.Clip, softWrap = true, constraints = Constraints(maxWidth = width), density = UNIT_DENSITY)
        } else {
            measurer.measure(text, textStyle, TextOverflow.Clip, softWrap = false, maxLines = 1, density = UNIT_DENSITY)
        }
        val textWidth = layout.size.width * zoom
        val textHeight = layout.size.height * zoom
        val align = when (style.hAlign) {
            HAlign.GENERAL -> when (kind) {
                CellKind.NUMBER -> HAlign.RIGHT
                CellKind.BOOLEAN, CellKind.ERROR -> HAlign.CENTER
                else -> HAlign.LEFT
            }
            else -> style.hAlign
        }
        val left = when (align) {
            HAlign.RIGHT -> area.right - padding - textWidth
            HAlign.CENTER -> area.left + (area.width - textWidth) / 2f
            else -> area.left + padding
        }
        val top = when (style.vAlign) {
            VAlign.TOP -> area.top + padding / 2f
            VAlign.CENTER -> area.top + (area.height - textHeight) / 2f
            VAlign.BOTTOM -> area.bottom - padding / 2f - textHeight
        }
        var clipLeft = area.left
        var clipRight = area.right
        // Text spills over empty neighbours, as in Excel; numbers stay in their cell.
        if (!wrap && merged == null && kind == CellKind.TEXT) {
            if (left + textWidth > clipRight && align != HAlign.RIGHT) clipRight = spillRight(row, col, left + textWidth)
            if (left < clipLeft && align != HAlign.LEFT) clipLeft = spillLeft(row, col, left)
        }
        if (clipRight < headerWidth || clipLeft > size.width) return
        clipRect(clipLeft, area.top, clipRight, area.bottom) {
            withTransform({
                translate(left, top)
                scale(zoom, zoom, Offset.Zero)
            }) {
                drawText(layout)
            }
        }
    }

    private fun isFree(row: Int, col: Int): Boolean =
        sheet.cell(row, col)?.text.isNullOrEmpty() && sheet.merged.none { it.contains(row, col) }

    private fun spillRight(row: Int, col: Int, needed: Float): Float {
        var right = xEnd(col)
        var c = col + 1
        while (right < needed && c < sheet.maxColumns && c <= lastCol + OVERFLOW_LOOKAROUND && isFree(row, c)) {
            right = xEnd(c)
            c++
        }
        return right
    }

    private fun spillLeft(row: Int, col: Int, needed: Float): Float {
        var left = x(col)
        var c = col - 1
        while (left > needed && c >= 0 && c >= firstCol - OVERFLOW_LOOKAROUND && isFree(row, c)) {
            left = x(c)
            c--
        }
        return left
    }

    private fun DrawScope.drawHighlight(pos: CellPos) {
        val area = rect(mergedAt(pos.row, pos.col) ?: CellRange.cell(pos.row, pos.col))
        drawRect(colors.searchHighlight, area.topLeft, area.size)
    }

    private fun DrawScope.drawSelection() {
        val range = selection.range
        val bounds = rect(range)
        val activeRange = mergedAt(selection.active.row, selection.active.col)
            ?: sheet.mergedAt(selection.active.row, selection.active.col)
            ?: CellRange.cell(selection.active.row, selection.active.col)
        val active = rect(activeRange)
        if (!range.isSingleCell && range != activeRange) {
            val path = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(bounds.clampTo(size))
                addRect(active.clampTo(size))
            }
            drawPath(path, colors.selectionFill)
        }
        val stroke = with(scope) { 2.dp.toPx() }
        drawRect(colors.selection, bounds.topLeft, bounds.size, style = Stroke(stroke))
        if (selection.mode == Selection.Mode.CELLS) {
            val radius = with(scope) { 5.dp.toPx() }
            drawCircle(SHEET_BACKGROUND, radius + stroke / 2f, bounds.bottomRight)
            drawCircle(colors.selection, radius, bounds.bottomRight)
        }
    }

    private fun Rect.clampTo(size: Size): Rect {
        // Huge selections (whole columns) would overflow float paths: keep them near the view.
        val margin = 100f
        return Rect(
            left.coerceIn(-margin, size.width + margin),
            top.coerceIn(-margin, size.height + margin),
            right.coerceIn(-margin, size.width + margin),
            bottom.coerceIn(-margin, size.height + margin),
        )
    }

    private fun DrawScope.drawHeaders() {
        val range = selection.range
        val wholeColumns = selection.mode == Selection.Mode.COLUMNS || selection.mode == Selection.Mode.ALL
        val wholeRows = selection.mode == Selection.Mode.ROWS || selection.mode == Selection.Mode.ALL

        // Column letters.
        clipRect(headerWidth, 0f, size.width, headerHeight) {
            drawRect(colors.headerBackground)
            for (c in firstCol..lastCol) {
                val left = x(c)
                val right = xEnd(c)
                if (right - left <= 0f) continue
                val selected = c in range.firstCol..range.lastCol
                if (selected) {
                    drawRect(
                        if (wholeColumns) colors.headerFullySelected else colors.headerSelected,
                        Offset(left, 0f),
                        Size(right - left, headerHeight),
                    )
                }
                drawLine(colors.headerLine, Offset(right, 0f), Offset(right, headerHeight), 1f)
                if (right - left > 12f) {
                    val color = when {
                        selected && wholeColumns -> colors.headerFullySelectedText
                        selected -> colors.headerSelectedText
                        else -> colors.headerText
                    }
                    val label = measurer.measure(columnName(c), headerStyle.copy(color = color))
                    clipRect(left, 0f, right, headerHeight) {
                        drawText(label, topLeft = Offset((left + right - label.size.width) / 2f, (headerHeight - label.size.height) / 2f))
                    }
                }
            }
            drawLine(colors.headerLine, Offset(headerWidth, headerHeight - 0.5f), Offset(size.width, headerHeight - 0.5f), 1f)
        }

        // Row numbers.
        clipRect(0f, headerHeight, headerWidth, size.height) {
            drawRect(colors.headerBackground)
            for (r in firstRow..lastRow) {
                val top = y(r)
                val bottom = yEnd(r)
                if (bottom - top <= 0f) continue
                val selected = r in range.firstRow..range.lastRow
                if (selected) {
                    drawRect(
                        if (wholeRows) colors.headerFullySelected else colors.headerSelected,
                        Offset(0f, top),
                        Size(headerWidth, bottom - top),
                    )
                }
                drawLine(colors.headerLine, Offset(0f, bottom), Offset(headerWidth, bottom), 1f)
                if (bottom - top > 8f) {
                    val color = when {
                        selected && wholeRows -> colors.headerFullySelectedText
                        selected -> colors.headerSelectedText
                        else -> colors.headerText
                    }
                    val label = measurer.measure((r + 1).toString(), headerStyle.copy(color = color))
                    clipRect(0f, top, headerWidth, bottom) {
                        drawText(label, topLeft = Offset((headerWidth - label.size.width) / 2f, (top + bottom - label.size.height) / 2f))
                    }
                }
            }
            drawLine(colors.headerLine, Offset(headerWidth - 0.5f, headerHeight), Offset(headerWidth - 0.5f, size.height), 1f)
        }

        // Corner: selects everything.
        drawRect(
            if (selection.mode == Selection.Mode.ALL) colors.headerFullySelected else colors.headerBackground,
            Offset.Zero,
            Size(headerWidth, headerHeight),
        )
        val inset = with(scope) { 6.dp.toPx() }
        val corner = Path().apply {
            moveTo(headerWidth - inset, inset)
            lineTo(headerWidth - inset, headerHeight - inset)
            lineTo(headerWidth - inset - (headerHeight - 2 * inset), headerHeight - inset)
            close()
        }
        drawPath(corner, colors.headerLine)
        drawLine(colors.headerLine, Offset(0f, headerHeight - 0.5f), Offset(headerWidth, headerHeight - 0.5f), 1f)
        drawLine(colors.headerLine, Offset(headerWidth - 0.5f, 0f), Offset(headerWidth - 0.5f, headerHeight), 1f)
    }
}

// ---- Touch ----------------------------------------------------------------------------------

private enum class DragMode { PENDING, PAN, ZOOM, SELECT }

private fun GridState.hitTest(position: Offset): GridHit {
    val cols = columns
    val rws = rows
    if (cols == null || rws == null) return GridHit.Corner
    val inColumnHeader = position.y < headerHeight
    val inRowHeader = position.x < headerWidth
    val col = cols.indexAt(scrollX + (position.x - headerWidth) / scale)
    val row = rws.indexAt(scrollY + (position.y - headerHeight) / scale)
    return when {
        inColumnHeader && inRowHeader -> GridHit.Corner
        inColumnHeader -> GridHit.ColumnHeader(col)
        inRowHeader -> GridHit.RowHeader(row)
        else -> GridHit.Cell(row, col)
    }
}

private fun GridState.cellAt(position: Offset): CellPos {
    val cols = columns
    val rws = rows
    if (cols == null || rws == null) return CellPos(0, 0)
    val x = maxOf(position.x, headerWidth)
    val y = maxOf(position.y, headerHeight)
    return CellPos(
        rws.indexAt(scrollY + (y - headerHeight) / scale),
        cols.indexAt(scrollX + (x - headerWidth) / scale),
    )
}

/** Whether [position] is on the handle at the bottom-right corner of the selection. */
private fun GridState.onHandle(position: Offset, selection: Selection, touchRadius: Float): Boolean {
    if (selection.mode != Selection.Mode.CELLS) return false
    val cols = columns ?: return false
    val rws = rows ?: return false
    val hx = headerWidth + ((cols.end(selection.range.lastCol) - scrollX) * scale).toFloat()
    val hy = headerHeight + ((rws.end(selection.range.lastRow) - scrollY) * scale).toFloat()
    return (position - Offset(hx, hy)).getDistance() <= touchRadius
}

private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.gridGestures(
    state: GridState,
    selection: State<Selection>,
    callbacks: State<GridCallbacks>,
    scope: CoroutineScope,
    decay: DecayAnimationSpec<Offset>,
    haptics: HapticFeedback,
) {
    var fling: Job? = null
    var lastTapHit: GridHit? = null
    var lastTapTime = 0L
    val handleRadius = 24.dp.toPx()
    val edge = 32.dp.toPx()
    val edgeStep = 12.dp.toPx()

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        fling?.cancel()
        val startHit = state.hitTest(down.position)
        // Dragging the handle extends the selection; a simple tap there still selects a cell.
        val onHandle = startHit is GridHit.Cell && state.onHandle(down.position, selection.value, handleRadius)
        var mode = DragMode.PENDING
        val velocity = VelocityTracker()
        velocity.addPosition(down.uptimeMillis, down.position)
        var travelled = Offset.Zero
        var pointer = down.id

        while (true) {
            val event = if (mode == DragMode.PENDING) {
                val elapsed = (currentEvent.changes.firstOrNull()?.uptimeMillis ?: down.uptimeMillis) - down.uptimeMillis
                val remaining = (viewConfiguration.longPressTimeoutMillis - elapsed).coerceAtLeast(1L)
                withTimeoutOrNull(remaining) { awaitPointerEvent() }
            } else {
                awaitPointerEvent()
            }
            if (event == null) {
                // Long press: start a selection from here (not on the corner).
                if (startHit == GridHit.Corner) {
                    mode = DragMode.PAN
                } else {
                    mode = DragMode.SELECT
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    if (!onHandle) callbacks.value.onLongPress(startHit)
                }
                continue
            }
            val pressed = event.changes.filter { it.pressed }
            if (pressed.isEmpty()) {
                val up = event.changes.firstOrNull()
                when (mode) {
                    DragMode.PENDING -> {
                        val now = up?.uptimeMillis ?: down.uptimeMillis
                        if (lastTapHit == startHit && now - lastTapTime < viewConfiguration.doubleTapTimeoutMillis) {
                            lastTapHit = null
                            callbacks.value.onDoubleTap(startHit)
                        } else {
                            lastTapHit = startHit
                            lastTapTime = now
                            callbacks.value.onTap(startHit)
                        }
                    }
                    DragMode.PAN -> {
                        val v = velocity.calculateVelocity()
                        fling = scope.launch {
                            var last = Offset.Zero
                            AnimationState(Offset.VectorConverter, Offset.Zero, Offset(v.x, v.y)).animateDecay(decay) {
                                val delta = value - last
                                last = value
                                state.scrollByPx(-delta.x, -delta.y)
                            }
                        }
                    }
                    else -> Unit
                }
                event.changes.forEach { it.consume() }
                break
            }
            if (pressed.size >= 2 && mode != DragMode.SELECT) {
                mode = DragMode.ZOOM
                val zoom = event.calculateZoom()
                val pan = event.calculatePan()
                val centroid = event.calculateCentroid(useCurrent = true)
                if (zoom != 1f) state.zoomBy(zoom, centroid.x - state.headerWidth, centroid.y - state.headerHeight)
                state.scrollByPx(-pan.x, -pan.y)
                event.changes.forEach { it.consume() }
                continue
            }
            val change = pressed.firstOrNull { it.id == pointer } ?: pressed.first().also {
                pointer = it.id
                velocity.resetTracking()
            }
            val delta = change.positionChange()
            when (mode) {
                DragMode.PENDING -> {
                    travelled += delta
                    if (travelled.getDistance() > viewConfiguration.touchSlop) mode = if (onHandle) DragMode.SELECT else DragMode.PAN
                }
                DragMode.PAN, DragMode.ZOOM -> {
                    if (mode == DragMode.ZOOM) {
                        mode = DragMode.PAN
                        velocity.resetTracking()
                    }
                    state.scrollByPx(-delta.x, -delta.y)
                    velocity.addPosition(change.uptimeMillis, change.position)
                }
                DragMode.SELECT -> {
                    val p = change.position
                    val dx = when {
                        p.x > size.width - edge -> edgeStep
                        p.x < state.headerWidth + edge / 2 && state.scrollX > 0.0 -> -edgeStep
                        else -> 0f
                    }
                    val dy = when {
                        p.y > size.height - edge -> edgeStep
                        p.y < state.headerHeight + edge / 2 && state.scrollY > 0.0 -> -edgeStep
                        else -> 0f
                    }
                    if (dx != 0f || dy != 0f) state.scrollByPx(dx, dy)
                    callbacks.value.onDragTo(state.cellAt(p))
                }
            }
            change.consume()
        }
    }
}
