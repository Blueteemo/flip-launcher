package com.flipos.launcher.activities

import android.Manifest
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw
import com.flipos.launcher.ui.F21SoftKeyVisuals
import com.flipos.launcher.R
import com.flipos.launcher.data.LauncherPrefs
import com.flipos.launcher.ui.DrawerMotion
import com.flipos.launcher.ui.SoftKeyBar
import com.flipos.launcher.ui.WallpaperFrost
import com.flipos.launcher.util.ControlCenterNavigation
import com.flipos.launcher.util.F21HomeKeys
import com.flipos.launcher.util.BackgroundLoader
import com.flipos.launcher.util.accentColor
import kotlin.math.roundToInt

/** Lightweight, keypad-first control panel. Only public Android APIs are used;
 * restricted system toggles delegate to Android settings/panels. */
class ControlCenterActivity : AppCompatActivity() {
    private lateinit var screen: ControlCenterScreen
    private val cameraGrant = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (::screen.isInitialized) screen.onCameraGrant(granted)
    }
    private val btGrant = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (::screen.isInitialized) screen.onBluetoothGrant()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        screen = ControlCenterScreen(this, null, { cameraGrant.launch(it) }, { btGrant.launch(it) }) {
            finishLegacy()
        }
        setContentView(screen.create(savedInstanceState))
    }
    private fun finishLegacy() {
        super.finish()
        val prefs = LauncherPrefs(this)
        if (!prefs.isAnimationsEnabled() || F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile()))
            overridePendingTransition(0, 0)
    }
    override fun onResume() { super.onResume(); screen.resume() }
    override fun onPause() { screen.pause(); super.onPause() }
    override fun onDestroy() { screen.destroy(); super.onDestroy() }
    override fun finish() { if (::screen.isInitialized) screen.close() else super.finish() }
    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean =
        (::screen.isInitialized && screen.closing) || super.dispatchTouchEvent(event)
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        (::screen.isInitialized && screen.key(event)) || super.dispatchKeyEvent(event)
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        (::screen.isInitialized && screen.keyDown(keyCode, event)) || super.onKeyDown(keyCode, event)
}

