package com.flipos.launcher.activities

import com.flipos.launcher.R

import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.TransitionDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewTreeObserver
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.core.content.ContextCompat
import androidx.core.view.doOnPreDraw
import com.flipos.launcher.data.AppInfo
import com.flipos.launcher.data.AppRepository
import com.flipos.launcher.data.LauncherPrefs
import com.flipos.launcher.data.NotificationCounts
import com.flipos.launcher.data.NotificationDotColor
import com.flipos.launcher.ui.AppGridAdapter
import com.flipos.launcher.ui.DrawerMotion
import com.flipos.launcher.ui.ListRowAdapter
import com.flipos.launcher.ui.PageIndicatorView
import com.flipos.launcher.ui.Row
import com.flipos.launcher.ui.SoftKeyBar
import com.flipos.launcher.ui.WallpaperFrost
import com.flipos.launcher.util.F21HomeKeys
import com.flipos.launcher.util.BackgroundLoader
import com.flipos.launcher.util.launchAppByKey
import kotlin.math.ceil
import kotlin.math.min

/**
 * The "Menu": every non-hidden app, shown as either a 3x3 icon grid or a
 * single-column list (toggled in Settings).
 *
 * The grid pages nine apps at a time: D-pad navigates within a page, row by
 * row, and pressing down off the bottom row (or up off the top row) flips to
 * the next/previous page, tracked by a column of dots to the right. Number
 * keys 1-9 launch the matching position within the current page, echoing the
 * classic feature-phone menu. The list, by contrast, is one continuous,
 * ordinary scroll - no pages, no dots, no number-key shortcuts - since
 * chopping a list into same-sized chunks doesn't carry the same meaning a
 * grid page does and only made scrolling feel choppy.
 *
 * Center/OK opens the focused app. The Options soft key (or long-press) lets
 * the user pin an app to Home, hide it, or uninstall it.
 */
class AppDrawerActivity : AppCompatActivity() {
    private lateinit var screen: AppDrawerScreen

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        screen = AppDrawerScreen(this, null) { finishLegacy() }
        setContentView(screen.create(savedInstanceState))
    }
    private fun finishLegacy() {
        super.finish()
        if (F21HomeKeys.enabled(Build.MODEL, LauncherPrefs(this).getKeyProfile())) overridePendingTransition(0, 0)
    }
    override fun onResume() { super.onResume(); screen.resume() }
    override fun onPause() { screen.pause(); super.onPause() }
    override fun onDestroy() { screen.destroy(); super.onDestroy() }
    override fun onSaveInstanceState(outState: Bundle) { screen.save(outState); super.onSaveInstanceState(outState) }
    override fun finish() { if (::screen.isInitialized) screen.close() else super.finish() }
    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean =
        (::screen.isInitialized && screen.closing) || super.dispatchTouchEvent(event)
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        (::screen.isInitialized && screen.key(event)) || super.dispatchKeyEvent(event)
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        (::screen.isInitialized && screen.keyDown(keyCode, event)) || super.onKeyDown(keyCode, event)
}

