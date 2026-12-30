package com.flipos.launcher.activities

import com.flipos.launcher.R

import android.content.ComponentName
import android.content.ContextWrapper
import android.graphics.Color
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
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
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
    }

    override fun onResume() {
        super.onResume()
        if (!isRecreatingForAccent) content.resume()
    }
    override fun onPause() { content.pause(); super.onPause() }
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        content.keyDown(keyCode) || super.onKeyDown(keyCode, event)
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
        NotificationStore.removeListener(storeListener)
    }

    private fun focusedPosition(): Int =
        listView.focusedChild?.let { listView.getChildAdapterPosition(it) } ?: RecyclerView.NO_POSITION

    private fun focusFirst() {
        listView.post {
            if (!active) return@post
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
        softKeys.setCenterActionLabel(when {
            !granted -> getString(R.string.softkey_enable)
            items.isNotEmpty() -> getString(R.string.softkey_open)
            else -> null
        }, hideOnF21 = granted && items.isNotEmpty())
        titleView.text = getString(R.string.title_notices, items.size)
        adapter.submit(items)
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
        AlertDialog.Builder(activity)
            .setTitle(R.string.notices_dismiss_all_title)
            .setPositiveButton(R.string.notices_dismiss_all_confirm) { _, _ -> clearItems(selected) }
            .setNegativeButton(R.string.notices_dismiss_all_cancel, null)
            .show()
    }

    fun showClearMenu() {
        if (!isNotificationAccessGranted() || NotificationStore.items.isEmpty()) return
        val selected = adapter.itemAt(focusedPosition())
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.softkey_dismiss)
            .setItems(arrayOf(getString(R.string.notices_clear_current), getString(R.string.notices_clear_all))) { _, which ->
                if (which == 0) clearItems(listOfNotNull(selected)) else dismissAll()
            }.create()
        dialog.setOnShowListener {
            dialog.listView.isFocusableInTouchMode = true
            dialog.listView.requestFocusFromTouch()
            dialog.listView.setSelection(0)
        }
        dialog.show()
    }

    fun keyDown(keyCode: Int): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_SOFT_LEFT -> {
                if (f21) showClearMenu() else dismissFocused()
                return true
            }
            KeyEvent.KEYCODE_SOFT_RIGHT -> {
                if (f21) back() else dismissAll()
                return true
            }
            KeyEvent.KEYCODE_MENU -> if (f21) { showClearMenu(); return true }
        }
        return false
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
        if (closing || dismissed) return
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
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) content.openFocused()
            return true
        }
        return false
    }
    override fun keyDown(keyCode: Int, event: KeyEvent): Boolean =
        closing || content.keyDown(keyCode)
}
