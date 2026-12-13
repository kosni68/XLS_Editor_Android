package io.github.kosni68.xlseditor.ui.grid

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import io.github.kosni68.xlseditor.core.AxisSizes
import io.github.kosni68.xlseditor.core.CellPos

/**
 * Scroll position and zoom of the grid. Positions are in sheet units (Excel pixels
 * at 100 %); one unit is one dp at zoom 1.
 */
@Stable
class GridState {
    var scrollX by mutableDoubleStateOf(0.0)
        private set
    var scrollY by mutableDoubleStateOf(0.0)
        private set
    var zoom by mutableFloatStateOf(1f)
        private set

    // Kept up to date by the grid; plain fields, they never trigger a redraw.
    internal var density = 1f
    internal var viewportWidth = 0f
    internal var viewportHeight = 0f
    internal var headerWidth = 0f
    internal var headerHeight = 0f
    internal var columns: AxisSizes? = null
    internal var rows: AxisSizes? = null
    private var pendingReveal: CellPos? = null

    /** Screen pixels per sheet unit. */
    internal val scale: Float get() = density * zoom

    private val cellsWidth: Float get() = (viewportWidth - headerWidth).coerceAtLeast(0f)
    private val cellsHeight: Float get() = (viewportHeight - headerHeight).coerceAtLeast(0f)

    fun scrollByPx(dx: Float, dy: Float) {
        scrollTo(scrollX + dx / scale, scrollY + dy / scale)
    }

    fun scrollTo(x: Double, y: Double) {
        val maxX = ((columns?.total ?: 0.0) - cellsWidth / scale).coerceAtLeast(0.0)
        val maxY = ((rows?.total ?: 0.0) - cellsHeight / scale).coerceAtLeast(0.0)
        scrollX = x.coerceIn(0.0, maxX)
        scrollY = y.coerceIn(0.0, maxY)
    }

    /** Zooms by [factor] keeping the point at ([pivotX], [pivotY]) of the cell area still. */
    fun zoomBy(factor: Float, pivotX: Float, pivotY: Float) {
        val before = scale
        val sheetX = scrollX + pivotX / before
        val sheetY = scrollY + pivotY / before
        zoom = (zoom * factor).coerceIn(MIN_ZOOM, MAX_ZOOM)
        scrollTo(sheetX - pivotX / scale, sheetY - pivotY / scale)
    }

    fun resetZoom() {
        zoomBy(1f / zoom, 0f, 0f)
    }

    /** Scrolls as little as possible to show the cell. */
    fun reveal(row: Int, col: Int) {
        val cols = columns
        val rws = rows
        if (cols == null || rws == null || cellsWidth <= 0f || cellsHeight <= 0f) {
            pendingReveal = CellPos(row, col)
            return
        }
        pendingReveal = null
        val visibleWidth = (cellsWidth / scale).toDouble()
        val visibleHeight = (cellsHeight / scale).toDouble()
        scrollTo(
            fit(scrollX, cols.start(col.coerceIn(0, cols.count - 1)), cols.end(col.coerceIn(0, cols.count - 1)), visibleWidth),
            fit(scrollY, rws.start(row.coerceIn(0, rws.count - 1)), rws.end(row.coerceIn(0, rws.count - 1)), visibleHeight),
        )
    }

    private fun fit(current: Double, start: Double, end: Double, visible: Double): Double = when {
        start < current || end - start >= visible -> start
        end > current + visible -> end - visible
        else -> current
    }

    internal fun updateLayout(columns: AxisSizes, rows: AxisSizes, density: Float, width: Float, height: Float, headerWidth: Float, headerHeight: Float) {
        val changed = this.columns !== columns || this.rows !== rows || this.viewportWidth != width ||
            this.viewportHeight != height || this.headerWidth != headerWidth
        this.columns = columns
        this.rows = rows
        this.density = density
        this.viewportWidth = width
        this.viewportHeight = height
        this.headerWidth = headerWidth
        this.headerHeight = headerHeight
        if (!changed) return
        pendingReveal?.let { reveal(it.row, it.col) }
    }

    /** Back to the top-left corner at 100 % (another document was opened). */
    fun resetAll() {
        zoom = 1f
        reset()
    }

    /** Back to the top-left corner (another sheet was shown). */
    fun reset() {
        scrollX = 0.0
        scrollY = 0.0
        // Sizes of the previous sheet: reveal requests wait for the next layout.
        columns = null
        rows = null
    }

    companion object {
        const val MIN_ZOOM = 0.3f
        const val MAX_ZOOM = 3f
    }
}
