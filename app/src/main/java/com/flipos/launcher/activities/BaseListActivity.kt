package com.flipos.launcher.activities

import com.flipos.launcher.R

import android.os.Bundle
import android.os.Build
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.flipos.launcher.ui.WallpaperFrost
import com.flipos.launcher.util.F21HomeKeys
import kotlin.math.roundToInt
import android.view.KeyEvent
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.flipos.launcher.data.LauncherPrefs
import com.flipos.launcher.ui.SoftKeyBar
import com.flipos.launcher.ui.listItemAnimator
import com.flipos.launcher.util.F21MenuTransfer

/**
 * Shared scaffolding for the vertical list screens (Options, Hide Apps,
 * Shortcuts, App Picker): a title bar, a focusable [RecyclerView] and the bottom
 * [SoftKeyBar]. Subclasses populate the adapter and wire up the soft keys.
 */
abstract class BaseListActivity : AppCompatActivity() {

    protected lateinit var titleView: TextView
    protected lateinit var listView: RecyclerView
    protected lateinit var softKeys: SoftKeyBar

    /** The accent color applied this onCreate, so [onResume] can detect a change and [recreate]. */
    private var settingsFrost: WallpaperFrost.Controller? = null
    private var appliedAccentColor: LauncherPrefs.AccentColor? = null

