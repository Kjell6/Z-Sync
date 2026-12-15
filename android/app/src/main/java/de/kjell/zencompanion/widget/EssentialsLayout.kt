package de.kjell.zencompanion.widget

/**
 * How the widgets lay out essentials (iOS `EssentialsGrid`). Rows fill the
 * width like the app's essentials grid: a short last row stretches its tiles.
 */
internal object EssentialsLayout {
    /** [count] items in rows of [columns], the last one shorter. */
    fun chunk(count: Int, columns: Int): List<Int> {
        if (count <= 0 || columns <= 0) return emptyList()
        val rows = mutableListOf<Int>()
        var left = count
        while (left > 0) {
            rows += minOf(columns, left)
            left -= columns
        }
        return rows
    }

    /** The app's own rule: 1–4 in one row, 5–6 in three columns, then four. */
    fun appColumns(count: Int): Int = when {
        count <= 4 -> maxOf(count, 1)
        count <= 6 -> 3
        else -> 4
    }

    /**
     * The small widget: the column count whose rows fill the most height,
     * tiles never taller than wide. A tie goes to more columns.
     */
    fun fillingRows(count: Int, width: Float, height: Float, gap: Float): List<Int> {
        if (count <= 0) return emptyList()
        var bestColumns = 1
        var bestUsed = -1f
        for (columns in 1..minOf(4, count)) {
            val rows = (count + columns - 1) / columns
            val tileWidth = (width - gap * (columns - 1)) / columns
            val tileHeight = minOf((height - gap * (rows - 1)) / rows, tileWidth)
            val used = rows * tileHeight + (rows - 1) * gap
            if (used >= bestUsed - 0.5f) {
                bestColumns = columns
                bestUsed = used
            }
        }
        return chunk(count, bestColumns)
    }
}
