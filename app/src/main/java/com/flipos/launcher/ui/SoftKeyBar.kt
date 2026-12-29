package com.flipos.launcher.ui

import android.content.Context
import android.util.AttributeSet
import android.os.Build
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.flipos.launcher.R
import com.flipos.launcher.data.LauncherPrefs
import com.flipos.launcher.util.F21HomeKeys
import com.flipos.launcher.util.F21LeftSoftPress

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
    fun setCenterPlainLabel(label: String?) {
        bind(center, label)
        center.background = null
        center.setTextColor(ContextCompat.getColor(context, R.color.kai_text))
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
        val sides = F21HomeKeys.menuSides(Build.MODEL, LauncherPrefs(context).getKeyProfile(),
            leftIsBack, originalLeftLabel, originalRightLabel, context.getString(R.string.softkey_back))
        if (rightBack != sides.rightBack) leftSoftPress.reset()
        rightBack = sides.rightBack
        bind(left, sides.leftLabel)
        bind(right, sides.rightLabel)
        bindClick(left, if (rightBack) originalRightAction else originalLeftAction)
        bindClick(right, if (rightBack) originalLeftAction else originalRightAction)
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
            if (left.visibility == VISIBLE) left.performClick()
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