    /**
     * True once [onResume] has triggered a [recreate] for an accent change.
     * Subclasses overriding [onResume] should `return` early when this is set so
     * they don't do resume work (reloads, focus) on the dying instance.
     */
    protected var isRecreatingForAccent = false
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = LauncherPrefs(this)
        val accent = prefs.getAccentColor()
        appliedAccentColor = accent
        if (accent.themeOverlayRes != 0) theme.applyStyle(accent.themeOverlayRes, true)
        if (!prefs.isAnimationsEnabled()) {
            theme.applyStyle(R.style.ThemeOverlay_FlipLauncher_NoAnimations, true)
        }
        val previewSettings = F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile()) &&
            (this is SettingsActivity || this is AppearanceSettingsActivity ||
                this is NotificationSettingsActivity || this is HomeKeysSettingsActivity ||
                this is AppsSettingsActivity)
        if (previewSettings) {
            // Visual prototype only: preserve all existing Settings activities.
            // The cached backdrop is never blurred per-frame and remains fixed
            // while lists scroll. If absent, opaque original window background
            // remains readable without requesting any additional permission.
            val controls = layoutInflater.inflate(R.layout.activity_list, null)
            controls.fitsSystemWindows = false
            val material = View(this).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                isFocusable = false
            }
            val host = FrameLayout(this).apply {
                addView(material, FrameLayout.LayoutParams(-1, -1))
                addView(controls, FrameLayout.LayoutParams(-1, -1))
            }
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = window.decorView.systemUiVisibility or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            window.statusBarColor = Color.TRANSPARENT
            ViewCompat.setOnApplyWindowInsetsListener(host) { _, insets ->
                val status = insets.getInsets(WindowInsetsCompat.Type.statusBars())
                controls.setPadding(status.left, status.top, status.right, 0)
                insets
            }
            setContentView(host)
            host.post { ViewCompat.requestApplyInsets(host) }
            settingsFrost = WallpaperFrost.Controller(material, true, fullPanel = true,
                panelScrim = 0xD20B101A.toInt())
        } else setContentView(R.layout.activity_list)
        titleView = findViewById(R.id.title)
        listView = findViewById(R.id.list)
        softKeys = findViewById(R.id.soft_keys)
        listView.layoutManager = LinearLayoutManager(this)
        // Short insert/remove/move animations when enabled; no change cross-fade
        // (rows rebind often on refresh and it would flicker). Null = instant.
        listView.itemAnimator = if (prefs.isAnimationsEnabled()) listItemAnimator() else null
        if (previewSettings) {
            val scale = resources.displayMetrics.widthPixels.coerceAtLeast(1) / 480f
            fun px(n: Int) = (n * scale).roundToInt().coerceAtLeast(1)
            titleView.setBackgroundColor(Color.TRANSPARENT)
            titleView.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            titleView.setPadding(px(22), 0, px(18), 0)
            titleView.setTextColor(0xFFF4F7FC.toInt())
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                30 * scale * resources.configuration.fontScale.coerceIn(.85f, 1.15f))
            titleView.setTypeface(Typeface.DEFAULT, Typeface.NORMAL)
            titleView.includeFontPadding = false
            // Keep the original 56px heading allocation; the stationary line
            // takes its last physical pixel rather than shrinking the list.
            titleView.layoutParams = titleView.layoutParams.apply { height = px(56) - px(1) }
            (titleView.parent as LinearLayout).addView(View(this).apply {
                setBackgroundColor(0x32E6EDF6)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                isFocusable = false
            }, 1, LinearLayout.LayoutParams(-1, px(1)).apply {
                marginStart = px(22)
                marginEnd = px(22)
            })
            softKeys.setQuietSettingsMaterial()
            listView.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
                override fun onChildViewAttachedToWindow(view: View) {
                    if (view.id == R.id.section_title && view is TextView) {
                        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        view.setTypeface(Typeface.DEFAULT, Typeface.NORMAL)
                        val inset = resources.getDimensionPixelSize(R.dimen.row_margin_horizontal) +
                            resources.getDimensionPixelSize(R.dimen.row_padding_horizontal)
                        view.setPaddingRelative(inset, px(10), inset, px(4))
                        return
                    }
                    // Readability prototype: increase actual body labels, not
                    // only the heading. Slightly tighter vertical row margins
                    // compensate for larger font metrics; rows remain WRAP_CONTENT.
                    view.findViewById<TextView>(R.id.row_title)?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                    view.findViewById<TextView>(R.id.row_subtitle)?.apply {
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTextColor(androidx.core.content.ContextCompat.getColorStateList(
                            this@BaseListActivity, R.color.text_settings_secondary_readable))
                    }
                    view.findViewById<TextView>(R.id.row_trailing)?.apply {
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTextColor(androidx.core.content.ContextCompat.getColorStateList(
                            this@BaseListActivity, R.color.text_settings_secondary_readable))
                    }
                    val row = (view as? FrameLayout)?.getChildAt(0) ?: return
                    val vertical = (8 * resources.displayMetrics.density).roundToInt()
                    row.setPaddingRelative(row.paddingStart, vertical, row.paddingEnd, vertical)
                }
                override fun onChildViewDetachedFromWindow(view: View) = Unit
            })
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (F21MenuTransfer.consumes(event)) return true
        if (::softKeys.isInitialized && softKeys.dispatchF21MenuKeys(event)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onResume() {
        super.onResume()
        settingsFrost?.start()
        if (this !is NoticesActivity) {
            softKeys.configureOrdinarySelection(getString(
                if (this is SettingsActivity) R.string.softkey_open else R.string.softkey_confirm))
        }
        softKeys.refreshKeyProfile()
        // The accent color may have changed in Settings while this activity was
        // backgrounded; theme overlays only apply at onCreate, so recreate to pick it up.
        if (LauncherPrefs(this).getAccentColor() != appliedAccentColor) {
            isRecreatingForAccent = true
            recreate()
        }
    }

    override fun onPause() {
        settingsFrost?.stop()
        super.onPause()
    }

    /**
     * Adapter position of the focused row, or [RecyclerView.NO_POSITION] (-1)
     * when nothing is focused. Callers must guard against -1 so a soft-key
     * action after focus loss doesn't fall back to row 0.
     */
    protected fun focusedPosition(): Int {
        val child = listView.focusedChild ?: return RecyclerView.NO_POSITION
        return listView.getChildAdapterPosition(child)
    }

    protected fun focusFirst() {
        listView.post {
            if (listView.focusedChild == null) {
                val lm = listView.layoutManager ?: return@post
                // Skip non-focusable rows (e.g. section headers) so focus lands on
                // the first real item rather than silently failing on a header.
                for (i in 0 until lm.itemCount) {
                    val view = lm.findViewByPosition(i)
                    if (view != null && view.isFocusable && view.requestFocus()) return@post
                }
                listView.requestFocus()
            }
        }
    }
}
