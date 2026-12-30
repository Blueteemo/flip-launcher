package com.flipos.launcher.util

internal object ControlCenterNavigation {
    enum class Direction { UP, DOWN, LEFT, RIGHT }
    data class Focus(val index: Int, val column: Int)
    /** Six tiles followed by brightness and volume; retain the lower-row column
     * across the full-width sliders so up returns to the expected tile. */
    fun move(focus: Focus, direction: Direction): Focus {
        val i = focus.index.coerceIn(0, 7)
        val col = focus.column.coerceIn(0, 2)
        val target = when (direction) {
            Direction.LEFT -> if (i < 6 && i % 3 > 0) i - 1 else i
            Direction.RIGHT -> if (i < 6 && i % 3 < 2) i + 1 else i
            Direction.UP -> when (i) { in 3..5 -> i - 3; 6 -> 3 + col; 7 -> 6; else -> i }
            Direction.DOWN -> when (i) { in 0..2 -> i + 3; in 3..5 -> 6; 6 -> 7; else -> i }
        }
        return Focus(target, if (target < 6) target % 3 else col)
    }
}