/** One implementation serves both the internal Home surface and the old Activity. */
internal class AppDrawerScreen(
    private val activity: AppCompatActivity,
    private val embedded: EmbeddedPanelCallbacks?,
    private val dismiss: () -> Unit,
) : ContextWrapper(activity), LauncherPanel {
    override lateinit var view: View
        private set
    private val window get() = activity.window
    private val layoutInflater get() = activity.layoutInflater
    private var destroyed = false
    private var dismissed = false
    private val isDestroyed get() = destroyed || activity.isDestroyed
    private val isFinishing get() = dismissed || activity.isFinishing


    private lateinit var prefs: LauncherPrefs
    private lateinit var grid: RecyclerView
    private lateinit var titleView: TextView
    private lateinit var gridAdapter: AppGridAdapter
    private lateinit var listAdapter: ListRowAdapter
    private lateinit var softKeys: SoftKeyBar
    private var wallpaperFrost: WallpaperFrost.Controller? = null
    private lateinit var pageIndicator: PageIndicatorView

    private var allApps: List<AppInfo> = emptyList()
    private var currentPageItems: List<AppInfo> = emptyList()
    private var currentPage = 0
    private var listMode = false
    private var gridColumns = GRID_COLUMNS
    private var pageSize = PAGE_SIZE
    private var focusKey: String? = lastFocusKey
    private var boundOnce = false
    private var inputReady = false
    private lateinit var motionContent: View
    override var closing = false
        private set
    private var resumedForMotion = false
    private var animateEntry = false
    private var backgroundTransition: TransitionDrawable? = null
    private var focusTarget = 0
    private var bindingGeneration = 0
    private var pendingAttach: RecyclerView.OnChildAttachStateChangeListener? = null
    private var pendingConfirmKey: String? = null
    private data class CatalogStamp(val generation: Long, val hidden: Set<String>)
    private var renderedStamp: CatalogStamp? = null
    private var loadingStamp: CatalogStamp? = null
    private var loaded = false
    private fun stamp() = CatalogStamp(AppRepository.catalogGeneration(), prefs.getHiddenKeys())
    private var lastBadgePackages: Set<String> = emptySet()
    private var lastBadgesEnabled = true
    private var receiverRegistered = false
    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            // Invalidate the in-progress bind immediately; do not launch a stale
            // position while an app has just been installed or removed.
            AppRepository.invalidateIconCaches()
            refresh()
        }
    }

    /** The accent color applied this onCreate, so [onResume] can detect a change and [recreate]. */
    private var appliedAccentColor: LauncherPrefs.AccentColor? = null

    private val loader = BackgroundLoader()

    override fun create(saved: Bundle?): View {
        val savedInstanceState = saved
        prefs = LauncherPrefs(this)
        AppRepository.startCatalogMonitor(this)
        focusKey = savedInstanceState?.getString(STATE_FOCUS_KEY) ?: focusKey
        val accent = prefs.getAccentColor()
        appliedAccentColor = accent
        if (embedded == null) {
            if (accent.themeOverlayRes != 0) activity.theme.applyStyle(accent.themeOverlayRes, true)
            if (!prefs.isAnimationsEnabled()) activity.theme.applyStyle(R.style.ThemeOverlay_FlipLauncher_NoAnimations, true)
        }
        view = layoutInflater.inflate(R.layout.activity_app_drawer, null)
        if (embedded != null) {
            view.fitsSystemWindows = false
            view.isClickable = true
        }

        motionContent = view.findViewById(R.id.drawer_content)
        grid = view.findViewById(R.id.apps_grid)
        titleView = view.findViewById(R.id.title)
        softKeys = view.findViewById(R.id.soft_keys)
        pageIndicator = view.findViewById(R.id.page_indicator)
        pageIndicator.animateChanges = prefs.isAnimationsEnabled()
        animateEntry = F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile()) &&
            prefs.isAnimationsEnabled() && savedInstanceState == null
        if (animateEntry) {
            // Stable wallpaper and footer; scale the whole measured content plane.
            backgroundTransition = DrawerMotion.background(this, toDrawer = true).also {
                window.setBackgroundDrawable(it)
            }
            pageIndicator.animateChanges = false
            DrawerMotion.prepare(motionContent, DrawerMotion.DRAWER_STYLE)
            // Do not show a half-populated grid over Home while waiting for
            // measurement. Its first real frame starts the content crossfade.
            if (embedded != null) motionContent.alpha = 0f
        } else if (embedded != null) {
            window.setBackgroundDrawableResource(R.color.kai_overlay)
            embedded.enter()
        }

        // The window shows the wallpaper through a translucent overlay (see
        // Theme.FlipLauncher.Drawer); these two would otherwise paint over it
        // with their own solid bar, breaking the edge-to-edge KaiOS look.
        titleView.setBackgroundColor(Color.TRANSPARENT)
        softKeys.setWallpaperBacked()

        // RecyclerView defaults to focusable so it has somewhere to park focus
        // when it's empty. We always have items and manage focus ourselves, and
        // leaving this on means the view itself can get "rescued" into holding
        // focus for a frame whenever a page swap detaches the previously
        // focused child - visible as the whole row/grid highlighting.
        grid.isFocusable = false

        gridAdapter = AppGridAdapter(
            onClick = { if (inputReady) launchAppByKey(it.key) },
            onLongClick = { if (inputReady) showContextMenu(it) },
            // Labels are gone from the grid; mirror the focused app's name
            // where "All Apps" normally sits so it's still identifiable.
            onFocusChanged = { rememberFocus(it) },
            iconSizePercent = prefs.getIconSizePercent(),
            hasNotification = ::hasNotification,
        )
        listAdapter = ListRowAdapter(
            onClick = { pos -> if (inputReady) currentPageItems.getOrNull(pos)?.let { launchAppByKey(it.key) } },
            onLongClick = { pos -> if (inputReady) currentPageItems.getOrNull(pos)?.let { showContextMenu(it) } },
            onFocusChanged = { pos -> currentPageItems.getOrNull(pos)?.let { rememberFocus(it) } },
        )
        grid.itemAnimator = null
        grid.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left == oldRight - oldLeft && bottom - top == oldBottom - oldTop)
                return@addOnLayoutChangeListener
            // RecyclerView cannot reliably rebind row layout params from within
            // its own first layout pass. Run the metric change outside that pass.
            grid.post {
                if (isDestroyed) return@post
                val oldPageSize = pageSize
                updatePageSize()
                if (loaded && (oldPageSize != pageSize || !boundOnce)) bindRestored()
            }
        }

        softKeys.setLabels(null, null, getString(R.string.softkey_options))
        refreshDrawerCenterLabel()
        softKeys.setOnLeftBackClick { close() }
        softKeys.setOnCenterClick { openFocused() }
        softKeys.setOnRightClick { optionsForFocused() }
        return view
    }

    private fun refreshDrawerCenterLabel() {
        val openLabel = getString(R.string.softkey_open)
        val f21 = F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile())
        // The F21 has a dedicated physical OK key; keep the blank center touch target.
        softKeys.setCenterPlainLabel(if (f21) null else openLabel.uppercase(),
            invisibleActionLabel = if (f21) openLabel else null)
    }

    override fun resume() {
        resumedForMotion = true
        refreshDrawerCenterLabel()
        softKeys.refreshKeyProfile()
        if (prefs.getAccentColor() != appliedAccentColor) {
            activity.recreate()
            return
        }
        // Icon size may have changed in Settings while backgrounded; push it to
        // the grid adapter and recompute page metrics before rebinding.
        if (F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile())) {
            val controller = wallpaperFrost ?: WallpaperFrost.Controller(softKeys, true).also { wallpaperFrost = it }
            controller.start()
        } else {
            wallpaperFrost?.stop()
            wallpaperFrost = null
        }
        if (!receiverRegistered) {
            ContextCompat.registerReceiver(this, packageReceiver, IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED); addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
        }
        val sizePercent = prefs.getIconSizePercent()
        gridAdapter.setIconSizePercent(sizePercent)
        listAdapter.setDrawerListScale(sizePercent)
        val oldPageSize = pageSize
        val modeChanged = applyViewMode()
        updatePageSize()
        val badgePackages = NotificationCounts.packagesWithNotifications
        val badgesEnabled = prefs.isIconNotificationDotEnabled()
        val badgesChanged = badgePackages != lastBadgePackages || badgesEnabled != lastBadgesEnabled
        lastBadgePackages = badgePackages
        lastBadgesEnabled = badgesEnabled
        if (loaded && renderedStamp == stamp()) {
            if (modeChanged || oldPageSize != pageSize || badgesChanged) {
                if (badgesChanged && !listMode) gridAdapter.notifyDataSetChanged()
                bindRestored()
            }
        } else {
            val wanted = stamp()
            val cached = AppRepository.peekVisibleApps(this, prefs)
            if (cached != null && stamp() == wanted) {
                renderedStamp = wanted
                allApps = cached
                loaded = true
                bindWhenMeasured()
            } else refresh()
        }
    }

    override fun close() {
        if (closing || isFinishing) return
        if (::motionContent.isInitialized && resumedForMotion && inputReady &&
            F21HomeKeys.enabled(Build.MODEL, prefs.getKeyProfile()) && prefs.isAnimationsEnabled()) {
            closing = true
            inputReady = false
            pendingConfirmKey = null
            val background = backgroundTransition
            if (background != null) background.reverseTransition(DrawerMotion.EXIT_MS.toInt())
            else DrawerMotion.background(this, toDrawer = false).let {
                window.setBackgroundDrawable(it)
                it.startTransition(DrawerMotion.EXIT_MS.toInt())
            }
            embedded?.exit()
            if (embedded != null) DrawerMotion.exitOverlay(motionContent, DrawerMotion.DRAWER_STYLE, ::finishNow)
            else DrawerMotion.exit(motionContent, DrawerMotion.DRAWER_STYLE, ::finishNow)
        } else finishNow()
    }

    private fun finishNow() {
        if (isFinishing || isDestroyed) return
        dismissed = true
        dismiss()
    }

    override fun pause() {
        resumedForMotion = false
        animateEntry = false
        if (closing) {
            // finish has already been requested during the motion's tail.
            // Do not cancel or reset its visible closing transform in onPause.
            if (!isFinishing) finishNow()
        } else {
            if (::motionContent.isInitialized) DrawerMotion.reset(motionContent)
            if (backgroundTransition != null) {
                window.setBackgroundDrawableResource(R.color.kai_overlay)
                backgroundTransition = null
            }
            if (::pageIndicator.isInitialized) pageIndicator.animateChanges = prefs.isAnimationsEnabled()
            embedded?.enter()
        }
        wallpaperFrost?.stop()
        pendingConfirmKey = null
        if (receiverRegistered) unregisterReceiver(packageReceiver)
        receiverRegistered = false
    }

    override fun save(out: Bundle) {
        out.putString(STATE_FOCUS_KEY, focusKey)
    }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        clearPendingAttach()
        loader.cancel()
        if (::motionContent.isInitialized) motionContent.animate().cancel()
    }

    /** Swap layout manager/adapter to match the current Launcher Settings choice. */
    private fun applyViewMode(): Boolean {
        val wantList = prefs.isDrawerListViewEnabled()
        if (wantList == listMode && grid.adapter != null) return false
        listMode = wantList
        // Page metrics differ between grid and list; start from the top so focus
        // and the dot indicator don't land on a now-nonexistent page.
        currentPage = 0
        updatePageSize()
        grid.layoutManager = if (listMode) LinearLayoutManager(this) else GridLayoutManager(this, gridColumns)
        grid.adapter = if (listMode) listAdapter else gridAdapter
        return true
    }

    private fun updatePageSize() {
        if (listMode) {
            pageSize = PAGE_SIZE
            return
        }
        val gridWidth = grid.width
        val gridHeight = grid.height
        if (gridWidth <= 0 || gridHeight <= 0) return

        gridColumns = GRID_COLUMNS
        val contentWidth = gridWidth - grid.paddingStart - grid.paddingEnd
        val contentHeight = gridHeight - grid.paddingTop - grid.paddingBottom
        val density = resources.displayMetrics.density
        val fitIconPx = AppGridAdapter.baseFitIconPx(contentWidth, contentHeight, gridColumns, density)
        val desiredIconPx = fitIconPx * prefs.getIconSizePercent() / 100
        val itemHeightPx = desiredIconPx + (AppGridAdapter.ITEM_OVERHEAD_DP * density).toInt()
        val rows = (contentHeight / itemHeightPx.coerceAtLeast(1)).coerceAtLeast(3)
        pageSize = gridColumns * rows
        // Below the floor of 3 rows, the icon-size clamp (not this page-size
        // math) is what actually keeps the grid from overflowing - it shrinks
        // icons to fit instead of forcing fewer, undersized rows.
        gridAdapter.setGridMetrics(contentWidth, contentHeight, gridColumns, rows)
    }

    private fun refresh() {
        val wanted = stamp()
        if (loadingStamp == wanted) return
        loadingStamp = wanted
        inputReady = false
        pendingConfirmKey = null
        loader.load(
            produce = { runCatching { AppRepository.getVisibleApps(this, prefs) }.getOrNull() },
            consume = { apps ->
                if (isDestroyed) return@load
                loadingStamp = null
                // An invalidation while PM was working must not install stale data.
                if (stamp() != wanted) {
                    refresh()
                    return@load
                }
                if (apps == null) {
                    if (!loaded) { loaded = true; allApps = emptyList() }
                    bindWhenMeasured()
                    return@load
                }
                renderedStamp = wanted
                allApps = apps
                loaded = true
                bindWhenMeasured()
            },
        )
    }

    /**
     * A warm catalog is ready for the first frame, but row geometry is not.
     * Cancel one pre-draw only if necessary, then bind exact measured dimensions.
     * This prevents the fallback 61dp icons/105px rows that would otherwise
     * appear in a measured 100% grid before RecyclerView can rebind.
     */
    private fun bindWhenMeasured() {
        if (grid.width > 0 && grid.height > 0) {
            updatePageSize()
            bindRestored()
            return
        }
        val listener = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (isDestroyed || boundOnce) {
                    grid.viewTreeObserver.removeOnPreDrawListener(this)
                    return true
                }
                if (grid.width <= 0 || grid.height <= 0) return true
                grid.viewTreeObserver.removeOnPreDrawListener(this)
                updatePageSize()
                bindRestored()
                grid.requestLayout()
                // The next layout draws the already measured rows. Avoid
                // showing an incomplete first frame or stretching in-place.
                return false
            }
        }
        grid.viewTreeObserver.addOnPreDrawListener(listener)
    }

    /** Restore the specific component, not a recycled position or app label. */
    private fun bindRestored() {
        val previous = currentPage * pageSize + focusTarget
        val found = focusKey?.let { key -> allApps.indexOfFirst { it.key == key } } ?: -1
        val absolute = if (found >= 0) found else previous.coerceIn(0, (allApps.size - 1).coerceAtLeast(0))
        if (listMode) bindList(absolute) else bindPage(absolute / pageSize, absolute % pageSize)
    }

    private fun rememberFocus(app: AppInfo) {
        if (!inputReady) return
        focusTarget = currentPageItems.indexOfFirst { it.key == app.key }.takeIf { it >= 0 } ?: focusTarget
        focusKey = app.key
        lastFocusKey = app.key
        titleView.text = app.label
    }

    private fun startBind(): Int {
        boundOnce = true
        inputReady = false
        pendingConfirmKey = null
        clearPendingAttach()
        return ++bindingGeneration
    }

    private fun finishBind(generation: Int, target: Int) {
        grid.post {
            if (generation != bindingGeneration || isDestroyed) return@post
            val app = currentPageItems.getOrNull(target)
            if (app != null) {
                focusTarget = target
                focusKey = app.key
                lastFocusKey = app.key
                titleView.text = app.label
                focusItemAt(target)
            } else {
                titleView.setText(R.string.title_all_apps)
                focusKey = null
            }
            // Ensure the first layout containing the actual icon views has
            // completed before animating. No PM query or icon palette work begins here.
            grid.doOnPreDraw {
                if (generation != bindingGeneration || isDestroyed) return@doOnPreDraw
                inputReady = true
                if (animateEntry) {
                    animateEntry = false
                    motionContent.postOnAnimation {
                        if (!closing && resumedForMotion && !isDestroyed && !isFinishing) {
                            backgroundTransition?.startTransition(DrawerMotion.DURATION_MS.toInt())
                            if (embedded != null) {
                                embedded.enter()
                                // Full content reveal accompanies the outgoing
                                // Home content, keeping both planes continuous.
                            }
                            DrawerMotion.enter(motionContent)
                        }
                        pageIndicator.animateChanges = prefs.isAnimationsEnabled()
                    }
                }
            }
            grid.invalidate()
        }
    }

    private fun hasNotification(app: AppInfo): Boolean =
        prefs.isIconNotificationDotEnabled() && NotificationCounts.packagesWithNotifications.contains(app.packageName)

    private fun totalPages(): Int =
        if (allApps.isEmpty()) 1 else ceil(allApps.size / pageSize.toDouble()).toInt()

    /** Bind the full app list in one go - no pages, no dots, just a normal scroll. */
    private fun bindList(focusPosition: Int? = null) {
        val generation = startBind()
        currentPage = 0
        currentPageItems = allApps
        listAdapter.submit(
            currentPageItems.map {
                Row(
                    id = it.key,
                    title = it.label,
                    icon = it.icon,
                    keepWhiteTitle = true,
                    badgeColor = if (hasNotification(it)) NotificationDotColor.forIcon(it.key, it.icon) else null,
                )
            },
        )
        pageIndicator.visibility = View.GONE
        finishBind(generation, focusPosition?.coerceIn(0, (currentPageItems.size - 1).coerceAtLeast(0)) ?: 0)
    }

    /** Swap the grid's contents to [page] and re-sync the dot indicator. */
    private fun bindPage(page: Int, focusPosition: Int? = null) {
        val generation = startBind()
        currentPage = page.coerceIn(0, totalPages() - 1)
        val start = currentPage * pageSize
        val end = min(start + pageSize, allApps.size)
        currentPageItems = if (start < end) allApps.subList(start, end) else emptyList()
        gridAdapter.submit(currentPageItems)
        val pages = totalPages()
        pageIndicator.visibility = if (pages > 1) View.VISIBLE else View.GONE
        pageIndicator.setPageCount(pages)
        pageIndicator.setCurrentPage(currentPage)
        finishBind(generation, focusPosition?.coerceIn(0, (currentPageItems.size - 1).coerceAtLeast(0)) ?: 0)
    }

    /**
     * Focuses the row/icon at [target], waiting for it to attach first if
     * needed. A page swap can land on a row far enough down that the layout
     * pass hasn't created its view yet - findViewByPosition would silently
     * return null right after [bindPage], the requestFocus() would no-op, and
     * Android would "rescue" focus onto whatever view happens to be visible
     * (the top row) instead of leaving the request pending.
     */
    private fun clearPendingAttach() {
        pendingAttach?.let { grid.removeOnChildAttachStateChangeListener(it) }
        pendingAttach = null
    }

    private fun requestItemFocus(item: View) {
        // A retained Home Activity may remain in touch mode after opening
        // the drawer. In that mode normal focusable rows decline requestFocus;
        // the logical title advances but the focused-state outline is absent.
        // Only the embedded drawer opts its own rows into touch-mode focus.
        if (embedded != null) item.isFocusableInTouchMode = true
        item.requestFocus()
    }

    private fun focusItemAt(target: Int) {
        val lm = grid.layoutManager ?: return
        clearPendingAttach()
        focusTarget = target
        currentPageItems.getOrNull(target)?.let {
            focusKey = it.key
            lastFocusKey = it.key
            titleView.text = it.label
        }
        lm.findViewByPosition(target)?.let {
            requestItemFocus(it)
            return
        }
        val generation = bindingGeneration
        val listener = object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(view: View) {
                if (generation != bindingGeneration || grid.getChildAdapterPosition(view) != target) return
                clearPendingAttach()
                requestItemFocus(view)
            }
            override fun onChildViewDetachedFromWindow(view: View) = Unit
        }
        pendingAttach = listener
        grid.addOnChildAttachStateChangeListener(listener)
        grid.scrollToPosition(target)
    }

    /** Flip to [page], keeping the focused column and landing on the matching row. */
    private fun goToPage(page: Int, landOnLastRow: Boolean) {
        if (page < 0 || page >= totalPages()) return
        val column = focusedPosition() % gridColumns
        bindPage(page, focusPosition = if (landOnLastRow) lastRowStartForPage(page) + column else column)
    }

    private fun lastRowStartForPage(page: Int): Int {
        val count = min(pageSize, allApps.size - page * pageSize).coerceAtLeast(1)
        return ((count - 1) / gridColumns) * gridColumns
    }

    /**
     * Moves focus up/down by [rowDelta] rows (sign = direction, magnitude grows
     * while a key is held) within the current grid page, landing on the same
     * column. Only flips to the next/previous page once the step would carry
     * focus past the bottom/top row, instead of every press.
     */
    private fun moveFocusByRow(rowDelta: Int) {
        val itemCount = currentPageItems.size
        if (itemCount == 0) return
        val position = focusedPosition()
        val row = position / gridColumns
        val column = position % gridColumns
        val lastRow = (itemCount - 1) / gridColumns
        val targetRow = row + rowDelta
        when {
            targetRow < 0 -> goToPage(currentPage - 1, landOnLastRow = true)
            targetRow > lastRow -> goToPage(currentPage + 1, landOnLastRow = false)
            else -> {
                val target = (targetRow * gridColumns + column).coerceAtMost(itemCount - 1)
                focusItemAt(target)
            }
        }
    }

    /**
     * Moves focus left/right by [delta] cells (sign = direction, magnitude grows
     * while a key is held) within the grid, treating the page as a single
     * sequence so that moving right off the end of a row lands on the next row
     * (and left off the start lands on the previous one). Moving past the page's
     * first/last cell flips to the adjacent page.
     */
    private fun moveFocusByColumn(delta: Int) {
        val itemCount = currentPageItems.size
        if (itemCount == 0) return
        val target = focusedPosition() + delta
        when {
            target < 0 -> {
                val prev = currentPage - 1
                if (prev < 0) return
                val prevCount = min(pageSize, allApps.size - prev * pageSize)
                bindPage(prev, focusPosition = prevCount - 1)
            }
            target >= itemCount -> {
                if (currentPage + 1 < totalPages()) bindPage(currentPage + 1, focusPosition = 0)
            }
            else -> focusItemAt(target)
        }
    }

    /** Moves focus up/down by [delta] rows (sign = direction, magnitude grows
     * while a key is held) in the (unpaged) list view, clamped to the ends. */
    private fun moveFocusLinear(delta: Int) {
        val itemCount = currentPageItems.size
        if (itemCount == 0) return
        val target = (focusedPosition() + delta).coerceIn(0, itemCount - 1)
        focusItemAt(target)
    }

    // --------------------------------------------------------------- Actions

    private fun focusedPosition(): Int {
        val child = grid.focusedChild ?: return focusTarget
        val pos = grid.getChildAdapterPosition(child)
        return if (pos == RecyclerView.NO_POSITION || pendingAttach != null) focusTarget else pos
    }

    private fun openFocused() {
        if (!inputReady) return
        currentPageItems.getOrNull(focusedPosition())?.let { launchAppByKey(it.key) }
    }

    private fun optionsForFocused() {
        if (!inputReady) return
        currentPageItems.getOrNull(focusedPosition())?.let { showContextMenu(it) }
    }

    private data class ContextItem(val label: String, val action: () -> Unit)

    private fun showContextMenu(app: AppInfo) {
        if (isFinishing || isDestroyed) return
        val items = mutableListOf(
            ContextItem(getString(R.string.ctx_open)) { launchAppByKey(app.key) },
            ContextItem(getString(R.string.ctx_add_home)) { addToHome(app) },
            ContextItem(getString(R.string.ctx_hide)) { hideApp(app) },
            ContextItem(getString(R.string.ctx_change_icon)) { changeIcon(app) },
        )
        if (prefs.getIconOverride(app.key) != null) {
            items.add(ContextItem(getString(R.string.ctx_reset_icon)) { resetIcon(app) })
        }
        val wrapEnabled = prefs.isIconWrapEnabled(app.key)
        items.add(
            ContextItem(getString(if (wrapEnabled) R.string.ctx_disable_wrap else R.string.ctx_enable_wrap)) {
                toggleIconWrap(app, !wrapEnabled)
            },
        )
        items.add(ContextItem(getString(R.string.ctx_uninstall)) { uninstallApp(app) })

        val titleView = layoutInflater.inflate(R.layout.dialog_app_context_title, null).apply {
            findViewById<TextView>(R.id.dialog_title_label).text = app.label
            findViewById<TextView>(R.id.dialog_title_package).text = app.packageName
        }
        AlertDialog.Builder(this)
            .setCustomTitle(titleView)
            .setItems(items.map { it.label }.toTypedArray()) { _, which -> items[which].action() }
            .show()
    }

    private fun changeIcon(app: AppInfo) {
        startActivity(Intent(this, IconPickerActivity::class.java).putExtra(IconPickerActivity.EXTRA_APP_KEY, app.key))
    }

    private fun resetIcon(app: AppInfo) {
        prefs.clearIconOverride(app.key)
        Toast.makeText(this, R.string.icon_picker_reset, Toast.LENGTH_SHORT).show()
        refresh()
    }

    private fun toggleIconWrap(app: AppInfo, enabled: Boolean) {
        prefs.setIconWrapEnabled(app.key, enabled)
        refresh()
    }

    private fun addToHome(app: AppInfo) {
        val current = prefs.getShortcuts()
        when {
            current.contains(app.key) ->
                Toast.makeText(this, R.string.toast_already_on_home, Toast.LENGTH_SHORT).show()
            current.size >= LauncherPrefs.MAX_SHORTCUTS ->
                Toast.makeText(this, R.string.home_full, Toast.LENGTH_SHORT).show()
            else -> {
                prefs.addShortcut(app.key)
                Toast.makeText(this, R.string.toast_added_to_home, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun hideApp(app: AppInfo) {
        prefs.setHidden(app.key, true)
        Toast.makeText(this, getString(R.string.toast_app_hidden, app.label), Toast.LENGTH_SHORT).show()
        refresh()
    }

    private fun uninstallApp(app: AppInfo) {
        try {
            startActivity(
                Intent(
                    Intent.ACTION_DELETE,
                    Uri.fromParts("package", app.packageName, null),
                ),
            )
        } catch (e: Exception) {
            Toast.makeText(this, R.string.toast_uninstall_failed, Toast.LENGTH_SHORT).show()
        }
    }

    // ----------------------------------------------------------- Key handling

    override fun key(event: KeyEvent): Boolean {
        if (closing) return true
        if (::softKeys.isInitialized && softKeys.dispatchF21MenuKeys(event)) return true
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER) {
            if (!inputReady) { pendingConfirmKey = null; return true }
            when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    if (event.repeatCount == 0) pendingConfirmKey = currentPageItems.getOrNull(focusedPosition())?.key
                    else if (event.isLongPress && pendingConfirmKey != null) {
                        val key = pendingConfirmKey
                        pendingConfirmKey = null
                        currentPageItems.firstOrNull { it.key == key }?.let { showContextMenu(it) }
                    }
                }
                KeyEvent.ACTION_UP -> {
                    val key = pendingConfirmKey
                    pendingConfirmKey = null
                    // A focus/layout/package change between down and up cancels OK.
                    if (!event.isCanceled && key != null && key == currentPageItems.getOrNull(focusedPosition())?.key)
                        launchAppByKey(key)
                }
            }
            return true
        }
        if (event.keyCode in listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) {
            if (event.action == KeyEvent.ACTION_DOWN && inputReady) {
                pendingConfirmKey = null
                keyDown(event.keyCode, event)
            }
            return true
        }
        return false
    }

    override fun keyDown(keyCode: Int, event: KeyEvent): Boolean {
        // Guard auto-repeat only for keys that must act once per press (launching
        // an app, soft-key actions). Movement keys intentionally honor auto-repeat
        // so holding the D-pad rolls through the grid/list and picks up speed.
        if (event.repeatCount > 0 && isRepeatGuardedKey(keyCode)) return true
        val step = repeatStep(event)
        if (!inputReady && (keyCode in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 ||
                keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_SOFT_RIGHT)) return true
        when (keyCode) {
            in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> {
                // Only the grid has a fixed nine-per-page shape for this
                // feature-phone shortcut to map onto; the list just scrolls.
                if (!listMode) {
                    currentPageItems.getOrNull(keyCode - KeyEvent.KEYCODE_1)?.let { launchAppByKey(it.key) }
                }
                return true
            }
            // Handled explicitly (rather than left to view focus search) so a
            // page flip only happens once focus is already on the bottom/top row.
            KeyEvent.KEYCODE_DPAD_DOWN -> { if (listMode) moveFocusLinear(step) else moveFocusByRow(step); return true }
            KeyEvent.KEYCODE_DPAD_UP -> { if (listMode) moveFocusLinear(-step) else moveFocusByRow(-step); return true }
            // In the grid, left/right wrap across rows (and pages) instead of
            // stopping at a row edge; the list has no columns to move between.
            KeyEvent.KEYCODE_DPAD_RIGHT -> { if (!listMode) { moveFocusByColumn(step); return true } }
            KeyEvent.KEYCODE_DPAD_LEFT -> { if (!listMode) { moveFocusByColumn(-step); return true } }
            KeyEvent.KEYCODE_SOFT_LEFT -> { close(); return true }
            KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.KEYCODE_MENU -> { optionsForFocused(); return true }
        }
        return false
    }

    private fun isRepeatGuardedKey(keyCode: Int): Boolean = when (keyCode) {
        in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9,
        KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.KEYCODE_MENU -> true
        else -> false
    }

    /**
     * Grows the per-press movement step the longer a D-pad key is held, so the
     * grid/list rolls and accelerates instead of creeping one cell per tick.
     * The first few auto-repeats stay at one step for precise short holds, then
     * ramp up for long presses. [KeyEvent.repeatCount] is 0 on the initial press
     * and increments on each auto-repeat.
     */
    private fun repeatStep(event: KeyEvent): Int = when {
        event.repeatCount >= 16 -> 4
        event.repeatCount >= 9 -> 3
        event.repeatCount >= 4 -> 2
        else -> 1
    }

    companion object {
        private const val GRID_COLUMNS = 3
        private const val PAGE_SIZE = 9
        private const val STATE_FOCUS_KEY = "drawer_focus_key"
        private var lastFocusKey: String? = null
    }
}
