package com.flipos.launcher.ui

import android.content.Context
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import kotlin.math.ceil
import kotlin.math.roundToInt

internal object PlaybackTitleMotion {
    const val START_HOLD_MS = 1800L
    const val END_HOLD_MS = 1500L
    const val FADE_OUT_MS = 160L
    const val FADE_IN_MS = 180L
    const val FRAME_MS = 33L
    const val SPEED_DP_PER_SECOND = 24f

    private fun travelMillis(overflowPx: Float, speedPxPerSecond: Float): Long =
        ceil(overflowPx * 1000f / speedPxPerSecond).toLong()

    fun cycleMillis(overflowPx: Float, speedPxPerSecond: Float): Long =
        START_HOLD_MS + travelMillis(overflowPx, speedPxPerSecond) + END_HOLD_MS + FADE_OUT_MS + FADE_IN_MS

    fun offset(elapsedMs: Long, overflowPx: Float, speedPxPerSecond: Float): Float {
        if (overflowPx <= 0f || speedPxPerSecond <= 0f) return 0f
        val travel = travelMillis(overflowPx, speedPxPerSecond)
        val phase = elapsedMs.coerceAtLeast(0L) % cycleMillis(overflowPx, speedPxPerSecond)
        // Stay at the end until fully faded. Reset invisibly, then fade in
        // at the first character; never animate two copies or shift the card.
        if (phase >= START_HOLD_MS + travel + END_HOLD_MS + FADE_OUT_MS) return 0f
        return ((phase - START_HOLD_MS).coerceIn(0L, travel) * speedPxPerSecond / 1000f)
            .coerceAtMost(overflowPx)
    }

    fun opacity(elapsedMs: Long, overflowPx: Float, speedPxPerSecond: Float): Float {
        if (overflowPx <= 0f || speedPxPerSecond <= 0f) return 1f
        val phase = elapsedMs.coerceAtLeast(0L) % cycleMillis(overflowPx, speedPxPerSecond)
        val fadeStart = START_HOLD_MS + travelMillis(overflowPx, speedPxPerSecond) + END_HOLD_MS
        val reset = fadeStart + FADE_OUT_MS
        fun eased(t: Float) = t * t * (3f - 2f * t)
        return when {
            phase < fadeStart -> 1f
            phase < reset -> 1f - eased((phase - fadeStart).toFloat() / FADE_OUT_MS)
            else -> eased((phase - reset).toFloat() / FADE_IN_MS)
        }.coerceIn(0f, 1f)
    }
}

/**
 * TextView's native Layout still shapes the full title (CJK/RTL included),
 * but only one copy is drawn. Unlike the platform Marquee, this can hold
 * precisely at each end and never append a second, ghost copy. No scrolling
 * state is exposed as focus and animation never changes layout or text.
 */
internal class PlaybackTitleMarquee(context: Context) : TextView(context) {
    private val clock = Handler(Looper.getMainLooper())
    private var enabledMotion = false
    private var runningMotion = false
    private var startMs = 0L
    private var offsetPx = 0f
    private var titleOpacity = 1f
    private val tick = object : Runnable {
        override fun run() {
            val overflow = overflow()
            if (!motionCanRun(overflow)) {
                stopMotion()
                return
            }
            val elapsed = SystemClock.uptimeMillis() - startMs
            val speed = PlaybackTitleMotion.SPEED_DP_PER_SECOND * resources.displayMetrics.density
            val next = PlaybackTitleMotion.offset(elapsed, overflow, speed)
            val opacity = PlaybackTitleMotion.opacity(elapsed, overflow, speed)
            if (offsetPx != next || titleOpacity != opacity) {
                offsetPx = next
                titleOpacity = opacity
                invalidate()
            }
            clock.postDelayed(this, PlaybackTitleMotion.FRAME_MS)
        }
    }

    init {
        setSingleLine(true)
        setHorizontallyScrolling(true)
        ellipsize = null
        isFocusable = false
        isFocusableInTouchMode = false
    }

    fun updateTitle(value: String) {
        if (text.toString() == value) return
        stopMotion()
        text = value // Layout rebuilt only when actual metadata changes.
    }

    fun setMotionEnabled(value: Boolean) {
        enabledMotion = value
        refreshMotion()
    }

    private fun overflow(): Float {
        val line = layout ?: return 0f
        if (line.lineCount == 0) return 0f
        return (line.getLineWidth(0) - (width - compoundPaddingLeft - compoundPaddingRight))
            .coerceAtLeast(0f)
    }

    private fun motionCanRun(overflow: Float) = enabledMotion && overflow > .5f &&
        isAttachedToWindow && isShown && windowVisibility == View.VISIBLE

    private fun refreshMotion() {
        if (!motionCanRun(overflow())) stopMotion()
        else if (!runningMotion) {
            runningMotion = true
            startMs = SystemClock.uptimeMillis()
            clock.postDelayed(tick, PlaybackTitleMotion.FRAME_MS)
        }
    }

    private fun stopMotion() {
        runningMotion = false
        clock.removeCallbacks(tick)
        if (offsetPx != 0f || titleOpacity != 1f) {
            offsetPx = 0f
            titleOpacity = 1f
            invalidate()
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (changed) stopMotion()
        refreshMotion()
    }

    override fun onDraw(canvas: Canvas) {
        val line = layout
        val overflow = overflow()
        if (line == null || overflow <= .5f) {
            super.onDraw(canvas)
            return
        }
        val innerWidth = width - compoundPaddingLeft - compoundPaddingRight
        val innerHeight = height - compoundPaddingTop - compoundPaddingBottom
        val left = line.getLineLeft(0)
        val right = line.getLineRight(0)
        val rtl = line.getParagraphDirection(0) < 0
        val x = if (rtl) right - innerWidth - offsetPx else left + offsetPx
        val save = canvas.save()
        canvas.clipRect(compoundPaddingLeft, compoundPaddingTop,
            width - compoundPaddingRight, height - compoundPaddingBottom)
        canvas.translate(compoundPaddingLeft - x,
            compoundPaddingTop + ((innerHeight - line.height) / 2f).coerceAtLeast(0f))
        line.paint.color = currentTextColor
        val originalAlpha = line.paint.alpha
        line.paint.alpha = (originalAlpha * titleOpacity).roundToInt().coerceIn(0, 255)
        line.draw(canvas)
        line.paint.alpha = originalAlpha
        canvas.restoreToCount(save)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE) refreshMotion() else stopMotion()
    }

    override fun onDetachedFromWindow() {
        stopMotion()
        super.onDetachedFromWindow()
    }
}
