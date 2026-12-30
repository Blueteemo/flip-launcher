package com.flipos.launcher.activities

import com.flipos.launcher.R

import android.content.ComponentName
import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.doOnPreDraw
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.flipos.launcher.data.LauncherPrefs
import com.flipos.launcher.ui.DrawerMotion
import com.flipos.launcher.ui.SoftKeyBar
import com.flipos.launcher.ui.WallpaperFrost
import com.flipos.launcher.ui.listItemAnimator
import com.flipos.launcher.util.F21HomeKeys
import android.os.Build
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import android.view.ViewGroup
import android.text.TextUtils
import com.flipos.launcher.data.NoticeItem
import com.flipos.launcher.data.NotificationStore
import com.flipos.launcher.service.NotificationCountService
import com.flipos.launcher.ui.NoticeRowAdapter

/**
 * A KaiOS-style "Notices" list standing in for the system notification shade,
 * which isn't laid out for a screen this small. Backed by
 * [NotificationCountService] via [NotificationStore].
 */
class NoticesActivity : BaseListActivity() {

    private lateinit var content: NoticesContent

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        content = NoticesContent(this, titleView, listView, softKeys, findViewById(R.id.empty_view),
            embedded = false, dismiss = { finish() }, back = { finish() })
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!content.cancelMenu()) finish()
            }
        })
    }

    override fun onResume() {
        super.onResume()
        if (!isRecreatingForAccent) content.resume()
    }
    override fun onPause() { content.pause(); super.onPause() }
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        (::content.isInitialized && content.menuKey(event)) || super.dispatchKeyEvent(event)
}

