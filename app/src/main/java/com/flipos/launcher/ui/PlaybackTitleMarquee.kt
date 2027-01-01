package com.flipos.launcher.ui

import android.content.Context
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import kotlin.math.ceil

internal object PlaybackTitleMotion {
    const val HOLD_MS = 850L
    const val FRAME_MS = 33L
    const val SPEED_DP_PER_SECOND = 32f

    fun offset(elapsedMs: Long, overflowPx: Float, speedPxPerSecond: Float): Float {
        if (overflowPx <= 0f || speedPxPerSecond <= 0f) return 0f
        val travel = ceil(overflowPx * 1000f / speedPxPerSecond).toLong()
        val phase = elapsedMs.coerceAtLeast(0L) % (HOLD_MS * 2 + travel)
        return ((phase - HOLD_MS).coerceIn(0L, travel) * speedPxPerSecond / 1000f)
            .coerceAtMost(overflowPx)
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
    private val tick = object : Runnable {
        override fun run() {
            val overflow = overflow()
            if (!motionCanRun(overflow)) {
                stopMotion()
                return
            }
            val next = PlaybackTitleMotion.offset(SystemClock.uptimeMillis() - startMs, overflow,
                PlaybackTitleMotion.SPEED_DP_PER_SECOND * resources.displayMetrics.density)
            if (offsetPx != next) {
                offsetPx = next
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
        if (offsetPx != 0f) { offsetPx = 0f; invalidate() }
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
        line.draw(canvas)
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
