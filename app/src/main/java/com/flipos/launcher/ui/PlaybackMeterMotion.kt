package com.flipos.launcher.ui

/**
 * Small, intentionally decorative playback indicator. No PCM, visualizer
 * permission, media-session polling, or synthesized audio is involved.
 */
internal object PlaybackMeterMotion {
    const val FRAME_INTERVAL_MS = 33L
    const val PHASE_MS = 120L
    const val REST_MS = 0L

    // Keep the approved amplitudes and 720ms cadence. Render between these
    // keyframes instead of stepping to a new height every 120ms.
    private val frames = arrayOf(
        intArrayOf(7, 14, 10),
        intArrayOf(9, 12, 7),
        intArrayOf(12, 9, 8),
        intArrayOf(14, 7, 11),
        intArrayOf(11, 9, 14),
        intArrayOf(8, 12, 12),
    )
    val cycleMillis: Long get() = PHASE_MS * frames.size

    fun height(elapsedMs: Long, column: Int): Float {
        val time = elapsedMs.coerceAtLeast(0L) % cycleMillis
        val phase = (time / PHASE_MS).toInt()
        val t = (time % PHASE_MS).toFloat() / PHASE_MS.toFloat()
        // Smoothstep has zero velocity at each keyframe, so the middle of a
        // rise/fall feels light and its turning point never snaps.
        val smooth = t * t * (3f - 2f * t)
        val from = frames[phase][column]
        val to = frames[(phase + 1) % frames.size][column]
        return from + (to - from) * smooth
    }

    fun shouldAnimate(active: Boolean, compact: Boolean, visible: Boolean, playing: Boolean): Boolean =
        active && compact && visible && playing
}
