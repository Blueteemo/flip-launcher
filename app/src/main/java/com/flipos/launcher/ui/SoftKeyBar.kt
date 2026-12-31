package com.flipos.launcher.ui

import android.content.Context
import android.util.AttributeSet
import android.os.Build
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.flipos.launcher.R
import com.flipos.launcher.data.LauncherPrefs
import com.flipos.launcher.util.F21HomeKeys
import com.flipos.launcher.util.F21LeftSoftPress
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * The three-button bar pinned to the bottom of every screen, mimicking a
 * feature phone's left / center / right soft keys. The center key is drawn as
 * an accent pill to signal the primary action (it maps to D-pad center / OK).
 *
 * The labels are not focusable so they never steal D-pad focus from the content
 * above them; they respond to touch and to the hardware soft keys handled by
 * each Activity.
 */
class SoftKeyBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    private val left: TextView
    private val center: TextView
    private val right: TextView
    private val leftSoftPress = F21LeftSoftPress()
    private var leftIsBack = false
    private var rightBack = false
    private var originalLeftLabel: String? = null
    private var originalRightLabel: String? = null
    private var originalLeftAction: (() -> Unit)? = null
    private var originalRightAction: (() -> Unit)? = null
    private var wallpaperBacked = false
    private var quietSettingsMaterial = false
    private var retainedHomeMaterial = false
    private var centerPlain = false
    private var hideF21CenterLabel = false
    private var centerActionDescription: String? = null
    private var appliedF21Visuals: Boolean? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(ContextCompat.getColor(context, R.color.kai_softkey_bg))
        minimumHeight = resources.getDimensionPixelSize(R.dimen.softkey_height)
        LayoutInflater.from(context).inflate(R.layout.view_soft_keys, this, true)
        left = findViewById(R.id.softkey_left)
        center = findViewById(R.id.softkey_center)
        right = findViewById(R.id.softkey_right)
    }

    fun setLabels(left: String?, center: String?, right: String?) {
        originalLeftLabel = left
        originalRightLabel = right
        bind(this.center, center)
        refreshKeyProfile()
    }

    /**
     * Swaps the center key's default accent pill for plain bold white text
     * (e.g. the App Drawer's "SELECT", which sits over the wallpaper rather
     * than the solid soft-key bar most other screens use).
     */
    fun setCenterPlainLabel(label: String?, invisibleActionLabel: String? = null) {
        bind(center, label)
        // A blank but actionable center key is still visible to touch and accessibility.
        if (label.isNullOrEmpty() && invisibleActionLabel != null) center.visibility = VISIBLE
        center.contentDescription = invisibleActionLabel
        centerPlain = true
        appliedF21Visuals = null
        refreshKeyProfile()
    }

    /** Use the same measured center zone, but hide its redundant label on F21.
     * Keeping text in the layout retains hit area and explicit accessibility. */
    internal fun setCenterActionLabel(label: String?, hideOnF21: Boolean) {
        val originalWidth = (center.paint.measureText(center.text.toString()) +
            center.paddingStart + center.paddingEnd).toInt()
        if (label != null) center.minimumWidth = maxOf(center.minimumWidth, originalWidth)
        bind(center, label)
        hideF21CenterLabel = hideOnF21
        centerActionDescription = label
        center.contentDescription = label
        appliedF21Visuals = null
        refreshKeyProfile()
    }

    internal fun setVisibleSidesEnabled(leftEnabled: Boolean, rightEnabled: Boolean) {
        left.isEnabled = leftEnabled
        right.isEnabled = rightEnabled
        left.alpha = if (leftEnabled) 1f else .42f
        right.alpha = if (rightEnabled) 1f else .42f
    }

    internal fun configureOrdinarySelection(actionLabel: String) {
        if (center.text.toString() == context.getString(R.string.softkey_select)) {
            setCenterActionLabel(actionLabel, hideOnF21 = true)
        }
    }

    /** The drawer keeps wallpaper behind its controls; generic mode remains transparent. */
    internal fun setWallpaperBacked() {
        wallpaperBacked = true
        appliedF21Visuals = null
        refreshKeyProfile()
    }

    /** Embedded Control Center uses the stationary Home material beneath it. */
    internal fun setRetainedHomeMaterial() {
        retainedHomeMaterial = true
        appliedF21Visuals = null
        refreshKeyProfile()
    }

    /** The settings page has only a right Back action in F21 mode.
     * Keep its full hit region and label while reducing the material weight. */
    internal fun setQuietSettingsMaterial() {
        wallpaperBacked = true
        quietSettingsMaterial = true
        appliedF21Visuals = null
        refreshKeyProfile()
    }

    fun setOnLeftClick(action: () -> Unit) {
        leftIsBack = false
        originalLeftAction = action
        refreshKeyProfile()
    }

    /** Opt in on navigation screens whose original left soft key means Back. */
    fun setOnLeftBackClick(action: () -> Unit) {
        leftIsBack = true
        originalLeftAction = action
        refreshKeyProfile()
    }

    fun setOnCenterClick(action: () -> Unit) = center.setOnClickListener { action() }

    fun setOnRightClick(action: () -> Unit) {
        originalRightAction = action
        refreshKeyProfile()
    }

    /** Swap labels and click actions together; original/generic layout stays unchanged. */
    internal fun refreshKeyProfile() {
        val profile = LauncherPrefs(context).getKeyProfile()
        val sides = F21HomeKeys.menuSides(Build.MODEL, profile,
            leftIsBack, originalLeftLabel, originalRightLabel, context.getString(R.string.softkey_back))
        val f21 = F21HomeKeys.enabled(Build.MODEL, profile)
        refreshVisuals(f21)
        preserveCenterHitWidth(f21)
        if (rightBack != sides.rightBack) leftSoftPress.reset()
        rightBack = sides.rightBack
        bind(left, sides.leftLabel)
        bind(right, sides.rightLabel)
        bindClick(left, if (rightBack) originalRightAction else originalLeftAction)
        bindClick(right, if (rightBack) originalLeftAction else originalRightAction)
    }

    private fun preserveCenterHitWidth(f21: Boolean) {
        if (!f21) {
            if (center.layoutParams.width != ViewGroup.LayoutParams.WRAP_CONTENT)
                center.layoutParams = center.layoutParams.apply { width = ViewGroup.LayoutParams.WRAP_CONTENT }
            return
        }
        // B+C changes only the visual typography. The center remains the
        // same width as its previous 18sp text plus 8dp sides (Home's center
        // is a separate fixed ImageView). Use slightly less internal padding
        // for 19sp, not a larger touch target that steals side-key width.
        val painted = center.paint.measureText(center.text.toString())
        val oldPadding = (8 * resources.displayMetrics.density).roundToInt() * 2
        val target = maxOf(center.minimumWidth, ceil(painted * 18f / 19f).toInt() + oldPadding)
        val inner = (target - ceil(painted).toInt()).coerceAtLeast(0)
        center.setPaddingRelative(inner / 2, center.paddingTop, inner - inner / 2, center.paddingBottom)
        if (center.layoutParams.width != target)
            center.layoutParams = center.layoutParams.apply { width = target }
    }

    private fun refreshVisuals(f21: Boolean) {
        if (appliedF21Visuals == f21) return
        appliedF21Visuals = f21
        minimumHeight = F21SoftKeyVisuals.heightPx(this, f21)
        if (retainedHomeMaterial) {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
        } else if (f21) {
            setBackgroundResource(when {
                quietSettingsMaterial -> R.drawable.bg_f21_softkey_material_quiet
                wallpaperBacked -> R.drawable.bg_f21_softkey_material
                else -> R.drawable.bg_f21_softkey_settings
            })
        } else {
            setBackgroundColor(if (wallpaperBacked) android.graphics.Color.TRANSPARENT
                else ContextCompat.getColor(context, R.color.kai_softkey_bg))
        }
        F21SoftKeyVisuals.applyLabel(left, F21SoftKeyVisuals.Position.LEFT, f21)
        F21SoftKeyVisuals.applyLabel(center, F21SoftKeyVisuals.Position.CENTER, f21)
        F21SoftKeyVisuals.applyLabel(right, F21SoftKeyVisuals.Position.RIGHT, f21)
        for (label in listOf(left, center, right)) {
            label.layoutParams = label.layoutParams.apply {
                height = if (f21) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
            }
        }
        val sideColor = ContextCompat.getColor(context, if (f21) R.color.kai_text else R.color.kai_text_secondary)
        left.setTextColor(sideColor)
        right.setTextColor(sideColor)
        center.setBackgroundResource(if (f21 || centerPlain) 0 else R.drawable.softkey_center_bg)
        if (f21 && hideF21CenterLabel) {
            center.setTextColor(android.graphics.Color.TRANSPARENT)
            center.contentDescription = centerActionDescription
        } else center.setTextColor(ContextCompat.getColor(context,
            if (f21 || centerPlain) R.color.kai_text else R.color.kai_on_accent))
    }

    private fun bindClick(view: TextView, action: (() -> Unit)?) {
        view.setOnClickListener(action?.let { callback -> View.OnClickListener { callback() } })
    }

    internal fun dispatchF21MenuKeys(event: KeyEvent): Boolean {
        if (!rightBack) return false
        // The physical right key is Android BACK. Leave it entirely to native
        // navigation, including the ROM's long-press Recents handling.
        val action = F21HomeKeys.action(Build.MODEL, event.keyCode, event.scanCode,
            LauncherPrefs(context).getKeyProfile())
        return leftSoftPress.handle(action, event.action, event.repeatCount, event.isCanceled) {
            if (left.visibility == VISIBLE && left.isEnabled) left.performClick()
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        if (!hasWindowFocus) leftSoftPress.reset()
        super.onWindowFocusChanged(hasWindowFocus)
    }

    private fun bind(view: TextView, label: String?) {
        view.text = label ?: ""
        view.visibility = if (label.isNullOrEmpty()) INVISIBLE else VISIBLE
    }
}
