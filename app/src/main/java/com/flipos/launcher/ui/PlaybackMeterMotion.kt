package com.flipos.launcher.ui

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos

/**
 * Small, intentionally decorative playback indicator. No PCM, visualizer
 * permission, media-session polling, or synthesized audio is involved.
 */
internal object PlaybackMeterMotion {
    const val FRAME_INTERVAL_MS = 33L
    const val REST_MS = 0L

    // Independent, gentle curves in the original 44px drawing coordinate
    // space. Different periods keep the three bars from marching in lockstep.
    private val periods = longArrayOf(900L, 1100L, 1300L)
    private val lower = floatArrayOf(7f, 7f, 7f)
    private val upper = floatArrayOf(12f, 14f, 12f)
    private val rest = floatArrayOf(7f, 14f, 10f)
    private val phases = DoubleArray(3) { column ->
        val mid = (upper[column] + lower[column]) / 2.0
        val amplitude = (upper[column] - lower[column]) / 2.0
        // Start each animation at its exact resting height; right bar starts
        // partway through a rising cycle, the others at opposite extremes.
        -acos(((rest[column] - mid) / amplitude).coerceIn(-1.0, 1.0))
    }

    fun periodMillis(column: Int): Long = periods[column]

    fun height(elapsedMs: Long, column: Int): Float {
        val period = periods[column]
        val elapsed = elapsedMs.coerceAtLeast(0L) % period
        if (elapsed == 0L) return rest[column]
        val mid = (upper[column] + lower[column]) / 2f
        val amplitude = (upper[column] - lower[column]) / 2f
        return (mid + amplitude * cos(2.0 * PI * elapsed / period + phases[column]))
            .toFloat().coerceIn(lower[column], upper[column])
    }

    fun shouldAnimate(active: Boolean, compact: Boolean, visible: Boolean, playing: Boolean): Boolean =
        active && compact && visible && playing
}
