package com.flipos.launcher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import com.flipos.launcher.R
import com.flipos.launcher.data.HomePlayback
import com.flipos.launcher.data.LauncherPrefs.PlaybackCard
import com.flipos.launcher.data.PlaybackCommand
import java.util.Locale
import kotlin.math.roundToInt

/** The approved 480px design is scaled into the measured right-hand Home column.
 * Children are real, accessible, focusable controls instead of painted fake buttons. */
internal class HomePlaybackCard @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : ViewGroup(context, attrs) {
    private val handler = Handler(Looper.getMainLooper())
    private var mode = PlaybackCard.STANDARD
    private var data: HomePlayback? = null
    private var active = false
    private var meterRunning = false
    private var meterStartedAtMs = 0L
    private var sourceArt: Bitmap? = null
    private var sizedArt: Bitmap? = null
    private val title = PlaybackTitleMarquee(context).apply {
        id = R.id.home_media_title
        setTextColor(0xFFF8F9FC.toInt())
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        includeFontPadding = false
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
    }
    private val artist = label(0xFFDADDE8.toInt()).apply { id = R.id.home_media_artist }
    private val coverShape = GradientDrawable().apply { setColor(0x4C74717A) }
    private var coverRadius = -1f
    private val cover = ImageView(context).apply {
        id = R.id.home_media_cover
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = coverShape
        clipToOutline = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val note = Glyph(context, Kind.NOTE)
    private val meter = Glyph(context, Kind.METER)
    private val progress = Progress(context).apply { id = R.id.home_media_progress }
    private val elapsed = label(0xD7D5D9E4.toInt()).apply { id = R.id.home_media_elapsed }
    private val duration = label(0xD7D5D9E4.toInt(), alignEnd = true).apply { id = R.id.home_media_duration }
    private val toggle = Glyph(context, Kind.PLAY).apply { id = R.id.home_media_toggle }
    private val previous = Glyph(context, Kind.PREVIOUS).apply { id = R.id.home_media_previous }
    private val next = Glyph(context, Kind.NEXT).apply { id = R.id.home_media_next }
    private val buttons = listOf(previous, toggle, next)
    private val childrenByBox = mutableListOf<Box>()
    private var scale = 1f
    private val painter = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val materialPath = Path()
    private var cachedMaterial: Drawable? = null
    private var materialGradient: android.graphics.Shader? = null
    private var gradientHeight = -1
    var onCommand: ((PlaybackCommand) -> Unit)? = null
    var onNavigateRail: (() -> Unit)? = null
    var onNavigateMenu: (() -> Unit)? = null
    var onFocusLost: (() -> Unit)? = null

    private val tick = object : Runnable {
        override fun run() {
            updateProgress()
            scheduleTick()
        }
    }

    private val meterTick = object : Runnable {
        override fun run() {
            if (!meterRunning || !shouldAnimateMeter()) {
                stopMeter()
                return
            }
            // Uptime, not accumulated callbacks: missed frames do not speed
            // up or slow down the decorative rhythm.
            meter.meterElapsedMs = SystemClock.uptimeMillis() - meterStartedAtMs
            handler.postDelayed(this, PlaybackMeterMotion.FRAME_INTERVAL_MS)
        }
    }

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
        visibility = GONE
        for (child in listOf(title, artist, cover, note, meter, progress, elapsed, duration, toggle, previous, next)) {
            addView(child, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        previous.contentDescription = context.getString(R.string.playback_card_previous)
        next.contentDescription = context.getString(R.string.playback_card_next)
        previous.setOnClickListener { if (active) onCommand?.invoke(PlaybackCommand.PREVIOUS) }
        toggle.setOnClickListener { if (active) onCommand?.invoke(PlaybackCommand.TOGGLE) }
        next.setOnClickListener { if (active) onCommand?.invoke(PlaybackCommand.NEXT) }
        buttons.forEach { button ->
            button.setOnKeyListener { _, key, event ->
                if (key !in listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) return@setOnKeyListener false
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener true
                val available = buttons.filter { it.visibility == VISIBLE && it.isEnabled }
                val index = available.indexOf(button)
                when (key) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> available.getOrNull(index - 1)?.requestFocus() ?: onNavigateRail?.invoke()
                    KeyEvent.KEYCODE_DPAD_RIGHT -> available.getOrNull(index + 1)?.requestFocus()
                    KeyEvent.KEYCODE_DPAD_DOWN -> onNavigateMenu?.invoke()
                    // No control above the card; keep current focus on Up.
                }
                true
            }
        }
    }

    fun requestControlsFocus(): Boolean = visibility == VISIBLE &&
        (listOf(toggle, previous, next).firstOrNull { it.visibility == VISIBLE && it.isEnabled }?.requestFocus() == true)

    fun setMode(value: PlaybackCard) {
        if (mode != value || (layoutParams as? ConstraintLayout.LayoutParams)?.marginStart == 0) {
            mode = value
            val lp = layoutParams as? ConstraintLayout.LayoutParams
            if (lp != null) {
                val requested = (if (mode == PlaybackCard.COMPACT) 54.6f else 19.2f) * resources.displayMetrics.density
                lp.marginStart = requested.roundToInt()
                layoutParams = lp
            }
        }
        if (mode == PlaybackCard.OFF) bind(null)
        else {
            applyVisibility()
            requestLayout()
            refreshMaterial()
            refreshMeterMotion()
            title.setMotionEnabled(active && visibility == VISIBLE)
        }
    }

    fun start() {
        active = true
        scheduleTick()
        refreshMeterMotion()
        title.setMotionEnabled(visibility == VISIBLE)
    }

    fun stop() {
        active = false
        handler.removeCallbacks(tick)
        stopMeter()
        title.setMotionEnabled(false)
    }

    private fun shouldAnimateMeter(): Boolean = PlaybackMeterMotion.shouldAnimate(
        active, mode == PlaybackCard.COMPACT,
        isAttachedToWindow && isShown && windowVisibility == VISIBLE && meter.visibility == VISIBLE,
        data?.playing == true,
    )

    private fun refreshMeterMotion() {
        if (!shouldAnimateMeter()) {
            stopMeter()
        } else if (!meterRunning) {
            meterRunning = true
            meterStartedAtMs = SystemClock.uptimeMillis()
            handler.postDelayed(meterTick, PlaybackMeterMotion.FRAME_INTERVAL_MS)
        }
    }

    private fun stopMeter() {
        meterRunning = false
        handler.removeCallbacks(meterTick)
        meterStartedAtMs = 0L
        meter.meterElapsedMs = PlaybackMeterMotion.REST_MS
    }

    /** Called on Home's already-existing asynchronous frost-cache update, not on each frame. */
    fun refreshMaterial() {
        cachedMaterial = if (mode == PlaybackCard.OFF || visibility != VISIBLE) null
            else WallpaperFrost.cachedCardMaterial(this)
        invalidate()
    }

    fun bind(snapshot: HomePlayback?) {
        val hadFocus = hasFocus()
        data = if (mode == PlaybackCard.OFF) null else snapshot
        val actual = data
        visibility = if (actual == null) GONE else VISIBLE
        if (actual == null) {
            setArtwork(null)
            cachedMaterial = null
            if (hadFocus) onFocusLost?.invoke()
        } else {
            title.updateTitle(actual.title)
            setLabel(artist, actual.artist.ifBlank { context.getString(R.string.playback_card_unknown_artist) })
            setArtwork(actual.art)
            toggle.kind = if (actual.playing) Kind.PAUSE else Kind.PLAY
            toggle.contentDescription = context.getString(if (actual.playing) R.string.playback_card_pause else R.string.playback_card_play)
            buttonEnabled(toggle, actual.canToggle)
            buttonEnabled(previous, actual.canPrevious)
            buttonEnabled(next, actual.canNext)
            applyVisibility()
            if (hadFocus && !hasFocus() && !requestControlsFocus()) onFocusLost?.invoke()
            if (cachedMaterial == null) refreshMaterial()
        }
        updateProgress()
        scheduleTick()
        refreshMeterMotion()
        title.setMotionEnabled(active && visibility == VISIBLE)
    }

    private fun label(color: Int, bold: Boolean = false, alignEnd: Boolean = false) = TextView(context).apply {
        setTextColor(color)
        typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        includeFontPadding = false
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = (if (alignEnd) Gravity.END else Gravity.START) or Gravity.CENTER_VERTICAL
        isFocusable = false
    }

    private fun setLabel(view: TextView, value: String) {
        if (view.text.toString() != value) view.text = value
    }

    private fun buttonEnabled(button: Glyph, enabled: Boolean) {
        button.isEnabled = enabled
        button.isFocusable = enabled
        button.isClickable = enabled
        button.alpha = if (enabled) 1f else .32f
    }

    private fun setArtwork(bitmap: Bitmap?) {
        if (bitmap === sourceArt) return
        sourceArt = bitmap
        sizedArt = bitmap?.takeUnless { it.isRecycled }?.let {
            // Never decode external art URIs. Keep at most one tiny scaled copy.
            val ratio = (128f / maxOf(it.width, it.height)).coerceAtMost(1f)
            runCatching {
                if (ratio < 1f) Bitmap.createScaledBitmap(it, (it.width * ratio).roundToInt().coerceAtLeast(1),
                    (it.height * ratio).roundToInt().coerceAtLeast(1), true) else it
            }.getOrNull()
        }
        cover.setImageBitmap(sizedArt)
    }

    private fun applyVisibility() {
        val compact = mode == PlaybackCard.COMPACT
        val full = mode == PlaybackCard.FULL
        cover.visibility = if (!compact) VISIBLE else GONE
        note.visibility = if (!compact && sizedArt == null) VISIBLE else GONE
        meter.visibility = if (compact) VISIBLE else GONE
        progress.visibility = if (!compact) VISIBLE else GONE
        elapsed.visibility = if (full) VISIBLE else GONE
        duration.visibility = if (full) VISIBLE else GONE
        previous.visibility = if (full) VISIBLE else GONE
        next.visibility = if (full) VISIBLE else GONE
    }

    private fun scheduleTick() {
        handler.removeCallbacks(tick)
        if (active && mode != PlaybackCard.COMPACT && data?.let { it.playing && it.speed != 0f && it.positionMs >= 0 } == true)
            handler.postDelayed(tick, 1000L)
    }

    private fun updateProgress() {
        val current = data ?: return
        if (mode == PlaybackCard.COMPACT) return
        val pos = current.currentPosition()
        progress.fraction = if (pos >= 0 && current.durationMs > 0) (pos.toDouble() / current.durationMs).toFloat().coerceIn(0f, 1f) else 0f
        if (mode == PlaybackCard.FULL) {
            setLabel(elapsed, formatTime(pos))
            setLabel(duration, formatTime(current.durationMs.takeIf { it > 0 } ?: -1))
        }
    }

    private fun formatTime(ms: Long): String {
        if (ms < 0) return "–:––"
        val seconds = ms / 1000
        return if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
            else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
    }

    private data class Box(val view: View, val x: Float, val y: Float, val w: Float, val h: Float, val textSize: Float? = null)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val compact = mode == PlaybackCard.COMPACT
        val full = mode == PlaybackCard.FULL
        val baseWidth = if (compact) 280f else 326f
        val baseHeight = if (compact) 60f else if (full) 131f else 89f
        scale = width / baseWidth
        setMeasuredDimension(width, resolveSize((baseHeight * scale).roundToInt(), heightMeasureSpec))
        childrenByBox.clear()
        fun box(view: View, x: Float, y: Float, w: Float, h: Float, sp: Float? = null) {
            if (view.visibility == GONE) return
            childrenByBox.add(Box(view, x, y, w, h, sp))
            if (view is TextView && sp != null) {
                val px = sp * scale * resources.configuration.fontScale.coerceIn(.85f, 1.15f)
                if (view.textSize != px) view.setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
            }
            view.measure(MeasureSpec.makeMeasureSpec((w * scale).roundToInt(), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec((h * scale).roundToInt(), MeasureSpec.EXACTLY))
        }
        if (compact) {
            box(meter, 10f, 15f, 24f, 30f)
            box(title, 40f, 8f, 175f, 24f, 21f)
            box(artist, 40f, 36f, 175f, 18f, 15f)
            box(toggle, 219f, 8f, 44f, 44f)
        } else if (full) {
            box(cover, 13f, 12f, 64f, 64f)
            box(note, 13f, 12f, 64f, 64f)
            box(title, 90f, 10f, 221f, 25f, 21f)
            box(artist, 90f, 34f, 221f, 19f, 16f)
            box(progress, 90f, 65f, 221f, 2.5f)
            box(elapsed, 90f, 70f, 100f, 16f, 13f)
            box(duration, 211f, 70f, 100f, 16f, 13f)
            box(previous, 49f, 84f, 44f, 44f)
            box(toggle, 141f, 84f, 44f, 44f)
            box(next, 233f, 84f, 44f, 44f)
        } else {
            box(cover, 13f, 13f, 63f, 63f)
            box(note, 13f, 13f, 63f, 63f)
            box(title, 88f, 10f, 164f, 25f, 21f)
            box(artist, 88f, 34f, 164f, 19f, 16f)
            box(progress, 88f, 70f, 164f, 2.5f)
            box(toggle, 265f, 22f, 44f, 44f)
        }
        val radius = 9f * scale
        if (coverRadius != radius) {
            coverRadius = radius
            coverShape.cornerRadius = radius
            cover.invalidateOutline()
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (box in childrenByBox) {
            val x = (box.x * scale).roundToInt()
            val y = (box.y * scale).roundToInt()
            box.view.layout(x, y, x + box.view.measuredWidth, y + box.view.measuredHeight)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (data == null) return
        val radius = (if (mode == PlaybackCard.COMPACT) 15 else if (mode == PlaybackCard.FULL) 18 else 17) * scale
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        materialPath.reset()
        materialPath.addRoundRect(rect, radius, radius, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(materialPath)
        // Existing cached wallpaper frost when available; readable translucent fallback otherwise.
        cachedMaterial?.let {
            it.setBounds(0, 0, width, height)
            it.draw(canvas)
        } ?: run {
            painter.color = 0xD22B282F.toInt()
            canvas.drawRoundRect(rect, radius, radius, painter)
        }
        if (gradientHeight != height) {
            gradientHeight = height
            materialGradient = android.graphics.LinearGradient(0f, 0f, 0f, height.toFloat().coerceAtLeast(1f),
                intArrayOf(0x0CFFFFFF, 0x00000000), null, android.graphics.Shader.TileMode.CLAMP)
        }
        painter.shader = materialGradient
        canvas.drawRoundRect(rect, radius, radius, painter)
        painter.shader = null
        canvas.restoreToCount(save)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) refreshMeterMotion() else stopMeter()
    }

    override fun onDetachedFromWindow() {
        stop()
        data = null
        setArtwork(null)
        cachedMaterial = null
        super.onDetachedFromWindow()
    }

    private enum class Kind { PLAY, PAUSE, PREVIOUS, NEXT, METER, NOTE }

    private class Glyph(context: Context, initial: Kind) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        var kind = initial
            set(value) { if (field != value) { field = value; invalidate() } }
        var meterElapsedMs = PlaybackMeterMotion.REST_MS
            set(value) { if (field != value) { field = value; invalidate() } }

        init {
            if (initial == Kind.NOTE || initial == Kind.METER) {
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            } else {
                isFocusable = true
                isClickable = true
                // Glyph paints its own focus/pressed state. Android 8+ would
                // otherwise overlay the default rectangular focus highlight.
                if (Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            }
        }

        override fun onInitializeAccessibilityNodeInfo(info: android.view.accessibility.AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            if (kind != Kind.NOTE && kind != Kind.METER) info.className = "android.widget.Button"
        }

        override fun drawableStateChanged() {
            super.drawableStateChanged()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val save = canvas.save()
            canvas.translate(width / 2f, height / 2f)
            val factor = minOf(width / 44f, height / 44f)
            val meterScale = if (kind == Kind.METER) width / 24f else factor
            canvas.scale(meterScale, meterScale)
            if (isFocused || isPressed) {
                paint.color = if (isFocused) 0x547FBDD7 else 0x35FFFFFF
                canvas.drawRoundRect(-21f, -21f, 21f, 21f, 13f, 13f, paint)
            }
            paint.color = 0xFFF8F9FC.toInt()
            when (kind) {
                Kind.PAUSE -> {
                    canvas.drawRoundRect(-7.5f, -9f, -2.5f, 9f, 1.6f, 1.6f, paint)
                    canvas.drawRoundRect(2.5f, -9f, 7.5f, 9f, 1.6f, 1.6f, paint)
                }
                Kind.PLAY -> triangle(canvas, 1, -7f, 10f)
                Kind.PREVIOUS, Kind.NEXT -> {
                    val sign = if (kind == Kind.NEXT) 1 else -1
                    triangle(canvas, sign, -5f, 8f)
                    val a = sign * 9f; val b = sign * 12f
                    canvas.drawRoundRect(minOf(a,b), -9f, maxOf(a,b), 9f, 1.4f, 1.4f, paint)
                }
                Kind.METER -> for (i in 0..2) {
                    val h = PlaybackMeterMotion.height(meterElapsedMs, i)
                    val x = -7f + i * 5f
                    // Keep the baseline fixed. Small corner radius rather than
                    // moving capsule-shaped bars.
                    val bottom = PlaybackMeterMotion.BASELINE
                    canvas.drawRoundRect(x, bottom - h, x + 3f, bottom, .5f, .5f, paint)
                }
                Kind.NOTE -> {
                    paint.color = 0xBFFFFFFF.toInt()
                    canvas.drawOval(-8f, 3f, 0f, 9f, paint)
                    canvas.drawRoundRect(-1f, -9f, 2f, 7f, 1f, 1f, paint)
                    canvas.drawRoundRect(0f, -9f, 8f, -6f, 1f, 1f, paint)
                }
            }
            canvas.restoreToCount(save)
        }

        private fun triangle(canvas: Canvas, dir: Int, base: Float, tip: Float) {
            path.reset()
            path.moveTo(dir * tip, 0f)
            path.lineTo(dir * base, -9f)
            path.lineTo(dir * base, 9f)
            path.close()
            canvas.drawPath(path, paint)
        }
    }

    private class Progress(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        var fraction = 0f
            set(value) { if (field != value) { field = value; invalidate() } }

        override fun onDraw(canvas: Canvas) {
            val radius = height / 2f
            paint.color = 0xFF68636D.toInt()
            canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, paint)
            paint.color = 0xFFD7E5EE.toInt()
            if (fraction > 0f) canvas.drawRoundRect(0f, 0f, width * fraction, height.toFloat(), radius, radius, paint)
        }
    }
}
