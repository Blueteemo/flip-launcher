package com.flipos.launcher.ui

import kotlin.math.PI
import kotlin.math.sin

/** Decorative mini-player indicator, not an audio visualizer.
 *  Match KeyPod's baseline, full excursion and three evenly phased columns.
 */
internal object PlaybackMeterMotion {
    const val FRAME_INTERVAL_MS = 33L
    const val REST_MS = 0L
    const val PERIOD_MS = 898L // KeyPod: 7 radians/second, approximately 0.9 s.
    const val BASELINE = 7f
    const val REST_HEIGHT = 4.2f
    const val MIN_HEIGHT = 2.8f
    const val MAX_HEIGHT = 14f
    private const val RAMP_MS = 132L

    fun height(elapsedMs: Long, column: Int): Float {
        if (elapsedMs <= REST_MS) return REST_HEIGHT
        // Keep phase precise after hours of uptime. All three have the same
        // frequency; phase offsets produce a coherent moving rhythm.
        val phase = 2.0 * PI * ((elapsedMs % PERIOD_MS).toDouble() / PERIOD_MS + column / 3.0)
        val target = MIN_HEIGHT + (MAX_HEIGHT - MIN_HEIGHT) * ((1.0 + sin(phase)) / 2.0)
        // Briefly grow from the static icon on resume, without a jump.
        val ramp = (elapsedMs.toFloat() / RAMP_MS).coerceIn(0f, 1f)
        return (REST_HEIGHT + (target - REST_HEIGHT) * ramp).toFloat()
            .coerceIn(MIN_HEIGHT, MAX_HEIGHT)
    }

    fun shouldAnimate(active: Boolean, compact: Boolean, visible: Boolean, playing: Boolean): Boolean =
        active && compact && visible && playing
}