/** One notification store, one set of actions, used by both hosts. */
private class NoticesContent(
    private val activity: AppCompatActivity,
    private val titleView: TextView,
    private val listView: RecyclerView,
    private val softKeys: SoftKeyBar,
    private val emptyView: TextView,
    private val embedded: Boolean,
    private val dismiss: () -> Unit,
    private val back: () -> Unit,
) : ContextWrapper(activity) {
    private val adapter = NoticeRowAdapter(onClick = { openNotice(it) })
    private var active = false
    private enum class MenuStage { SCOPE, CONFIRM }
    private var menuStage: MenuStage? = null
    private var menuOverlay: FrameLayout? = null
    private var menuRows = emptyList<TextView>()
    private var menuSelection = 0
    private data class MenuPress(val keyCode: Int, val downTime: Long, val stage: MenuStage?)
    private var pendingMenuPress: MenuPress? = null
    private var menuCurrent: NoticeItem? = null
    private var menuAll = emptyList<NoticeItem>()
    private var parentScope = false
    private var previousListFocus: View? = null
    private var previousFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
    private var previousAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
    private val f21 get() = F21HomeKeys.enabled(Build.MODEL, LauncherPrefs(activity).getKeyProfile())
    private val storeListener: () -> Unit = { activity.runOnUiThread { if (active && !activity.isDestroyed) refresh() } }

    init {
        listView.adapter = adapter
        if (embedded) softKeys.setWallpaperBacked()
        configureFooter()
    }

    private fun configureFooter() {
        if (f21) {
            // F21's native right key is Back. Keep hardware and touch labels
            // synchronized through the existing shared left/right mapping.
            softKeys.setLabels(getString(R.string.softkey_back), getString(R.string.softkey_open),
                getString(R.string.softkey_dismiss))
            softKeys.setOnLeftBackClick { back() }
            softKeys.setOnRightClick { showClearMenu() }
        } else {
            softKeys.setLabels(getString(R.string.softkey_dismiss), getString(R.string.softkey_open),
                getString(R.string.softkey_dismiss_all))
            softKeys.setOnLeftClick { dismissFocused() }
            softKeys.setOnRightClick { dismissAll() }
        }
        softKeys.setOnCenterClick { openFocused() }
    }

    fun resume() {
        if (active) return
        active = true
        configureFooter()
        softKeys.refreshKeyProfile()
        NotificationStore.addListener(storeListener)
        if (!isNotificationAccessGranted()) {
            Toast.makeText(this, R.string.notices_access_required, Toast.LENGTH_LONG).show()
        }
        refresh()
    }

    fun pause() {
        active = false
        pendingMenuPress = null
        closeMenu()
        NotificationStore.removeListener(storeListener)
    }

    private fun focusedPosition(): Int =
        listView.focusedChild?.let { listView.getChildAdapterPosition(it) } ?: RecyclerView.NO_POSITION

    private fun focusFirst() {
        listView.post {
            if (!active || menuStage != null) return@post
            val focused = listView.focusedChild
            if (focused != null && listView.getChildAdapterPosition(focused) != RecyclerView.NO_POSITION) return@post
            val lm = listView.layoutManager ?: return@post
            for (i in 0 until lm.itemCount) {
                val row = lm.findViewByPosition(i) ?: continue
                if (embedded) row.isFocusableInTouchMode = true
                if (row.isFocusable && row.requestFocus()) return@post
            }
            if (!embedded) listView.requestFocus()
        }
    }

    private fun refresh() {
        val items = NotificationStore.items
        val granted = isNotificationAccessGranted()
        if (menuStage == null) softKeys.setCenterActionLabel(when {
            !granted -> getString(R.string.softkey_enable)
            items.isNotEmpty() -> getString(R.string.softkey_open)
            else -> null
        }, hideOnF21 = granted && items.isNotEmpty())
        titleView.text = getString(R.string.title_notices, items.size)
        adapter.submit(items)
        if (menuStage == null)
            softKeys.setVisibleSidesEnabled(granted && items.isNotEmpty(), !f21 && granted && items.isNotEmpty() || f21)
        if (items.isEmpty()) {
            emptyView.text = getString(
                if (isNotificationAccessGranted()) R.string.notices_empty else R.string.notices_access_required,
            )
            emptyView.visibility = TextView.VISIBLE
        } else {
            emptyView.visibility = TextView.GONE
            focusFirst()
            // If the focused row is disappearing, let RecyclerView finish its
            // short diff animation and then establish a still-valid focus.
            listView.post {
                if (!active) return@post
                listView.itemAnimator?.isRunning { focusFirst() }
            }
        }
    }

    private fun isNotificationAccessGranted(): Boolean {
        // Match on the flattened ComponentName's package rather than a raw
        // substring, so an unrelated app whose name merely contains ours can't
        // read as "granted".
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return flat.split(':').any {
            ComponentName.unflattenFromString(it)?.packageName == packageName
        }
    }

    fun openFocused() {
        // With no access there are no notices to open; make Select a shortcut to
        // the system screen where the user grants it.
        if (!isNotificationAccessGranted()) {
            openNotificationAccessSettings()
            return
        }
        adapter.itemAt(focusedPosition())?.let { openNotice(it) }
    }

    private fun openNotificationAccessSettings() {
        try {
            activity.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (e: Exception) {
            Toast.makeText(this, R.string.toast_not_available, Toast.LENGTH_SHORT).show()
        }
    }

    private fun openNotice(item: NoticeItem) {
        val service = NotificationCountService.instance
        val opened = service?.openNotice(item.key) == true
        if (!opened) {
            Toast.makeText(this, R.string.notices_open_failed, Toast.LENGTH_SHORT).show()
            return
        }
        // Only auto-dismiss notices the user could swipe away themselves; leave
        // ongoing/foreground ones (music, calls, downloads) in place.
        if (service?.isClearable(item.key) == true) service.dismiss(item.key)
        dismiss()
    }

    private fun clearItems(items: List<NoticeItem>) {
        if (items.isEmpty()) {
            Toast.makeText(this, R.string.notices_nothing_to_clear, Toast.LENGTH_SHORT).show()
            return
        }
        val matching = NotificationStore.matchingVisible(items)
        val service = NotificationCountService.instance
        val ordinary = service?.dismissClearable(matching.filter { it.clearable }.map { it.key }) ?: 0
        val hidden = NotificationStore.hideOngoing(matching)
        if (hidden > 0) {
            Toast.makeText(this, getString(R.string.notices_hidden_here, hidden), Toast.LENGTH_SHORT).show()
        } else if (ordinary == 0) {
            Toast.makeText(this, R.string.notices_clear_changed, Toast.LENGTH_SHORT).show()
        }
    }

    fun dismissFocused() {
        val item = adapter.itemAt(focusedPosition())
        if (item == null) {
            Toast.makeText(this, R.string.notices_nothing_to_clear, Toast.LENGTH_SHORT).show()
            return
        }
        clearItems(listOf(item))
    }

    private fun dismissAll() {
        val selected = NotificationStore.items.toList()
        if (selected.isEmpty()) {
            Toast.makeText(this, R.string.notices_nothing_to_clear, Toast.LENGTH_SHORT).show()
            return
        }
        menuAll = selected
        parentScope = menuStage == MenuStage.SCOPE
        renderMenu(MenuStage.CONFIRM, 0)
    }

    fun showClearMenu() {
        if (!isNotificationAccessGranted() || NotificationStore.items.isEmpty()) return
        if (menuStage != null) { selectMenu(); return }
        menuCurrent = adapter.itemAt(focusedPosition())
        renderMenu(MenuStage.SCOPE, 0)
    }

    /** A real in-window, left-anchored continuation of the wallpaper softkey
     * material. No platform Dialog, separate window or fullscreen dim. */
    private fun renderMenu(stage: MenuStage, selected: Int) {
        val host = listView.parent as? FrameLayout ?: return
        val scale = resources.displayMetrics.widthPixels.coerceAtLeast(1) / 480f
        fun px(value: Int) = (value * scale).toInt().coerceAtLeast(1)
        if (menuStage == null) {
            previousListFocus = listView.focusedChild
            previousFocusability = listView.descendantFocusability
            previousAccessibility = listView.importantForAccessibility
            listView.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            listView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        menuOverlay?.let(host::removeView)
        menuStage = stage
        menuSelection = selected
        val overlay = FrameLayout(activity).apply {
            isClickable = true
            setOnClickListener { cancelMenu() }
        }
        // Scope's former 12px top padding is divided equally between its
        // two 44px rows: same total height, neither has an uncovered strip.
        // Confirmation keeps its distinct padded prompt and equal choices.
        val topPadding = if (stage == MenuStage.SCOPE) 0 else px(12)
        val rowHeight = px(if (stage == MenuStage.SCOPE) 50 else 44)
        val sheet = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            // Prefer the exact decoded wallpaper material at the popup's
            // own screen coordinates. It is an opaque crop of the same
            // static blur, not a blur or capture of other notification rows.
            // Without a current cache retain a readable fallback.
            background = WallpaperFrost.cachedPanelMaterial(this) ?: LayerDrawable(arrayOf(
                ColorDrawable(0xF0161A21.toInt()),
                androidx.core.content.ContextCompat.getDrawable(activity, R.drawable.bg_f21_softkey_material)!!
            ))
            setPadding(0, topPadding, 0, px(2))
        }
        // All labels fit in the left half-width; increase only for long locale
        // strings if font scaling requires it. No touch target below 35px.
        fun text(label: String, size: Float) = TextView(activity).apply {
            this.text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            setTextColor(0xFFF4F7FC.toInt())
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding(px(17), 0, px(12), 0)
        }
        if (stage == MenuStage.CONFIRM) {
            sheet.addView(text(getString(R.string.notices_dismiss_all_title), 15f),
                LinearLayout.LayoutParams(-1, px(32)))
        }
        val labels = if (stage == MenuStage.SCOPE)
            listOf(R.string.notices_clear_current, R.string.notices_clear_all)
        else listOf(R.string.notices_dismiss_all_cancel, R.string.notices_dismiss_all_confirm)
        val ids = if (stage == MenuStage.SCOPE)
            listOf(R.id.notices_menu_current, R.id.notices_menu_all)
        else listOf(R.id.notices_menu_cancel, R.id.notices_menu_confirm)
        val rows = ArrayList<TextView>(2)
        val stripes = ArrayList<View>(2)
        val lines = ArrayList<FrameLayout>(2)
        labels.forEachIndexed { index, resource ->
            val line = FrameLayout(activity)
            val stripe = View(activity).apply { setBackgroundColor(0xFF50CDFA.toInt()); visibility = View.INVISIBLE }
            val label = text(getString(resource), 18f).apply {
                id = ids[index]
                isFocusable = true
                isFocusableInTouchMode = true
                isClickable = true
                // We draw the selected-row indicator ourselves. Android's
                // automatic focus highlight caused a second gray rectangle.
                if (Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
                setOnClickListener { menuSelection = index; selectMenu() }
                // Android's focusable-in-touch-mode TextView can consume an
                // initial touch solely to focus. Here a single deliberate
                // tap must act exactly once, including on the second row.
                setOnTouchListener { view, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            view.requestFocus()
                            view.isPressed = true
                        }
                        MotionEvent.ACTION_MOVE -> if (event.x < 0 || event.x >= view.width ||
                            event.y < 0 || event.y >= view.height) view.isPressed = false
                        MotionEvent.ACTION_UP -> {
                            val activate = view.isPressed && event.x >= 0 && event.x < view.width &&
                                event.y >= 0 && event.y < view.height
                            view.isPressed = false
                            if (activate) view.performClick()
                        }
                        MotionEvent.ACTION_CANCEL -> view.isPressed = false
                    }
                    true
                }
            }
            rows.add(label)
            stripes.add(stripe)
            lines.add(line)
            line.addView(label, FrameLayout.LayoutParams(-1, -1))
            line.addView(stripe, FrameLayout.LayoutParams(px(3), px(26), Gravity.CENTER_VERTICAL or Gravity.START).apply {
                marginStart = px(3)
            })
            sheet.addView(line, LinearLayout.LayoutParams(-1, rowHeight))
        }
        menuRows = rows
        rows.forEachIndexed { i, row ->
            row.setOnFocusChangeListener { _, focused ->
                if (focused) {
                    menuSelection = i
                    rows.forEachIndexed { j, other ->
                        other.setTextColor(if (i == j) 0xFF50CDFA.toInt() else 0xFFF4F7FC.toInt())
                        stripes[j].visibility = if (i == j) View.VISIBLE else View.INVISIBLE
                        // A single controlled, light material highlight
                        // covers the entire row, not a system gray rectangle.
                        lines[j].setBackgroundColor(if (i == j) 0x38596F80 else Color.TRANSPARENT)
                    }
                }
            }
        }
        val widest = (rows.maxOf { it.paint.measureText(it.text.toString()) } + px(34)).toInt()
        val width = maxOf(px(222), widest).coerceAtMost((resources.displayMetrics.widthPixels * .8f).toInt())
        overlay.addView(sheet, FrameLayout.LayoutParams(width, -2, Gravity.BOTTOM or Gravity.START))
        host.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        menuOverlay = overlay
        // If the retained notification panel's cache finished loading just
        // after opening, try once more once attached; never block on I/O.
        sheet.post {
            if (menuOverlay === overlay) WallpaperFrost.cachedPanelMaterial(sheet)?.let {
                sheet.background = it
                sheet.setPadding(0, topPadding, 0, px(2))
            }
        }
        if (f21) {
            softKeys.setLabels(getString(R.string.softkey_back), getString(R.string.softkey_confirm),
                getString(R.string.softkey_confirm))
            softKeys.setOnLeftBackClick { cancelMenu() }
            softKeys.setOnRightClick { selectMenu() }
        } else {
            softKeys.setLabels(getString(R.string.softkey_confirm), null, getString(R.string.softkey_back))
            softKeys.setOnLeftClick { selectMenu() }
            softKeys.setOnRightClick { cancelMenu() }
        }
        softKeys.setCenterActionLabel(getString(R.string.softkey_confirm), hideOnF21 = true)
        softKeys.setOnCenterClick { selectMenu() }
        softKeys.setVisibleSidesEnabled(true, true)
        rows[selected].requestFocus()
    }

    private fun selectMenu() {
        when (menuStage) {
            MenuStage.SCOPE -> if (menuSelection == 0) {
                val chosen = listOfNotNull(menuCurrent)
                closeMenu()
                clearItems(chosen)
            } else dismissAll()
            MenuStage.CONFIRM -> if (menuSelection == 0) cancelMenu() else {
                val chosen = menuAll
                closeMenu()
                clearItems(chosen)
            }
            null -> Unit
        }
    }

    fun cancelMenu(): Boolean {
        if (menuStage == null) return false
        if (menuStage == MenuStage.CONFIRM && parentScope) {
            parentScope = false
            menuAll = emptyList()
            renderMenu(MenuStage.SCOPE, 1)
        } else closeMenu()
        return true
    }

    private fun closeMenu() {
        val overlay = menuOverlay ?: return
        (overlay.parent as? FrameLayout)?.removeView(overlay)
        menuOverlay = null
        menuStage = null
        menuRows = emptyList()
        menuCurrent = null
        menuAll = emptyList()
        parentScope = false
        listView.descendantFocusability = previousFocusability
        listView.importantForAccessibility = previousAccessibility
        if (active) {
            configureFooter()
            refresh()
            previousListFocus?.takeIf { it.parent === listView }?.requestFocus()
            focusFirst()
        }
        previousListFocus = null
    }

    fun menuKey(event: KeyEvent): Boolean {
        val key = event.keyCode
        val stage = menuStage
        if (stage != null && (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN)) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                menuSelection = (menuSelection + if (key == KeyEvent.KEYCODE_DPAD_DOWN) 1 else -1)
                    .coerceIn(0, menuRows.lastIndex)
                menuRows[menuSelection].requestFocus()
            }
            return true
        }
        if (stage != null && (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT)) return true
        val left = key == KeyEvent.KEYCODE_SOFT_LEFT || (key == KeyEvent.KEYCODE_MENU && f21)
        val right = key == KeyEvent.KEYCODE_SOFT_RIGHT
        val center = key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
        if (!left && !right && !(stage != null && (center || key == KeyEvent.KEYCODE_BACK))) return false
        // An action is dispatched once on its paired release, in the same
        // menu state in which the press began. Opening a menu on ACTION_DOWN
        // used to let that very release clear its default row.
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            pendingMenuPress = MenuPress(key, event.downTime, stage)
        } else if (event.action == KeyEvent.ACTION_UP) {
            val paired = pendingMenuPress == MenuPress(key, event.downTime, stage)
            pendingMenuPress = null
            if (paired && !event.isCanceled) {
                when {
                    stage != null && (left || center) -> selectMenu()
                    stage != null -> cancelMenu()
                    left -> if (f21) showClearMenu() else dismissFocused()
                    right -> if (f21) back() else dismissAll()
                }
            }
        }
        return true
    }

}

