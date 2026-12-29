package com.flipos.launcher.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatTextView
import kotlin.math.abs

/** Centers the painted text rather than its reserved font metrics, without moving the touch target. */
class SoftKeyLabel @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = androidx.appcompat.R.attr.textViewStyle,
) : AppCompatTextView(context, attrs, defStyleAttr) {
    private val inkBounds = Rect()
    internal var opticalCenter: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            includeFontPadding = !value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        val label = text?.toString().orEmpty()
        if (!opticalCenter || label.isEmpty() || lineCount != 1) {
            super.onDraw(canvas)
            return
        }
        paint.getTextBounds(label, 0, label.length, inkBounds)
        if (inkBounds.isEmpty) {
            super.onDraw(canvas)
            return
        }
        val target = paddingTop + (height - paddingTop - paddingBottom) / 2f
        val inkCenter = baseline + (inkBounds.top + inkBounds.bottom) / 2f
        val limit = 4f * resources.displayMetrics.density
        val offset = (target - inkCenter).coerceIn(-limit, limit)
        if (abs(offset) < 0.25f) {
            super.onDraw(canvas)
            return
        }
        val save = canvas.save()
        canvas.translate(0f, offset)
        super.onDraw(canvas)
        canvas.restoreToCount(save)
    }
}
