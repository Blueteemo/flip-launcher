package com.flipos.launcher.util

/** The same existing size preference drives both drawer view modes. */
internal object DrawerSizing {
    data class ListSize(val iconDp: Int, val titleSp: Int)

    fun listSize(percent: Int): ListSize = when {
        percent <= 80 -> ListSize(40, 16)
        percent >= 120 -> ListSize(56, 20)
        else -> ListSize(48, 18)
    }
}
