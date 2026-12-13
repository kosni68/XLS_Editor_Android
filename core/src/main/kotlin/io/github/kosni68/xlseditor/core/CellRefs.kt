package io.github.kosni68.xlseditor.core

/** Zero-based coordinates of a cell. */
data class CellPos(val row: Int, val col: Int) {
    override fun toString(): String = a1(row, col)
}

/** Packs zero-based coordinates in one map key. */
fun cellKey(row: Int, col: Int): Long = (row.toLong() shl 32) or (col.toLong() and 0xFFFF_FFFFL)

fun keyRow(key: Long): Int = (key ushr 32).toInt()

fun keyCol(key: Long): Int = key.toInt()

/** Column letters as in Excel: 0 is A, 25 is Z, 26 is AA. */
fun columnName(col: Int): String {
    require(col >= 0) { "negative column $col" }
    val letters = StringBuilder()
    var n = col + 1
    while (n > 0) {
        val rem = (n - 1) % 26
        letters.append('A' + rem)
        n = (n - 1) / 26
    }
    return letters.reverse().toString()
}

/** A1 reference of zero-based coordinates. */
fun a1(row: Int, col: Int): String = columnName(col) + (row + 1)

/** Parses an A1 reference ("B12", "$B$12"); null when the text is not one. */
fun parseA1(text: String): CellPos? {
    val match = A1_PATTERN.matchEntire(text.trim().uppercase()) ?: return null
    var col = 0
    for (c in match.groupValues[1]) col = col * 26 + (c - 'A' + 1)
    val row = match.groupValues[2].toIntOrNull() ?: return null
    if (row < 1 || col < 1) return null
    return CellPos(row - 1, col - 1)
}

private val A1_PATTERN = Regex("""\$?([A-Z]{1,3})\$?([0-9]{1,7})""")

/** Inclusive rectangle of cells, zero-based. */
data class CellRange(val firstRow: Int, val firstCol: Int, val lastRow: Int, val lastCol: Int) {
    init {
        require(firstRow in 0..lastRow && firstCol in 0..lastCol) { "invalid range $firstRow,$firstCol:$lastRow,$lastCol" }
    }

    val rowCount: Int get() = lastRow - firstRow + 1
    val colCount: Int get() = lastCol - firstCol + 1
    val cellCount: Long get() = rowCount.toLong() * colCount
    val isSingleCell: Boolean get() = firstRow == lastRow && firstCol == lastCol
    val topLeft: CellPos get() = CellPos(firstRow, firstCol)

    fun contains(row: Int, col: Int): Boolean = row in firstRow..lastRow && col in firstCol..lastCol

    fun intersects(other: CellRange): Boolean =
        firstRow <= other.lastRow && other.firstRow <= lastRow && firstCol <= other.lastCol && other.firstCol <= lastCol

    fun intersect(other: CellRange): CellRange? =
        if (!intersects(other)) {
            null
        } else {
            CellRange(
                maxOf(firstRow, other.firstRow),
                maxOf(firstCol, other.firstCol),
                minOf(lastRow, other.lastRow),
                minOf(lastCol, other.lastCol),
            )
        }

    /** Smallest range holding both. */
    fun union(other: CellRange): CellRange = CellRange(
        minOf(firstRow, other.firstRow),
        minOf(firstCol, other.firstCol),
        maxOf(lastRow, other.lastRow),
        maxOf(lastCol, other.lastCol),
    )

    override fun toString(): String =
        if (isSingleCell) a1(firstRow, firstCol) else a1(firstRow, firstCol) + ":" + a1(lastRow, lastCol)

    companion object {
        fun cell(row: Int, col: Int) = CellRange(row, col, row, col)

        /** Range between two corners given in any order. */
        fun between(row1: Int, col1: Int, row2: Int, col2: Int) =
            CellRange(minOf(row1, row2), minOf(col1, col2), maxOf(row1, row2), maxOf(col1, col2))
    }
}