internal class NoticesScreen(
    private val activity: AppCompatActivity,
    private val embedded: EmbeddedPanelCallbacks,
) : LauncherPanel {
    private lateinit var root: FrameLayout
    private lateinit var controls: LinearLayout
    private lateinit var motionContent: LinearLayout
    private lateinit var material: View
    private lateinit var frost: WallpaperFrost.Controller
    private lateinit var content: NoticesContent
    private lateinit var footer: SoftKeyBar
    private val prefs = LauncherPrefs(activity)
    private var active = false
    private var dismissed = false
    override var closing = false
        private set
    override val view: View get() = root

    override fun create(saved: Bundle?): View {
        controls = LayoutInflater.from(activity).inflate(R.layout.activity_list, null) as LinearLayout
        controls.fitsSystemWindows = false
        controls.isClickable = true
        val title: TextView = controls.findViewById(R.id.title)
        val list: RecyclerView = controls.findViewById(R.id.list)
        val empty: TextView = controls.findViewById(R.id.empty_view)
        footer = controls.findViewById(R.id.soft_keys)
        list.layoutManager = LinearLayoutManager(activity)
        list.itemAnimator = if (prefs.isAnimationsEnabled()) listItemAnimator() else null
        // Match the adjacent control panel heading, with identical material behind it.
        val widthScale = activity.resources.displayMetrics.widthPixels.coerceAtLeast(1) / 480f
        fun px(v: Int) = (v * widthScale).toInt().coerceAtLeast(1)
        title.setBackgroundColor(Color.TRANSPARENT)
        title.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        title.setPadding(px(22), 0, px(18), 0)
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, 30 * widthScale * activity.resources.configuration.fontScale.coerceIn(.85f, 1.15f))
        title.setTextColor(0xFFF4F7FC.toInt())
        title.includeFontPadding = false
        title.layoutParams.height = px(56)

        // Existing shared list layout keeps its rows and footer; move only the
        // title/list plane so neither native status icons nor soft keys animate.
        motionContent = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
        }
        val listFrame = controls.getChildAt(1)
        val titleParams = title.layoutParams
        val listParams = listFrame.layoutParams
        controls.removeView(title)
        controls.removeView(listFrame)
        motionContent.addView(title, titleParams)
        motionContent.addView(listFrame, listParams)
        controls.addView(motionContent, 0, LinearLayout.LayoutParams(-1, 0, 1f))

        val animate = prefs.isAnimationsEnabled() && saved == null
        material = View(activity).apply {
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            alpha = if (animate) 0f else 1f
        }
        root = FrameLayout(activity).apply {
            clipChildren = false
            addView(material, FrameLayout.LayoutParams(-1, -1))
            addView(controls, FrameLayout.LayoutParams(-1, -1))
        }
        frost = WallpaperFrost.Controller(material, true, fullPanel = true)
        content = NoticesContent(activity, title, list, footer, empty, true,
            dismiss = { finishNow() }, back = { close() })
        if (animate) {
            DrawerMotion.prepare(motionContent, DrawerMotion.Style.NOTICES)
            motionContent.alpha = 0f
            motionContent.doOnPreDraw {
                motionContent.postOnAnimation {
                    if (active && !closing && !dismissed) {
                        embedded.enter()
                        fadeMaterial(1f, DrawerMotion.DURATION_MS)
                        DrawerMotion.enter(motionContent)
                    }
                }
            }
        } else embedded.enter()
        return root
    }

    override fun applyInsets(left: Int, top: Int, right: Int) {
        controls.setPadding(left, top, right, 0)
    }

    private fun fadeMaterial(alpha: Float, duration: Long) {
        material.animate().cancel()
        material.animate().alpha(alpha).setDuration(duration)
            .setInterpolator(DecelerateInterpolator(1.5f)).start()
    }

    override fun resume() {
        active = true
        frost.start()
        content.resume()
    }
    override fun pause() {
        active = false
        content.pause()
        frost.stop()
        if (closing) finishNow()
        else {
            DrawerMotion.reset(motionContent)
            material.animate().cancel()
            material.alpha = 1f
            embedded.enter()
        }
    }
    override fun destroy() {
        active = false
        content.pause()
        frost.stop()
        motionContent.animate().cancel()
        material.animate().cancel()
    }
    override fun save(out: Bundle) = Unit
    override fun close() {
        if (closing || dismissed || content.cancelMenu()) return
        closing = true
        content.pause()
        if (active && prefs.isAnimationsEnabled() && motionContent.isLaidOut) {
            embedded.exit()
            fadeMaterial(0f, DrawerMotion.EXIT_MS)
            DrawerMotion.exitOverlay(motionContent, DrawerMotion.Style.NOTICES, ::finishNow)
        } else finishNow()
    }
    private fun finishNow() {
        if (dismissed) return
        dismissed = true
        embedded.dismiss()
    }
    override fun key(event: KeyEvent): Boolean {
        if (closing) return true
        if (footer.dispatchF21MenuKeys(event)) return true
        if (content.menuKey(event)) return true
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) content.openFocused()
            return true
        }
        return false
    }
    override fun keyDown(keyCode: Int, event: KeyEvent): Boolean = closing
}
