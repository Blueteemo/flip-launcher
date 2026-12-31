package com.flipos.launcher.ui

/**
 * Small, intentionally decorative playback indicator. No PCM, visualizer
 * permission, media-session polling, or synthesized audio is involved.
 */
internal object PlaybackMeterMotion {
    const val INTERVAL_MS = 120L
    const val REST = 0

    // Gentle staggered motion around the original 7 / 14 / 10 pixel icon.
    // A small precomputed loop avoids allocations in each onDraw.
    private val frames = arrayOf(
        intArrayOf(7, 14, 10),
        intArrayOf(9, 12, 7),
        intArrayOf(12, 9, 8),
        intArrayOf(14, 7, 11),
        intArrayOf(11, 9, 14),
        intArrayOf(8, 12, 12),
    )

    fun next(phase: Int): Int = (phase + 1) % frames.size

    fun height(phase: Int, column: Int): Float = frames[phase][column].toFloat()

    fun shouldAnimate(active: Boolean, compact: Boolean, visible: Boolean, playing: Boolean): Boolean =
        active && compact && visible && playing
}
