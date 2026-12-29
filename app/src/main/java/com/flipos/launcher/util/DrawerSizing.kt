package com.flipos.launcher.util

/** The same existing size preference drives both drawer view modes. */
internal object DrawerSizing {
    data class ListSize(val iconDp: Int, val titleSp: Int)

    fun listSize(percent: Int): ListSize = when {
        percent <= 80 -> ListSize(40, 16)
        percent >= 120 -> ListSize(56, 20)
        else -> ListSize(48, 18)
    }
    /** Pixel-exact slot heights, independent of the icon size. */
    fun gridRowHeight(contentHeightPx: Int, rows: Int, row: Int): Int {
        if (contentHeightPx <= 0 || rows <= 0 || row !in 0 until rows) return 0
        val top = contentHeightPx.toLong() * row / rows
        val bottom = contentHeightPx.toLong() * (row + 1) / rows
        return (bottom - top).toInt()
    }
}