internal class ControlCenterScreen(
    private val activity: AppCompatActivity,
    private val embedded: EmbeddedPanelCallbacks?,
    private val requestCamera: (String) -> Unit,
    private val requestBluetooth: (String) -> Unit,
    private val dismiss: () -> Unit,
) : ContextWrapper(activity), LauncherPanel {
    override val view: View get() = embeddedRoot ?: root
    private var embeddedRoot: FrameLayout? = null
    private var frostLayer: View? = null

    override fun applyInsets(left: Int, top: Int, right: Int) {
        // The animated frost reaches the status area but ends at the shared
        // stationary Home footer. Only actual controls receive side insets.
        root.setPadding(left, top, right, 0)
    }

    private fun animateFrost(target: Float, duration: Long) {
        frostLayer?.let { layer ->
            layer.animate().cancel()
            layer.animate().alpha(target).setDuration(duration)
                .setInterpolator(DecelerateInterpolator(1.5f)).start()
        }
    }
    private val window get() = activity.window
    private var destroyed = false
    private var dismissed = false
    private val isDestroyed get() = destroyed || activity.isDestroyed
    private val isFinishing get() = dismissed || activity.isFinishing

    private lateinit var prefs: LauncherPrefs
    private lateinit var root: LinearLayout
    private lateinit var motionContent: LinearLayout
    override var closing = false
        private set
    private lateinit var footer: SoftKeyBar
    private lateinit var brightness: Slider
    private lateinit var volume: Slider
    private val tiles = ArrayList<Tile>(6)
    private val focusViews = ArrayList<View>(8)
    private var focus = ControlCenterNavigation.Focus(0, 0)
    private var frost: WallpaperFrost.Controller? = null
    private val handler = Handler(Looper.getMainLooper())
    private var active = false
    private var cameraId: String? = null
    private var cameraChecked = false
    private var torchOn: Boolean? = null
    private val statusLoader = BackgroundLoader()
    private var stateLoading = false
    private var stateAgain = false
    private var torchRegistered = false
    private var brightnessGrantPending = false
    private val cm by lazy { getSystemService(Context.CAMERA_SERVICE) as? CameraManager }
    private val nm by lazy { getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager }
    private val audio by lazy { getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    fun onCameraGrant(granted: Boolean) {
        if (destroyed || dismissed) return
        if (granted) startTorchWatch()
        refreshStates()
    }
    fun onBluetoothGrant() {
        if (destroyed || dismissed) return
        refreshStates()
        openSettings(Settings.ACTION_BLUETOOTH_SETTINGS)
    }

    private val torchCallback by lazy { object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(id: String, enabled: Boolean) {
            if (id == cameraId) { torchOn = enabled; if (active) applyTorchState() }
        }
        override fun onTorchModeUnavailable(id: String) {
            if (id == cameraId) { torchOn = null; if (active) applyTorchState() }
        }
    }
    }
    private val ticker = object : Runnable {
        override fun run() {
            if (!active) return
            refreshStates()
            handler.postDelayed(this, 1500L)
        }
    }
    private val scale: Float by lazy { resources.displayMetrics.widthPixels.coerceAtLeast(1) / 480f }
    private fun px(v: Int) = (v * scale).roundToInt().coerceAtLeast(1)
    private val white = 0xFFF4F7FC.toInt()
    private val secondary = 0xFFCCD1DA.toInt()
    // Active state and keyboard focus are distinct: only the glyph and status
    // text indicate whether a feature is enabled; focus uses the outline.
    private val focusAccent by lazy { accentColor() }
    private val activeIconTint by lazy { ColorUtils.blendARGB(focusAccent, white, 0.28f) }
    private val activeStatusTint by lazy { ColorUtils.blendARGB(focusAccent, white, 0.36f) }

    override fun create(saved: Bundle?): View {
        val savedInstanceState = saved
        prefs = LauncherPrefs(this)
        if (embedded == null && !prefs.isAnimationsEnabled())
            activity.theme.applyStyle(R.style.ThemeOverlay_FlipLauncher_NoAnimations, true)
        // Keep the native status icons, but extend the same cached wallpaper
        // material behind them. Content still starts below the genuine inset;
        // this removes the sharp strip of unblurred wallpaper seen on F21.
        if (embedded == null) {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = window.decorView.systemUiVisibility or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            window.statusBarColor = Color.TRANSPARENT
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = false
            clipChildren = false
            clipToPadding = false
        }
        if (embedded != null) {
            root.isClickable = true
            // F21's compositor flashed white at the instant a full-screen
            // cached backdrop's Paint alpha changed to zero. Keep the drawable
            // itself immutable and animate only a separate background View.
            embeddedRoot = FrameLayout(this).apply {
                clipChildren = false
                clipToPadding = false
                val layer = View(this@ControlCenterScreen).apply {
                    isFocusable = false
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    alpha = if (prefs.isAnimationsEnabled() && savedInstanceState == null) 0f else 1f
                }
                frostLayer = layer
                // The retained Home bar has this exact same F21 height.
                // Lay out the backdrop only above it, rather than fading a
                // second layer over its already-cached wallpaper material.
                addView(layer, FrameLayout.LayoutParams(-1, -1).apply {
                    bottomMargin = F21SoftKeyVisuals.heightPx(layer, true)
                })
                addView(root, FrameLayout.LayoutParams(-1, -1))
            }
        } else ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val status = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            view.setPadding(status.left, status.top, status.right, 0)
            insets
        }
        if (embedded == null) root.post { ViewCompat.requestApplyInsets(root) }
        motionContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // Clip only the animated content plane; stationary footer/status remain outside.
            clipChildren = false
            clipToPadding = false
        }
        root.addView(motionContent, LinearLayout.LayoutParams(-1, 0, 1f))
        val heading = text(getString(R.string.control_center), 30, white).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(px(22), 0, px(18), 0)
        }
        motionContent.addView(heading, LinearLayout.LayoutParams(-1, px(56)))

        // Reference: 480 x 640 design coordinates, 18px sides, 12px row gaps,
        // 15px footer gap. Weights consume *all* available vertical space rather
        // than relying on a fixed screen height or leaving unused bottom space.
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(18), px(12), px(18), px(15))
            clipChildren = false
            clipToPadding = false
        }
        motionContent.addView(panel, LinearLayout.LayoutParams(-1, 0, 1f))
        val definitions = listOf(
            Triple(R.drawable.ic_cc_wifi, R.string.cc_wifi, ::openWifi),
            Triple(R.drawable.ic_cc_bluetooth, R.string.cc_bluetooth, ::openBluetooth),
            Triple(R.drawable.ic_cc_flashlight_on, R.string.cc_flashlight, ::toggleTorch),
            Triple(R.drawable.ic_cc_signal_cellular_alt, R.string.cc_mobile, ::openMobile),
            Triple(R.drawable.ic_cc_dark_mode, R.string.cc_dnd, ::toggleDnd),
            Triple(R.drawable.ic_cc_settings, R.string.cc_system_settings, { openSettings(Settings.ACTION_SETTINGS) }),
        )
        repeat(2) { rowIndex ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; clipChildren = false; clipToPadding = false
            }
            panel.addView(row, LinearLayout.LayoutParams(-1, 0, 129f).apply {
                if (rowIndex > 0) topMargin = px(12)
            })
            repeat(3) { column ->
                val index = rowIndex * 3 + column
                val (icon, label, action) = definitions[index]
                val tile = createTile(index, icon, label, action)
                tiles += tile
                row.addView(tile.view, LinearLayout.LayoutParams(0, -1, 1f).apply {
                    if (column > 0) marginStart = px(9)
                })
            }
        }
        brightness = createSlider(6, R.drawable.ic_cc_brightness_6, R.string.cc_brightness,
            white)
        volume = createSlider(7, R.drawable.ic_cc_volume_up, R.string.cc_media_volume,
            0xFF55A9EF.toInt())
        for (slider in listOf(brightness, volume)) {
            panel.addView(slider.view, LinearLayout.LayoutParams(-1, 0, 89f).apply { topMargin = px(12) })
        }
        footer = SoftKeyBar(this).apply {
            setWallpaperBacked()
            if (embedded != null) setRetainedHomeMaterial()
            // The common bar automatically swaps back/options for the F21.
            setLabels(getString(R.string.softkey_back), null, getString(R.string.softkey_options))
            setCenterPlainLabel(null)
            setOnLeftBackClick { close() }
            setOnRightClick { showOptions() }
        }
        // Both bars share the same fixed F21 extent, including when there
        // is no cached bitmap and when animations are disabled.
        root.addView(footer, LinearLayout.LayoutParams(-1,
            if (embedded != null) F21SoftKeyVisuals.heightPx(footer, true) else -2))
        setTile(3, R.string.cc_settings)
        setTile(5, R.string.cc_open)
        root.post { focusViews[0].requestFocus() }
        frost = WallpaperFrost.Controller(frostLayer ?: root, true, fullPanel = true)
        if (F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile()) &&
            prefs.isAnimationsEnabled() && savedInstanceState == null) {
            DrawerMotion.prepare(motionContent, DrawerMotion.PANEL_STYLE)
            if (embedded != null) motionContent.alpha = 0f
            motionContent.doOnPreDraw {
                motionContent.postOnAnimation {
                    if (!closing && active && !isDestroyed && !isFinishing) {
                        if (embedded != null) {
                            embedded.enter()
                            animateFrost(1f, DrawerMotion.DURATION_MS)
                        }
                        DrawerMotion.enter(motionContent)
                    }
                }
            }
        } else embedded?.enter()
        return view
    }

    override fun resume() {
        active = true
        brightnessGrantPending = false
        frost?.start()
        startTorchWatch()
        handler.removeCallbacks(ticker)
        ticker.run()
    }

    override fun pause() {
        active = false
        if (closing) {
            // finish has already been requested during the motion's tail.
            // Do not cancel or reset its visible closing transform in onPause.
            if (!isFinishing) finishNow()
        } else if (::motionContent.isInitialized) {
            DrawerMotion.reset(motionContent)
            if (embedded != null) {
                frostLayer?.animate()?.cancel()
                frostLayer?.alpha = 1f
                embedded.enter()
            }
        }
        handler.removeCallbacks(ticker)
        frost?.stop()
        if (torchRegistered) runCatching { cm?.unregisterTorchCallback(torchCallback) }
        torchRegistered = false
        // A cached on/off state becomes stale when the listener isn't registered.
        torchOn = null
    }

    override fun close() {
        if (closing || isFinishing) return
        if (::motionContent.isInitialized && active && motionContent.isLaidOut &&
            F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile()) && prefs.isAnimationsEnabled()) {
            closing = true
            // Stop status refreshes before the disappearing controls animate;
            // no tile/slider rebind should compete for their remaining frames.
            active = false
            handler.removeCallbacks(ticker)
            embedded?.exit()
            if (embedded != null) {
                animateFrost(0f, DrawerMotion.EXIT_MS)
                DrawerMotion.exitOverlay(motionContent, DrawerMotion.PANEL_STYLE, ::finishNow)
            } else DrawerMotion.exit(motionContent, DrawerMotion.PANEL_STYLE, ::finishNow)
        } else finishNow()
    }

    private fun finishNow() {
        if (isFinishing || isDestroyed) return
        dismissed = true
        dismiss()
    }

    override fun save(out: Bundle) = Unit

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        statusLoader.cancel()
        if (::motionContent.isInitialized) motionContent.animate().cancel()
        frostLayer?.animate()?.cancel()
    }

    private data class Tile(val view: LinearLayout, val name: TextView, val state: TextView, val icon: ImageView) {
        var stateRes: Int = 0
        var enabledVisual: Boolean = false
    }
    private data class Slider(val view: LinearLayout, val name: TextView, val value: TextView, val seek: SeekBar) {
        var tracking: Boolean = false
        var generation = 0L
        var current: SliderState? = null
        var writeFailed = false
    }

    private data class SliderState(val minimum: Int, val maximum: Int, val actual: Int) {
        val progress get() = (actual - minimum).coerceIn(0, maximum - minimum)
        val percent get() = (actual.coerceIn(0, maximum) * 100f / maximum).roundToInt()
    }

    private fun text(value: String, size: Int, color: Int): TextView = TextView(this).apply {
        text = value; setTextColor(color); gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_PX, size * scale * resources.configuration.fontScale.coerceIn(0.85f, 1.15f))
        includeFontPadding = false
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
    }

    private fun glass(selected: Boolean, radius: Int): GradientDrawable {
        val colors = intArrayOf(0x38FFFFFF, 0x12FFFFFF)
        return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors).apply {
            cornerRadius = px(radius).toFloat()
            setStroke(px(if (selected) 3 else 1), if (selected) focusAccent else 0x32FFFFFF)
        }
    }

    private fun background(radius: Int) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), glass(true, radius))
        addState(intArrayOf(), glass(false, radius))
    }

    private fun icon(resId: Int, size: Int) = ImageView(this).apply {
        setImageResource(resId)
        imageTintList = ColorStateList.valueOf(white)
        layoutParams = LinearLayout.LayoutParams(px(size), px(size))
        scaleType = ImageView.ScaleType.FIT_CENTER
    }

    private fun focusable(view: View, index: Int) {
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        if (Build.VERSION.SDK_INT >= 26) view.defaultFocusHighlightEnabled = false
        view.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) focus = ControlCenterNavigation.Focus(index,
                if (index < 6) index % 3 else focus.column)
        }
        focusViews += view
    }

    private fun createTile(index: Int, iconRes: Int, labelRes: Int, action: () -> Unit): Tile {
        val v = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = background(25)
            setPadding(px(3), px(8), px(3), px(8))
            isClickable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        val icon = icon(iconRes, 43)
        val name = text(getString(labelRes), 21, white)
        val state = text(getString(R.string.cc_unknown), 15, secondary)
        v.addView(icon, LinearLayout.LayoutParams(px(43), px(43)))
        v.addView(name, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(9) })
        v.addView(state, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(3) })
        // Keep the approved Chinese pixel geometry exactly as-is. On short
        // English viewport heights (navigation bars, increased font scale)
        // scale the icon, spacing and labels as one bounded composition so
        // the last status line cannot be cut off.
        if (resources.configuration.locales[0].language == "en") {
            val fontScale = resources.configuration.fontScale.coerceIn(.85f, 1.15f)
            fun fitLabel(view: TextView, nominal: Int, heightScale: Float, width: Int) {
                val desired = nominal * scale * fontScale * heightScale
                val widthAtDesired = view.paint.measureText(view.text.toString()) * desired / view.textSize.coerceAtLeast(1f)
                val fit = if (widthAtDesired > width) (width / widthAtDesired).coerceIn(.72f, 1f) else 1f
                val target = desired * fit
                if (kotlin.math.abs(view.textSize - target) > .25f)
                    view.setTextSize(TypedValue.COMPLEX_UNIT_PX, target)
            }
            v.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
                if (r-l == or-ol && b-t == ob-ot) return@addOnLayoutChangeListener
                val h = b-t
                if (h <= 0 || r-l <= 0) return@addOnLayoutChangeListener
                val factor = (h / (px(122) * maxOf(1f, fontScale))).coerceIn(.68f, 1f)
                fun compact(value: Int) = (px(value) * factor).roundToInt().coerceAtLeast(1)
                v.setPadding(px(3), compact(8), px(3), compact(8))
                icon.layoutParams = icon.layoutParams.apply {
                    width = compact(43)
                    height = compact(43)
                }
                name.layoutParams = (name.layoutParams as LinearLayout.LayoutParams).apply { topMargin = compact(9) }
                state.layoutParams = (state.layoutParams as LinearLayout.LayoutParams).apply { topMargin = compact(3) }
                val availableWidth = (r-l - 2*px(3)).coerceAtLeast(1)
                fitLabel(name, 21, factor, availableWidth)
                fitLabel(state, 15, factor, availableWidth)
            }
        }
        for (child in listOf(icon, name, state)) child.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        focusable(v, index)
        // Focus on DOWN, not UP. A clickable View that is focusable in touch
        // mode otherwise consumes the first tap just acquiring focus.
        // Return false so Android still handles the native click/cancel path.
        v.setOnTouchListener { view, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN && !view.isFocused) view.requestFocus()
            false
        }
        v.setOnClickListener { v.requestFocus(); action() }
        return Tile(v, name, state, icon)
    }

    private fun createSlider(index: Int, resId: Int, label: Int, tint: Int): Slider {
        val v = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
            background = background(24)
            setPadding(px(14), px(6), px(14), px(6))
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(icon(resId, 25))
        val name = text(getString(label), 20, white).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
        header.addView(name, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = px(8) })
        val value = text("—", 17, secondary)
        header.addView(value, LinearLayout.LayoutParams(-2, -2))
        v.addView(header, LinearLayout.LayoutParams(-1, 0, 1f))
        val bar = SeekBar(this).apply {
            max = if (index == 6) 255 else 1; progress = 0
            isEnabled = index == 6
            isFocusable = false; isFocusableInTouchMode = false
            // Rounded native seek track, drawn in a bounded, fixed-size layer.
            fun capsule(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = px(12).toFloat() }
            val track = capsule(0x33FFFFFF)
            val fill = ClipDrawable(capsule(tint), Gravity.START, ClipDrawable.HORIZONTAL)
            val layers = LayerDrawable(arrayOf(track, fill))
            layers.setId(0, android.R.id.background)
            layers.setId(1, android.R.id.progress)
            if (Build.VERSION.SDK_INT >= 23) {
                for (i in 0..1) {
                    layers.setLayerHeight(i, px(20))
                    layers.setLayerGravity(i, Gravity.CENTER_VERTICAL or Gravity.FILL_HORIZONTAL)
                }
            }
            progressDrawable = layers
            thumb = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(Color.WHITE); setSize(px(20), px(20))
            }
            thumbOffset = px(10)
            splitTrack = false
            setPadding(px(10), 0, px(10), 0)
            background = null
            contentDescription = getString(label)
        }
        v.addView(bar, LinearLayout.LayoutParams(-1, 0, 1f))
        focusable(v, index)
        val slider = Slider(v, name, value, bar)
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(seekBar: SeekBar) {
                v.requestFocus()
                slider.tracking = true
                slider.generation++
                slider.writeFailed = false
            }
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                if (index == 6 && !mayWriteBrightness()) return
                slider.generation++
                val actual = if (index == 6) writeBrightnessRaw(progress) else
                    writeVolumeIndex(progress + (slider.current?.minimum ?: 0))
                if (actual == null) {
                    updateSlider(slider, if (index == 6) readBrightnessState() else readVolumeState())
                    if (!slider.writeFailed) {
                        slider.writeFailed = true
                        if (index == 6) Toast.makeText(this@ControlCenterScreen, R.string.cc_brightness_unavailable, Toast.LENGTH_SHORT).show()
                        else unavailable()
                    }
                } else {
                    // Show the real readback now, but never move a thumb under
                    // the user's finger. External snapshots are stale while dragging.
                    updateSlider(slider, actual)
                }
            }
            override fun onStopTrackingTouch(seekBar: SeekBar) {
                slider.tracking = false
                slider.generation++
                updateSlider(slider, if (index == 6) readBrightnessState() else readVolumeState())
                if (index == 6 && !mayWriteBrightness()) requestBrightnessAccess()
            }
        })
        v.setOnClickListener {
            v.requestFocus()
            if (index == 6 && !mayWriteBrightness()) requestBrightnessAccess()
        }
        return slider
    }

    private fun setTile(index: Int, status: Int, on: Boolean = false) {
        val t = tiles[index]
        if (t.stateRes == status && t.enabledVisual == on) return
        t.stateRes = status; t.enabledVisual = on
        t.state.text = getString(status)
        t.state.setTextColor(if (on) activeStatusTint else secondary)
        t.icon.imageTintList = ColorStateList.valueOf(if (on) activeIconTint else white)
        // Keep the neutral glass and the existing focus drawable in place.
        // Toggling one feature must not repaint its entire card.
        t.view.contentDescription = "${t.name.text}, ${t.state.text}"
    }

    private data class SystemSnapshot(
        val wifiStatus: Int, val wifiOn: Boolean,
        val btStatus: Int, val btOn: Boolean,
        val dndStatus: Int, val dndOn: Boolean,
        val brightness: SliderState?, val volume: SliderState?,
        val cameraScanned: Boolean, val cameraId: String?,
    )

    private fun refreshStates() {
        if (!active || !::brightness.isInitialized) return
        if (stateLoading) { stateAgain = true; return }
        stateLoading = true
        val scanCamera = !cameraChecked
        val brightnessGeneration = brightness.generation
        val volumeGeneration = volume.generation
        statusLoader.load(
            produce = { runCatching { readSystemSnapshot(scanCamera) }.getOrNull() },
            consume = { snapshot ->
                stateLoading = false
                if (!active || isDestroyed) { stateAgain = false; return@load }
                if (snapshot != null) applySystemSnapshot(snapshot, brightnessGeneration, volumeGeneration)
                if (stateAgain) { stateAgain = false; refreshStates() }
            },
        )
    }

    /** All device-service reads and camera capability discovery run away from
     * the UI thread; controls are visible and focusable before statuses arrive. */
    private fun readSystemSnapshot(scanCamera: Boolean): SystemSnapshot {
        val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val connected = runCatching {
            val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (Build.VERSION.SDK_INT >= 23)
                manager?.let { it.getNetworkCapabilities(it.activeNetwork) }?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            else @Suppress("DEPRECATION") (manager?.activeNetworkInfo?.type == ConnectivityManager.TYPE_WIFI &&
                manager?.activeNetworkInfo?.isConnected == true)
        }.getOrDefault(false)
        val wifiEnabled = runCatching { wifi?.isWifiEnabled }.getOrNull()
        val wifiStatus = when { connected -> R.string.cc_connected; wifiEnabled == true -> R.string.cc_on
            wifiEnabled == false -> R.string.cc_off; else -> R.string.cc_unknown }
        val bt = runCatching { (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter }.getOrNull()
        val btAccess = hasBluetoothAccess()
        val btEnabled = if (btAccess) runCatching { bt?.isEnabled }.getOrNull() else null
        val btStatus = when { bt == null -> R.string.cc_unavailable; !btAccess -> R.string.cc_permission
            btEnabled == true -> R.string.cc_on; btEnabled == false -> R.string.cc_off; else -> R.string.cc_unknown }
        val filter = if (Build.VERSION.SDK_INT >= 23) runCatching { nm?.currentInterruptionFilter }.getOrNull() else null
        val dnd = filter != null && filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN &&
            filter != NotificationManager.INTERRUPTION_FILTER_ALL
        val dndStatus = when { filter == null || filter == NotificationManager.INTERRUPTION_FILTER_UNKNOWN -> R.string.cc_unknown
            dnd -> R.string.cc_on; else -> R.string.cc_off }
        val discovered = if (scanCamera && Build.VERSION.SDK_INT >= 23) runCatching {
            cm?.cameraIdList?.firstOrNull { id ->
                cm?.getCameraCharacteristics(id)?.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrNull() else null
        return SystemSnapshot(wifiStatus, connected || wifiEnabled == true, btStatus, btEnabled == true,
            dndStatus, dnd, readBrightnessState(),
            readVolumeState(), scanCamera, discovered)
    }

    private fun applySystemSnapshot(s: SystemSnapshot, brightnessGeneration: Long, volumeGeneration: Long) {
        setTile(0, s.wifiStatus, s.wifiOn)
        setTile(1, s.btStatus, s.btOn)
        if (s.cameraScanned) {
            cameraChecked = true
            cameraId = s.cameraId
            startTorchWatch()
        }
        applyTorchState()
        setTile(3, R.string.cc_settings)
        setTile(4, s.dndStatus, s.dndOn)
        setTile(5, R.string.cc_open)
        if (!brightness.tracking && brightness.generation == brightnessGeneration)
            updateSlider(brightness, s.brightness)
        if (!volume.tracking && volume.generation == volumeGeneration)
            updateSlider(volume, s.volume)
    }

    private fun applyTorchState() {
        if (tiles.size < 3) return
        setTile(2, when { !cameraChecked -> R.string.cc_unknown
            cameraId == null -> R.string.cc_unavailable; !hasCameraAccess() -> R.string.cc_permission
            torchOn == true -> R.string.cc_on; torchOn == false -> R.string.cc_off; else -> R.string.cc_unavailable }, torchOn == true)
    }

    private fun updateSlider(slider: Slider, state: SliderState?) {
        if (state == null) {
            slider.value.text = getString(R.string.cc_unknown)
            if (!slider.tracking && slider === volume) slider.seek.isEnabled = false
            return
        }
        slider.value.text = getString(R.string.cc_percent, state.percent)
        if (!slider.tracking) {
            slider.current = state
            slider.seek.isEnabled = true
            val maximum = state.maximum - state.minimum
            if (slider.seek.max != maximum) slider.seek.max = maximum
            if (slider.seek.progress != state.progress) slider.seek.progress = state.progress
        }
    }

    private fun openWifi() {
        if (Build.VERSION.SDK_INT >= 29 && tryStart(Intent(Settings.Panel.ACTION_WIFI))) return
        openSettings(Settings.ACTION_WIFI_SETTINGS)
    }
    private fun openMobile() {
        if (Build.VERSION.SDK_INT >= 29 && tryStart(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))) return
        openSettings(Settings.ACTION_WIRELESS_SETTINGS)
    }
    private fun hasBluetoothAccess() = Build.VERSION.SDK_INT < 31 ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun openBluetooth() {
        if (!hasBluetoothAccess() && Build.VERSION.SDK_INT >= 31)
            requestBluetooth(Manifest.permission.BLUETOOTH_CONNECT)
        else openSettings(Settings.ACTION_BLUETOOTH_SETTINGS)
    }

    private fun hasCameraAccess() = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    private fun startTorchWatch() {
        if (Build.VERSION.SDK_INT < 23 || !active || torchRegistered || cameraId == null || !hasCameraAccess()) return
        torchRegistered = runCatching { cm?.registerTorchCallback(torchCallback, handler); cm != null }.getOrDefault(false)
    }
    private fun toggleTorch() {
        if (Build.VERSION.SDK_INT < 23 || cameraId == null) { unavailable(); return }
        if (!hasCameraAccess()) {
            Toast.makeText(this, R.string.cc_allow_torch, Toast.LENGTH_LONG).show()
            requestCamera(Manifest.permission.CAMERA)
            return
        }
        // Never pretend a control worked: the registered OS callback defines state.
        val old = torchOn ?: run { unavailable(); return }
        if (!runCatching { cm?.setTorchMode(cameraId!!, !old); cm != null }.getOrDefault(false)) unavailable()
    }
    private fun toggleDnd() {
        if (Build.VERSION.SDK_INT < 23) { openSettings(Settings.ACTION_SOUND_SETTINGS); return }
        val manager = nm ?: run { unavailable(); return }
        if (!manager.isNotificationPolicyAccessGranted) {
            openSettings(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            return
        }
        val current = manager.currentInterruptionFilter
        if (current == NotificationManager.INTERRUPTION_FILTER_UNKNOWN) { unavailable(); return }
        val target = if (current == NotificationManager.INTERRUPTION_FILTER_ALL)
            NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL
        if (!runCatching { manager.setInterruptionFilter(target); true }.getOrDefault(false)) unavailable()
        refreshStates()
    }

    private fun mayWriteBrightness() = Build.VERSION.SDK_INT < 23 || Settings.System.canWrite(this)
    private fun requestBrightnessAccess() {
        if (brightnessGrantPending) return
        brightnessGrantPending = true
        if (Build.VERSION.SDK_INT >= 23) {
            Toast.makeText(this, R.string.cc_allow_brightness, Toast.LENGTH_LONG).show()
            if (tryStart(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))) return
        }
        brightnessGrantPending = false
        openSettings(Settings.ACTION_DISPLAY_SETTINGS)
    }
    private fun readBrightnessState(): SliderState? = runCatching {
        SliderState(0, 255, Settings.System.getInt(contentResolver,
            Settings.System.SCREEN_BRIGHTNESS).coerceIn(0, 255))
    }.getOrNull()

    private fun writeBrightnessRaw(raw: Int): SliderState? {
        if (!mayWriteBrightness()) return null
        // Public raw brightness; never write SCREEN_BRIGHTNESS_MODE.
        // Prevent an accidental totally black display at the left endpoint.
        val target = raw.coerceIn(1, 255)
        val success = runCatching {
            val previous = readBrightnessState()
            previous?.actual == target || Settings.System.putInt(contentResolver,
                Settings.System.SCREEN_BRIGHTNESS, target)
        }.getOrDefault(false)
        return if (success) readBrightnessState() else null
    }

    private fun readVolumeState(): SliderState? = runCatching {
        val a = audio ?: return null
        val stream = AudioManager.STREAM_MUSIC
        val min = if (Build.VERSION.SDK_INT >= 28) a.getStreamMinVolume(stream) else 0
        val max = a.getStreamMaxVolume(stream)
        if (a.isVolumeFixed || min >= max) null
        else SliderState(min, max, a.getStreamVolume(stream).coerceIn(min, max))
    }.getOrNull()

    private fun writeVolumeIndex(index: Int): SliderState? {
        val a = audio ?: return null
        val state = readVolumeState() ?: return null
        val target = index.coerceIn(state.minimum, state.maximum)
        return runCatching {
            if (target != state.actual)
                a.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            // Bluetooth and safe-volume policy may clamp the requested value.
            readVolumeState()
        }.getOrNull()
    }

    private fun adjustSlider(index: Int, delta: Int) {
        val slider = if (index == 6) brightness else volume
        slider.generation++
        if (index == 6) {
            if (!mayWriteBrightness()) { requestBrightnessAccess(); return }
            val current = readBrightnessState() ?: run { unavailable(); return }
            // Keyboard remains fast coarse control; touch uses all 256 raw positions.
            val target = current.actual + (255f / 20f).roundToInt() * delta
            val result = writeBrightnessRaw(target)
            if (result == null) Toast.makeText(this, R.string.cc_brightness_unavailable, Toast.LENGTH_SHORT).show()
            updateSlider(slider, result ?: readBrightnessState())
        } else {
            val a = audio ?: run { unavailable(); return }
            if (!runCatching {
                if (a.isVolumeFixed) false else {
                    a.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                        if (delta > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0)
                    true
                }
            }.getOrDefault(false)) unavailable()
            updateSlider(slider, readVolumeState())
        }
    }

    private fun showOptions() {
        val values = arrayOf(R.string.cc_display_settings, R.string.cc_sound_settings, R.string.cc_system_settings)
        val actions = arrayOf(Settings.ACTION_DISPLAY_SETTINGS, Settings.ACTION_SOUND_SETTINGS, Settings.ACTION_SETTINGS)
        AlertDialog.Builder(this).setTitle(R.string.control_center)
            .setItems(values.map { getString(it) }.toTypedArray()) { _, i -> openSettings(actions[i]) }.show()
    }

    private fun tryStart(intent: Intent): Boolean = runCatching { startActivity(intent); true }.getOrDefault(false)
    private fun openSettings(action: String) {
        if (!tryStart(Intent(action)) && !tryStart(Intent(Settings.ACTION_SETTINGS))) unavailable()
    }
    private fun unavailable() { Toast.makeText(this, R.string.cc_action_failed, Toast.LENGTH_SHORT).show() }

    override fun key(event: KeyEvent): Boolean {
        if (closing) return true
        if (::footer.isInitialized && footer.dispatchF21MenuKeys(event)) return true
        // Capture directional events before Android geometric search on variable-sized cells.
        val dir = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> ControlCenterNavigation.Direction.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> ControlCenterNavigation.Direction.DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> ControlCenterNavigation.Direction.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> ControlCenterNavigation.Direction.RIGHT
            else -> null
        }
        if (dir != null) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (focus.index >= 6 && (dir == ControlCenterNavigation.Direction.LEFT || dir == ControlCenterNavigation.Direction.RIGHT)) {
                    adjustSlider(focus.index, if (dir == ControlCenterNavigation.Direction.LEFT) -1 else 1)
                } else {
                    focus = ControlCenterNavigation.move(focus, dir)
                    focusViews[focus.index].requestFocus()
                }
            }
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) focusViews[focus.index].performClick()
            return true
        }
        return false
    }

    override fun keyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (event.repeatCount == 0) {
            val f21 = F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile())
            when (keyCode) {
                KeyEvent.KEYCODE_SOFT_LEFT -> { if (f21) showOptions() else close(); return true }
                KeyEvent.KEYCODE_SOFT_RIGHT -> { if (f21) close() else showOptions(); return true }
                KeyEvent.KEYCODE_MENU -> { showOptions(); return true }
            }
        }
        return false
    }
}
