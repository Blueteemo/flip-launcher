package com.flipos.launcher.activities

import com.flipos.launcher.R

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.view.ViewConfiguration
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.os.ConfigurationCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.flipos.launcher.data.AppRepository
import com.flipos.launcher.data.LauncherPrefs
import com.flipos.launcher.data.HomePlaybackObserver
import com.flipos.launcher.data.NotificationCounts
import com.flipos.launcher.ui.HomeRailAdapter
import com.flipos.launcher.ui.HomePlaybackCard
import com.flipos.launcher.ui.DrawerMotion
import com.flipos.launcher.ui.F21SoftKeyVisuals
import com.flipos.launcher.ui.WallpaperFrost
import com.flipos.launcher.ui.RailItem
import com.flipos.launcher.util.BackgroundLoader
import com.flipos.launcher.util.F21HomeKeys
import com.flipos.launcher.util.HomeSoftKeyTarget
import com.flipos.launcher.util.F21DigitPress
import com.flipos.launcher.util.F21MenuPress
import com.flipos.launcher.util.F21MenuTransfer
import com.flipos.launcher.util.accentColorAlpha
import com.flipos.launcher.util.launchAppByKey
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The KaiOS-style home screen:
 *  - a vertical rail of shortcut icons on the left,
 *  - a large clock + date on the right, and
 *  - "Notifications · apps · Contacts" soft keys along the bottom.
 *
 * Tap a rail icon (or D-pad to it and press OK) to launch it. Typing a digit -
 * or `*` / `#` - anywhere on Home opens the phone dialer prefilled with it: on
 * Home the short number keys are a dialer shortcut. The F21 profile also
 * launches a pinned rail app with a long press of its digit (1–9).
 * The center button opens All Apps; long-pressing it
 * opens Settings.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var prefs: LauncherPrefs
    private lateinit var rail: RecyclerView
    private lateinit var appMenuButton: ImageView
    private lateinit var homeRoot: View
    private lateinit var panelHost: FrameLayout
    private lateinit var homeClockContent: View
    private lateinit var homePlayback: HomePlaybackCard
    private lateinit var playbackObserver: HomePlaybackObserver
    private lateinit var homeFooter: ViewGroup
    private var retainedFooterLabels: List<Pair<View, Int>>? = null
    private var embeddedLayout = false
    private var statusInsetLeft = 0
    private var statusInsetTop = 0
    private var statusInsetRight = 0
    private var panel: LauncherPanel? = null
    private var panelKind: String? = null
    private var panelResumed = false
    private var savedPanel: String? = null
    private var savedPanelState: Bundle? = null
    private var homeDescendantFocus = ViewGroup.FOCUS_BEFORE_DESCENDANTS

    private val panelCameraGrant = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        (panel as? ControlCenterScreen)?.onCameraGrant(granted)
    }
    private val panelBluetoothGrant = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        (panel as? ControlCenterScreen)?.onBluetoothGrant()
    }
    private data class HomeDataStamp(val generation: Long, val shortcuts: List<String>,
        val left: String, val right: String)
    private var homeDataStamp: HomeDataStamp? = null
    private var lastNotificationPackages: Set<String> = emptySet()
    private fun currentHomeStamp() = HomeDataStamp(AppRepository.catalogGeneration(),
        prefs.getShortcuts(), homeKeyTarget(false), homeKeyTarget(true))
    private var appliedF21SoftKeyVisuals: Boolean? = null
    private var homeResumed = false
    private val afterHomeFirstFrame = Runnable {
        if (homeResumed && hasWindowFocus() && !isFinishing && !isDestroyed) {
            AppRepository.prewarmDrawer(this)
            maybePromptDefaultLauncher()
        }
    }
    private var wallpaperFrost: WallpaperFrost.Controller? = null
    private lateinit var adapter: HomeRailAdapter
    private lateinit var clock: TextView
    private lateinit var ampm: TextView
    private lateinit var weekday: TextView
    private lateinit var dateLine: TextView
    private lateinit var notifCallsGroup: View
    private lateinit var notifCallsCount: TextView
    private lateinit var notifMessagesGroup: View
    private lateinit var notifMessagesCount: TextView
    private lateinit var notifOtherGroup: View
    private lateinit var notifOtherCount: TextView

    private val uiLocale: Locale by lazy {
        ConfigurationCompat.getLocales(resources.configuration)[0] ?: Locale.getDefault()
    }
    private val ampmFmt by lazy { SimpleDateFormat("a", uiLocale) }
    private val time12 by lazy { SimpleDateFormat("h:mm", uiLocale) }
    private val time24 by lazy { SimpleDateFormat("HH:mm", uiLocale) }
    private val weekdayFmt by lazy { SimpleDateFormat("EEEE", uiLocale) }
    private val dateFmt by lazy { SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(uiLocale, "MMMd"), uiLocale) }

    /** Rail index awaiting an app from the picker (-1 = none). */
    private var pendingIndex = -1

    /** Set once a Back long-press has fired, so the matching key-up doesn't also open the drawer. */
    private var backLongPressHandled = false
    private var pendingF21HomeKey: F21HomeKeys.Action? = null
    private val f21DigitPress = F21DigitPress()
    private val f21DigitHandler = Handler(Looper.getMainLooper())
    private var f21DigitTimeout: Runnable? = null
    private val f21MenuPress = F21MenuPress()
    private var f21MenuTimeout: Runnable? = null

    /** The accent color applied this onCreate, so [onResume] can detect a change and [recreate]. */
    private var appliedAccentColor: LauncherPrefs.AccentColor? = null

    private val pickLauncher = registerForActivityResult(StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK && pendingIndex >= 0) {
            result.data?.getStringExtra(AppPickerActivity.EXTRA_APP_KEY)?.let { key ->
                prefs.setShortcutAt(pendingIndex, key)
            }
        }
        pendingIndex = -1
        refreshShortcuts()
    }

    private val loader = BackgroundLoader()

    private val timeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = updateClock()
    }

    /** Keeps the rail and cached icons fresh when apps are installed/removed/updated. */
    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            // On a genuine uninstall (not an update's remove-then-add), drop any
            // per-app icon overrides for the departed package so they don't leak.
            if (intent?.action == Intent.ACTION_PACKAGE_REMOVED &&
                intent.getBooleanExtra(Intent.EXTRA_REPLACING, false).not()
            ) {
                intent.data?.schemeSpecificPart?.let { prefs.pruneIconOverridesForPackage(it) }
            }
            AppRepository.invalidateIconCaches()
            refreshShortcuts()
            refreshLeftKeyLabel()
            refreshRightKeyLabel()
            AppRepository.prewarmDrawer(this@MainActivity)
        }
    }

    private val notifListener: () -> Unit = {
        runOnUiThread {
            updateNotifSummary()
            lastNotificationPackages = NotificationCounts.packagesWithNotifications
            adapter.notifyItemRangeChanged(0, adapter.itemCount)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = LauncherPrefs(this)
        AppRepository.startCatalogMonitor(this)
        pendingIndex = savedInstanceState?.getInt(STATE_PENDING_INDEX, -1) ?: -1
        val accent = prefs.getAccentColor()
        appliedAccentColor = accent
        if (accent.themeOverlayRes != 0) theme.applyStyle(accent.themeOverlayRes, true)
        if (!prefs.isAnimationsEnabled()) {
            theme.applyStyle(R.style.ThemeOverlay_FlipLauncher_NoAnimations, true)
        }
        embeddedLayout = F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile())
        if (embeddedLayout) {
            // One fixed edge-to-edge content host. Insets are applied once to
            // both Home and panel roots, keeping the real status icons visible.
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = window.decorView.systemUiVisibility or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            panelHost = FrameLayout(this)
            homeRoot = layoutInflater.inflate(R.layout.activity_main, panelHost, false).apply {
                fitsSystemWindows = false
            }
            panelHost.addView(homeRoot)
            setContentView(panelHost)
            ViewCompat.setOnApplyWindowInsetsListener(panelHost) { _, insets ->
                val status = insets.getInsets(WindowInsetsCompat.Type.statusBars())
                statusInsetLeft = status.left
                statusInsetTop = status.top
                statusInsetRight = status.right
                applyPanelInsets(homeRoot)
                panel?.applyInsets(statusInsetLeft, statusInsetTop, statusInsetRight)
                insets
            }
            ViewCompat.requestApplyInsets(panelHost)
            savedPanel = savedInstanceState?.getString(STATE_PANEL)
            savedPanelState = savedInstanceState?.getBundle(STATE_PANEL_DATA)
        } else {
            setContentView(R.layout.activity_main)
            homeRoot = findViewById(R.id.home_root)
        }
        homeClockContent = homeRoot.findViewById(R.id.home_clock_content)
        homePlayback = homeRoot.findViewById(R.id.home_media_card)
        playbackObserver = HomePlaybackObserver(this) { homePlayback.bind(it) }
        homePlayback.onCommand = playbackObserver::command
        homePlayback.onNavigateRail = {
            rail.layoutManager?.findViewByPosition(0)?.requestFocus() ?: rail.requestFocus()
        }
        homePlayback.onNavigateMenu = { appMenuButton.requestFocus() }
        homePlayback.onFocusLost = { if (panel == null) focusAppMenu() }
        homeFooter = homeRoot.findViewById(R.id.home_softkeys)
        homeDescendantFocus = (homeRoot as ViewGroup).descendantFocusability

        clock = findViewById(R.id.clock)
        ampm = findViewById(R.id.ampm)
        weekday = findViewById(R.id.weekday)
        dateLine = findViewById(R.id.date_line)
        notifCallsGroup = findViewById(R.id.notif_calls_group)
        notifCallsCount = findViewById(R.id.notif_calls_count)
        notifMessagesGroup = findViewById(R.id.notif_messages_group)
        notifMessagesCount = findViewById(R.id.notif_messages_count)
        notifOtherGroup = findViewById(R.id.notif_other_group)
        notifOtherCount = findViewById(R.id.notif_other_count)
        rail = findViewById(R.id.shortcuts_rail)

        adapter = HomeRailAdapter(
            onClick = { _, item -> onRailClick(item) },
            onLongClick = { position, item -> onRailLongClick(position, item) },
            hasNotification = { app ->
                prefs.isIconNotificationDotEnabled() && NotificationCounts.packagesWithNotifications.contains(app.packageName)
            },
            underlineFocus = F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile()),
        )
        rail.layoutManager = LinearLayoutManager(this)
        rail.adapter = adapter
        rail.itemAnimator = null
        // Slot height is computed from the rail's actual height so 5 shortcuts are
        // always visible without scrolling, regardless of screen size/aspect ratio.
        rail.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            // Locale/activity recreation may bind children after the first layout.
            // Reconcile slot metrics outside RecyclerView's layout dispatch.
            rail.post { syncRailSlotHeight() }
        }
        rail.post { syncRailSlotHeight() }

        findViewById<TextView>(R.id.softkey_left).setOnClickListener { openLeftKeyApp() }
        findViewById<TextView>(R.id.softkey_right).setOnClickListener { openRightKeyApp() }
        appMenuButton = findViewById<ImageView>(R.id.softkey_center).apply {
            // bg_rail_focus is white so it can be tinted to the user's accent.
            backgroundTintList = ColorStateList.valueOf(accentColorAlpha(0x4D))
            setOnClickListener { openAppDrawer() }
            setOnLongClickListener { openOptions(); true }
            // On F21, keep the menu focus available after touch use so the first
            // physical OK does not merely focus the first shortcut.
            isFocusableInTouchMode = F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile())
            // Left jumps straight to the first pinned shortcut. The soft keys
            // either side of this button aren't keyboard-focusable, so without
            // this, default focus search would still wander into the rail on
            // its own (it's the only other focusable view) - landing on
            // whichever item geometric search happens to pick, not the top one.
            // Right has no focusable target and is swallowed so it's a no-op
            // instead of also leaking into the rail.
            setOnKeyListener { _, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        rail.layoutManager?.findViewByPosition(0)?.requestFocus() ?: rail.requestFocus()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> true
                    KeyEvent.KEYCODE_DPAD_UP -> homePlayback.requestControlsFocus()
                    else -> false
                }
            }
        }

        // Back opens the app drawer; long-pressing it launches the configured app instead
        // (see onKeyDown/onKeyUp, which suppress this callback when a long-press fires).
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                panel?.close() ?: openAppDrawer()
            }
        })

        updateClock()
    }

    override fun onResume() {
        super.onResume()
        homeResumed = true
        ContextCompat.registerReceiver(
            this,
            timeReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        ContextCompat.registerReceiver(
            this,
            packageReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        updateClock()
        rail.post { syncRailSlotHeight() }
        val stamp = currentHomeStamp()
        if (stamp != homeDataStamp) {
            refreshShortcuts()
            refreshLeftKeyLabel()
            refreshRightKeyLabel()
        }
        // Keep non-visual package-manager work off the first Home frame.
        homeRoot.removeCallbacks(afterHomeFirstFrame)
        homeRoot.postDelayed(afterHomeFirstFrame, 100L)
        val f21 = F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile())
        appMenuButton.isFocusableInTouchMode = f21
        homeRoot.isFocusable = f21 && panel == null
        homeRoot.isFocusableInTouchMode = f21 && panel == null
        refreshHomeSoftKeyVisuals()
        if (F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile())) {
            val controller = wallpaperFrost ?: WallpaperFrost.Controller(findViewById(R.id.home_softkeys), false, onMaterialChanged = { homePlayback.refreshMaterial() })
                .also { wallpaperFrost = it }
            controller.start()
        } else {
            wallpaperFrost?.stop()
            wallpaperFrost = null
        }
        if (panel == null) { focusAppMenu(); resumePlayback() }
        NotificationCounts.addListener(notifListener)
        updateNotifSummary()
        val packages = NotificationCounts.packagesWithNotifications
        if (packages != lastNotificationPackages) {
            lastNotificationPackages = packages
            adapter.notifyItemRangeChanged(0, adapter.itemCount)
        }
        // The accent color may have changed in Settings while Home was backgrounded;
        // theme overlays only apply at onCreate, so recreate to pick it up. Done last
        // (after registering the receiver/listener above) so onPause's matching
        // unregister calls below still have something to unregister.
        if (prefs.getAccentColor() != appliedAccentColor || f21 != embeddedLayout) {
            recreate()
            return
        }
        val restore = savedPanel
        if (restore != null) {
            savedPanel = null
            openEmbeddedPanel(restore, savedPanelState ?: Bundle())
            savedPanelState = null
        } else resumePanel()
    }

    override fun onPause() {
        homeResumed = false
        pausePlayback()
        pausePanel()
        homeRoot.removeCallbacks(afterHomeFirstFrame)
        pendingF21HomeKey = null
        resetF21MenuPress()
        resetF21DigitPress()
        wallpaperFrost?.stop()
        super.onPause()
        unregisterReceiver(timeReceiver)
        unregisterReceiver(packageReceiver)
        NotificationCounts.removeListener(notifListener)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Persist the rail slot awaiting a pick so an in-progress shortcut
        // assignment survives a process death while the picker is foregrounded.
        outState.putInt(STATE_PENDING_INDEX, pendingIndex)
        panelKind?.let { kind ->
            outState.putString(STATE_PANEL, kind)
            val state = Bundle()
            panel?.save(state)
            outState.putBundle(STATE_PANEL_DATA, state)
        }
    }

    override fun onDestroy() {
        panel?.let { p ->
            pausePanel()
            p.destroy()
        }
        panel = null
        resetF21MenuPress()
        resetF21DigitPress()
        loader.cancel()
        pausePlayback()
        super.onDestroy()
    }

    // ----------------------------------------------------------- Home media
    private fun resumePlayback() {
        if (!homeResumed || panel != null) return
        val mode = prefs.getPlaybackCard()
        homePlayback.setMode(mode)
        if (mode == LauncherPrefs.PlaybackCard.OFF) {
            pausePlayback()
            return
        }
        homePlayback.start()
        playbackObserver.start()
    }

    private fun pausePlayback() {
        if (::playbackObserver.isInitialized) playbackObserver.stop()
        if (::homePlayback.isInitialized) homePlayback.stop()
    }

    // ----------------------------------------------------------- Data / clock

    private fun updateClock() {
        val now = Date()
        if (android.text.format.DateFormat.is24HourFormat(this)) {
            if (ampm.visibility != TextView.GONE) ampm.visibility = TextView.GONE
            clock.textIfChanged(time24.format(now))
        } else {
            if (ampm.visibility != TextView.VISIBLE) ampm.visibility = TextView.VISIBLE
            ampm.textIfChanged(ampmFmt.format(now))
            clock.textIfChanged(time12.format(now))
        }
        weekday.textIfChanged(weekdayFmt.format(now))
        dateLine.textIfChanged(dateFmt.format(now))
    }

    // TextView.setText can invalidate measure/layout even for the same string.
    private fun TextView.textIfChanged(value: String) {
        if (text.toString() != value) text = value
    }

    private fun syncRailSlotHeight() {
        if (isDestroyed || !::rail.isInitialized || !::adapter.isInitialized) return
        val available = rail.height - rail.paddingTop - rail.paddingBottom
        if (available > 0 && !rail.isComputingLayout) {
            adapter.setItemHeightPx(available / HomeRailAdapter.SLOTS_VISIBLE)
            // Existing/restored holders may have used their XML wrap-content size
            // even if adapter metadata already contains the correct slot height.
            adapter.reconcileAttachedSlots(rail)
        }
    }

    private fun refreshShortcuts() {
        val requested = currentHomeStamp()
        loader.load(
            produce = {
                // Resolve each shortcut (any activity component), dropping ones whose
                // app was uninstalled so the rail stays gap-free.
                val keys = prefs.getShortcuts()
                val resolved = keys.mapNotNull { key ->
                    AppRepository.resolveComponent(this, key)?.let { key to it }
                }
                if (resolved.size != keys.size) prefs.setShortcuts(resolved.map { it.first })

                val entries = resolved.mapTo(ArrayList()) { RailItem(it.second) }
                if (resolved.size < LauncherPrefs.MAX_SHORTCUTS) entries.add(RailItem(null))
                entries
            },
            consume = { entries ->
                if (!isDestroyed) {
                    syncRailSlotHeight()
                    adapter.submit(entries)
                    rail.post { syncRailSlotHeight() }
                    // A package or shortcut change during the load must not mark
                    // the new state as already rendered.
                    if (currentHomeStamp() == requested) homeDataStamp = requested
                }
            },
        )
    }

    // --------------------------------------------------------------- Actions

    private fun onRailClick(item: RailItem) {
        val app = item.app
        if (app != null) launchAppByKey(app.key) else pickForIndex(prefs.getShortcuts().size)
    }

    private fun onRailLongClick(position: Int, item: RailItem) {
        if (item.app == null) {
            pickForIndex(prefs.getShortcuts().size)
            return
        }
        AlertDialog.Builder(this)
            .setTitle(item.app.label)
            .setItems(
                arrayOf(
                    getString(R.string.railitem_change_app),
                    getString(R.string.railitem_remove),
                ),
            ) { _, which ->
                when (which) {
                    0 -> pickForIndex(position)
                    1 -> {
                        prefs.removeShortcutAt(position)
                        refreshShortcuts()
                    }
                }
            }
            .show()
    }

    /** Open the phone dialer, prefilled with the pressed digit (or * / #). */
    private fun startDial(digit: String) {
        try {
            startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", digit, null)))
        } catch (e: Exception) {
            Toast.makeText(this, R.string.toast_no_dialer, Toast.LENGTH_SHORT).show()
        }
    }

    private fun pickForIndex(index: Int) {
        pendingIndex = index
        pickLauncher.launch(Intent(this, AppPickerActivity::class.java))
    }

    private fun openAppDrawer() {
        val f21 = F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile())
        if (f21 && embeddedLayout) {
            openEmbeddedPanel(PANEL_DRAWER)
            return
        }
        startActivity(Intent(this, AppDrawerActivity::class.java))
        // F21 uses content-only fades. Never animate the entire Activity window.
        if (f21) overridePendingTransition(0, 0)
    }

    private fun refreshHomeSoftKeyVisuals() {
        val f21 = F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile())
        if (appliedF21SoftKeyVisuals == f21) return
        appliedF21SoftKeyVisuals = f21
        val bar = findViewById<View>(R.id.home_softkeys)
        bar.layoutParams = bar.layoutParams.apply { height = F21SoftKeyVisuals.heightPx(bar, f21) }
        bar.setBackgroundResource(if (f21) R.drawable.bg_f21_softkey_material else 0)
        F21SoftKeyVisuals.applyLabel(findViewById(R.id.softkey_left), F21SoftKeyVisuals.Position.LEFT, f21)
        F21SoftKeyVisuals.applyLabel(findViewById(R.id.softkey_right), F21SoftKeyVisuals.Position.RIGHT, f21)
        appMenuButton.setImageResource(if (f21) R.drawable.ic_apps_grid_outline else R.drawable.ic_apps_dots)
        appMenuButton.setBackgroundResource(if (f21) R.drawable.bg_f21_softkey_focus else R.drawable.bg_rail_focus)
        appMenuButton.backgroundTintList = ColorStateList.valueOf(accentColorAlpha(if (f21) 0xE0 else 0x4D))
    }

    /** Highlight the "open app menu" button by default whenever Home is shown. */
    private fun focusAppMenu() = appMenuButton.post {
        if (panel == null && !appMenuButton.isFocused) appMenuButton.requestFocus()
    }

    private fun homeKeyTarget(right: Boolean): String = HomeSoftKeyTarget.resolve(
        if (right) prefs.getRightKeyApp() else prefs.getLeftKeyApp(),
        right, F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile()),
    )

    private fun openLeftKeyApp() = openHomeKeyTarget(homeKeyTarget(false))

    private fun openOptions() = startActivity(Intent(this, SettingsActivity::class.java))

    private fun openRightKeyApp() = openHomeKeyTarget(homeKeyTarget(true))

    private fun openHomeKeyTarget(target: String) {
        when (target) {
            HomeSoftKeyTarget.NOTICES -> openNotifications()
            HomeSoftKeyTarget.CONTROL_CENTER -> {
                if (embeddedLayout && F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile())) {
                    openEmbeddedPanel(PANEL_CONTROL)
                    return
                }
                startActivity(Intent(this, ControlCenterActivity::class.java))
                if (F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile())) overridePendingTransition(0, 0)
            }
            HomeSoftKeyTarget.CONTACTS -> openContacts()
            else -> launchAppByKey(target)
        }
    }

    private fun openContacts() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI))
        } catch (e: Exception) {
            try {
                startActivity(Intent(Intent.ACTION_DIAL))
            } catch (ignored: Exception) {
                Toast.makeText(this, R.string.toast_no_contacts, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun updateNotifSummary() {
        bindNotifBadge(notifCallsGroup, notifCallsCount, prefs.isCallBadgeEnabled(), NotificationCounts.calls, R.string.cd_notif_calls)
        bindNotifBadge(notifMessagesGroup, notifMessagesCount, prefs.isMessageBadgeEnabled(), NotificationCounts.messages, R.string.cd_notif_messages)
        bindNotifBadge(notifOtherGroup, notifOtherCount, prefs.isOtherBadgeEnabled(), NotificationCounts.other, R.string.cd_notif_other)
    }

    private fun bindNotifBadge(group: View, countView: TextView, enabled: Boolean, count: Int, cdRes: Int) {
        if (enabled && count > 0) {
            countView.textIfChanged(if (count > 99) "99+" else count.toString())
            if (group.visibility != View.VISIBLE) group.visibility = View.VISIBLE
            // Digits alone aren't meaningful to a screen reader; announce the category.
            val description = "$count ${getString(cdRes)}"
            if (group.contentDescription?.toString() != description) group.contentDescription = description
        } else {
            if (group.visibility != View.GONE) group.visibility = View.GONE
        }
    }

    private fun keyLabel(right: Boolean): String = when (val target = homeKeyTarget(right)) {
        HomeSoftKeyTarget.NOTICES -> getString(R.string.softkey_notifications)
        HomeSoftKeyTarget.CONTACTS -> getString(R.string.softkey_contacts)
        HomeSoftKeyTarget.CONTROL_CENTER -> getString(R.string.softkey_quick_controls)
        else -> AppRepository.resolveComponent(this, target)?.label
            ?: getString(if (right) R.string.softkey_contacts else R.string.softkey_notifications)
    }

    private fun refreshRightKeyLabel() {
        findViewById<TextView>(R.id.softkey_right).text = keyLabel(true)
    }

    private fun refreshLeftKeyLabel() {
        findViewById<TextView>(R.id.softkey_left).text = keyLabel(false)
    }

    private fun openDialer() {
        try {
            startActivity(Intent(Intent.ACTION_DIAL))
        } catch (e: Exception) {
            Toast.makeText(this, R.string.toast_no_dialer, Toast.LENGTH_SHORT).show()
        }
    }

    /** The KaiOS "Notices" action: our own list screen, not the system shade. */
    private fun openNotifications() {
        if (embeddedLayout && F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile())) {
            openEmbeddedPanel(PANEL_NOTICES)
        } else startActivity(Intent(this, NoticesActivity::class.java))
    }

    // ----------------------------------------------------------- Key handling

    private fun cancelF21DigitTimeout() {
        f21DigitTimeout?.let { f21DigitHandler.removeCallbacks(it) }
        f21DigitTimeout = null
    }

    private fun resetF21DigitPress() {
        cancelF21DigitTimeout()
        f21DigitPress.reset()
    }

    private fun scheduleF21DigitTimeout(keyCode: Int, downTime: Long) {
        cancelF21DigitTimeout()
        val deadline = downTime + ViewConfiguration.getLongPressTimeout().toLong()
        val task = Runnable {
            f21DigitTimeout = null
            if (hasWindowFocus() && F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile())) {
                f21DigitPress.timeout(keyCode, adapter::shortcutKeyAt)?.let {
                    launchAppByKey(it.appKey)
                }
            } else {
                f21DigitPress.reset()
            }
        }
        f21DigitTimeout = task
        f21DigitHandler.postAtTime(task, deadline)
    }

    private fun cancelF21MenuTimeout() {
        f21MenuTimeout?.let { f21DigitHandler.removeCallbacks(it) }
        f21MenuTimeout = null
    }

    private fun resetF21MenuPress() {
        cancelF21MenuTimeout()
        f21MenuPress.reset()
    }

    private fun scheduleF21MenuTimeout(downTime: Long) {
        cancelF21MenuTimeout()
        val task = Runnable {
            f21MenuTimeout = null
            if (homeResumed && panel == null && hasWindowFocus() &&
                F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile()) &&
                (currentFocus == null || currentFocus == appMenuButton || currentFocus == homeRoot) &&
                f21MenuPress.timeout(downTime)) {
                F21MenuTransfer.opened(downTime)
                openOptions()
            } else f21MenuPress.reset()
        }
        f21MenuTimeout = task
        f21DigitHandler.postAtTime(task, downTime + ViewConfiguration.getLongPressTimeout().toLong())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (!hasFocus) {
            resetF21MenuPress()
            resetF21DigitPress()
        }
        else if (::homeRoot.isInitialized && homeResumed) {
            // Schedule from focus as well, since a slow Activity handoff can
            // outlast the onResume delay. Never run PM work before first focus.
            homeRoot.removeCallbacks(afterHomeFirstFrame)
            homeRoot.postDelayed(afterHomeFirstFrame, 100L)
        }
        super.onWindowFocusChanged(hasFocus)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        panel?.let { return it.closing || super.dispatchTouchEvent(event) }
        if (event.actionMasked == MotionEvent.ACTION_DOWN && ::appMenuButton.isInitialized &&
            F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile())) {
            val location = IntArray(2)
            appMenuButton.getLocationOnScreen(location)
            val insideMenu = event.rawX >= location[0] && event.rawX < location[0] + appMenuButton.width &&
                event.rawY >= location[1] && event.rawY < location[1] + appMenuButton.height
            if (!insideMenu) {
                // Focus parking is invisible on blank wallpaper; real interactive views
                // still handle this same touch normally.
                homeRoot.requestFocus()
            } else if (!appMenuButton.isFocused) {
                // A touch after parking focus (e.g. touching media controls or
                // wallpaper) must open the menu on its first tap. Android's
                // clickable, focusable-in-touch-mode View otherwise spends
                // ACTION_UP obtaining focus instead of invoking its click.
                // Focus on DOWN; keep the existing native click/long-click path.
                appMenuButton.requestFocus()
            }
        }
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (F21MenuTransfer.consumes(event)) return true
        panel?.let { return it.key(event) || super.dispatchKeyEvent(event) }
        if (::homeRoot.isInitialized && currentFocus == homeRoot &&
            F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile()) &&
            event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    rail.layoutManager?.findViewByPosition(0)?.requestFocus() ?: rail.requestFocus()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    appMenuButton.requestFocus()
                    return true
                }
            }
        }
        // Physical F21 digits launch their pinned app at the long-press threshold;
        // only a matched short release dials. Synthetic keys and generic profile
        // retain the upstream dialer path.
        if (event.keyCode in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 &&
            event.scanCode != 0 && F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile())) {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    if (f21DigitPress.down(event.keyCode, event.repeatCount)) {
                        scheduleF21DigitTimeout(event.keyCode, event.downTime)
                    }
                    return true
                }
                KeyEvent.ACTION_UP -> {
                    if (f21DigitPress.isPending(event.keyCode)) cancelF21DigitTimeout()
                    when (val result = f21DigitPress.up(event.keyCode, event.isCanceled,
                        event.eventTime - event.downTime, ViewConfiguration.getLongPressTimeout().toLong(),
                        adapter::shortcutKeyAt)) {
                        is F21DigitPress.Result.Launch -> launchAppByKey(result.appKey)
                        is F21DigitPress.Result.Dial -> startDial(result.digit)
                        null -> Unit
                    }
                    return true
                }
            }
        }
        val action = F21HomeKeys.action(Build.MODEL, event.keyCode, event.scanCode, prefs.getKeyProfile())
            ?: return super.dispatchKeyEvent(event)
        if (action == F21HomeKeys.Action.MENU) {
            // Focused rail shortcuts retain their native OK behavior.
            if (!f21MenuPress.matches(event.downTime) &&
                currentFocus != null && currentFocus != appMenuButton && currentFocus != homeRoot)
                return super.dispatchKeyEvent(event)
            when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    if (f21MenuPress.down(event.downTime, event.repeatCount))
                        scheduleF21MenuTimeout(event.downTime)
                    return true
                }
                KeyEvent.ACTION_UP -> {
                    if (f21MenuPress.matches(event.downTime)) cancelF21MenuTimeout()
                    when (f21MenuPress.up(event.downTime, event.eventTime - event.downTime,
                        ViewConfiguration.getLongPressTimeout().toLong(), event.isCanceled)) {
                        F21MenuPress.Release.SHORT -> openAppDrawer()
                        F21MenuPress.Release.LONG -> openOptions()
                        null -> Unit
                    }
                    return true
                }
                else -> return true
            }
        }
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) pendingF21HomeKey = action
                return true
            }
            KeyEvent.ACTION_UP -> {
                val matched = pendingF21HomeKey == action
                pendingF21HomeKey = null
                if (matched && !event.isCanceled) {
                    val longPress = event.eventTime - event.downTime >=
                        ViewConfiguration.getLongPressTimeout().toLong()
                    when (action) {
                        F21HomeKeys.Action.LEFT -> openLeftKeyApp()
                        F21HomeKeys.Action.RIGHT -> {
                            if (longPress && prefs.getBackLongPressApp() != null) launchBackLongPressApp()
                            else openRightKeyApp()
                        }
                        F21HomeKeys.Action.MENU -> Unit // handled by the threshold state machine above
                    }
                }
                return true
            }
            else -> return super.dispatchKeyEvent(event)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        panel?.let { return it.keyDown(keyCode, event) || super.onKeyDown(keyCode, event) }
        when (keyCode) {
            // Start typing a number anywhere on Home -> jump into the dialer.
            // The dialer is actually launched on key-up (see onKeyUp): launching
            // it here on key-down leaves the matching key-up to be delivered to
            // the now-focused dialer, which on some devices re-enters the same
            // digit, so the first digit appears twice. Consuming the key-down
            // here keeps the gesture entirely within Home until it completes.
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9,
            KeyEvent.KEYCODE_STAR,
            KeyEvent.KEYCODE_POUND -> return true
            KeyEvent.KEYCODE_SOFT_LEFT -> { openLeftKeyApp(); return true }
            KeyEvent.KEYCODE_SOFT_RIGHT -> { openRightKeyApp(); return true }
            KeyEvent.KEYCODE_MENU -> { openAppDrawer(); return true }
            KeyEvent.KEYCODE_CALL -> { openDialer(); return true }
            KeyEvent.KEYCODE_BACK -> {
                // Track the initial press so the framework marks the follow-up
                // repeat as a long-press; without this, isLongPress never fires
                // reliably on some devices.
                if (event.repeatCount == 0) event.startTracking()
                if (event.isLongPress) {
                    backLongPressHandled = true
                    launchBackLongPressApp()
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (panel != null) return super.onKeyUp(keyCode, event)
        when (keyCode) {
            // Launch the dialer on key-up (not key-down) so the physical key
            // event is fully consumed by Home before the dialer is focused,
            // preventing the leading digit from being entered twice.
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> {
                startDial(('0' + (keyCode - KeyEvent.KEYCODE_0)).toString())
                return true
            }
            KeyEvent.KEYCODE_STAR -> { startDial("*"); return true }
            KeyEvent.KEYCODE_POUND -> { startDial("#"); return true }
        }
        // Swallow the key-up that follows a handled long-press so the
        // OnBackPressedCallback above doesn't also open the app drawer.
        if (keyCode == KeyEvent.KEYCODE_BACK && backLongPressHandled) {
            backLongPressHandled = false
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun launchBackLongPressApp() {
        val key = prefs.getBackLongPressApp()
        if (key == null) {
            Toast.makeText(this, R.string.back_longpress_unset_toast, Toast.LENGTH_SHORT).show()
        } else {
            launchAppByKey(key)
        }
    }

    // ------------------------------------------------------ Embedded F21 panels

    private fun applyPanelInsets(root: View) {
        root.setPadding(statusInsetLeft, statusInsetTop, statusInsetRight, 0)
    }

    private fun animateHomeParts(show: Boolean, animated: Boolean = prefs.isAnimationsEnabled()) {
        val alpha = if (show) 1f else 0f
        val duration = if (show) DrawerMotion.EXIT_MS else DrawerMotion.DURATION_MS
        listOf(rail, homeClockContent, homePlayback).forEach { part ->
            part.animate().cancel()
            if (animated) part.animate().alpha(alpha).setDuration(duration)
                .setInterpolator(DecelerateInterpolator(1.5f)).start()
            else part.alpha = alpha
        }
    }

    private fun openEmbeddedPanel(kind: String, saved: Bundle? = null) {
        if (!embeddedLayout || panel != null || !homeResumed) return
        pendingF21HomeKey = null
        resetF21MenuPress()
        resetF21DigitPress()
        lateinit var screen: LauncherPanel
        val hooks = EmbeddedPanelCallbacks(
            enter = { animateHomeParts(false, saved == null && prefs.isAnimationsEnabled()) },
            exit = { animateHomeParts(true) },
            dismiss = { dismissEmbeddedPanel(screen) },
        )
        screen = when (kind) {
            PANEL_DRAWER -> AppDrawerScreen(this, hooks, hooks.dismiss)
            PANEL_NOTICES -> NoticesScreen(this, hooks)
            PANEL_CONTROL -> ControlCenterScreen(this, hooks, { panelCameraGrant.launch(it) },
                { panelBluetoothGrant.launch(it) }, hooks.dismiss)
            else -> return
        }
        panel = screen
        panelKind = kind
        pausePlayback()
        // Keep the desktop measured, but prevent focus/touch/accessibility
        // leakage through the transparent foreground page.
        homeRoot.clearFocus()
        (homeRoot as ViewGroup).descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        homeRoot.isFocusable = false
        homeRoot.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        if (kind == PANEL_CONTROL) {
            // Keep the exact Home material visible throughout the panel transition.
            // Only the three old hit targets/labels disappear; accessibility and
            // focus are already blocked on the Home subtree above.
            retainedFooterLabels = (0 until homeFooter.childCount).map { index ->
                homeFooter.getChildAt(index).let { it to it.visibility }
            }.also { labels -> labels.forEach { (label, _) -> label.visibility = View.INVISIBLE } }
        } else homeFooter.visibility = View.INVISIBLE
        try {
            val root = screen.create(saved)
            screen.applyInsets(statusInsetLeft, statusInsetTop, statusInsetRight)
            panelHost.addView(root, FrameLayout.LayoutParams(-1, -1))
            resumePanel()
        } catch (failure: Exception) {
            android.util.Log.e("FlipPanel", "Embedded panel failed, using legacy Activity", failure)
            // Do not leave a partially attached overlay blocking Home.
            val wasResumed = panelResumed
            panelResumed = false
            panel = null
            panelKind = null
            if (wasResumed) runCatching { screen.pause() }
            runCatching { panelHost.removeView(screen.view) }
            runCatching { screen.destroy() }
            restoreHomeAfterPanel()
            startActivity(Intent(this, when (kind) {
                PANEL_DRAWER -> AppDrawerActivity::class.java
                PANEL_NOTICES -> NoticesActivity::class.java
                else -> ControlCenterActivity::class.java
            }))
            overridePendingTransition(0, 0)
        }
    }

    private fun resumePanel() {
        val screen = panel ?: return
        if (panelResumed) return
        panelResumed = true
        screen.resume()
    }

    private fun pausePanel() {
        val screen = panel ?: return
        if (!panelResumed) return
        panelResumed = false
        screen.pause()
    }

    private fun dismissEmbeddedPanel(screen: LauncherPanel) {
        if (panel !== screen) return
        val wasResumed = panelResumed
        panelResumed = false
        panel = null
        panelKind = null
        if (wasResumed) screen.pause()
        panelHost.removeView(screen.view)
        screen.destroy()
        restoreHomeAfterPanel()
    }

    private fun restoreHomeAfterPanel() {
        window.setBackgroundDrawableResource(R.drawable.bg_home_scrim)
        animateHomeParts(true, false)
        homeFooter.visibility = View.VISIBLE
        retainedFooterLabels?.forEach { (label, visibility) -> label.visibility = visibility }
        retainedFooterLabels = null
        (homeRoot as ViewGroup).descendantFocusability = homeDescendantFocus
        homeRoot.isFocusable = true
        homeRoot.isFocusableInTouchMode = true
        homeRoot.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        // Changes made in the drawer must appear on the retained Home,
        // without requiring an Activity onResume/reconstruction.
        if (homeDataStamp != currentHomeStamp()) {
            refreshShortcuts()
            refreshLeftKeyLabel()
            refreshRightKeyLabel()
        }
        focusAppMenu()
        resumePlayback()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME))
            panel?.let { dismissEmbeddedPanel(it) }
    }

    // ------------------------------------------------------ Default launcher

    private fun isDefaultLauncher(): Boolean {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        return resolved?.activityInfo?.packageName == packageName
    }

    private fun maybePromptDefaultLauncher() {
        // Gently hint, but never yank the user away — they opt in deliberately via
        // Options → "Choose Default Launcher".
        if (defaultPromptShown || isDefaultLauncher()) return
        defaultPromptShown = true
        Toast.makeText(this, R.string.choose_home_app, Toast.LENGTH_LONG).show()
    }

    companion object {
        // Shown at most once per process so we don't nag on every resume.
        private var defaultPromptShown = false

        private const val STATE_PENDING_INDEX = "pending_index"
        private const val STATE_PANEL = "embedded_panel"
        private const val STATE_PANEL_DATA = "embedded_panel_data"
        private const val PANEL_DRAWER = "drawer"
        private const val PANEL_CONTROL = "control"
        private const val PANEL_NOTICES = "notices"
    }
}
