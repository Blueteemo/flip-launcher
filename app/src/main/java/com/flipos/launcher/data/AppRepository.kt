package com.flipos.launcher.data

import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Build
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Reads launchable apps and individual activities from [PackageManager] and
 * resolves the launch intents the launcher fires. Drawer snapshots are process-
 * local and invalidated on packages, locale, density and icon preference changes.
 */
object AppRepository {

    /**
     * Memoizes the shaped/wrapped icon bitmap per (component + override + pack +
     * shape + background + density), so a re-query doesn't re-run the whole
     * Palette + multi-bitmap render pipeline for every app. Stores bitmaps (not
     * Drawables) and re-wraps a fresh [BitmapDrawable] per request so callers get
     * independent bounds. Cleared via [invalidateIconCaches] on icon/pack/package
     * changes.
     */
    private const val ICON_CACHE_SIZE = 400
    private data class CachedIcon(val bitmap: android.graphics.Bitmap, val mask: LauncherPrefs.IconShape)
    private data class ResolvedIcon(val drawable: Drawable, val mask: LauncherPrefs.IconShape)
    private val renderedIconCache = LruCache<String, CachedIcon>(ICON_CACHE_SIZE)

    private data class CatalogKey(val generation: Long, val configuration: String, val dpi: Int)
    private data class Catalog(val key: CatalogKey, val entries: List<AppInfo>)
    private val generation = AtomicLong()
    @Volatile private var catalog: Catalog? = null
    private val catalogBuildLock = Any()
    private val prewarmExecutor = Executors.newSingleThreadExecutor()
    private val warming = AtomicBoolean(false)
    private val listening = AtomicBoolean(false)

    /** Observe packages even while Home is paused behind another Activity. */
    fun startCatalogMonitor(context: Context) {
        if (!listening.compareAndSet(false, true)) return
        val app = context.applicationContext
        try {
            ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    invalidateIconCaches()
                    if (intent?.action == Intent.ACTION_PACKAGE_REMOVED &&
                        !intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) {
                        intent.data?.schemeSpecificPart?.let { LauncherPrefs(app).pruneIconOverridesForPackage(it) }
                    }
                }
            }, IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED); addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
        } catch (_: Exception) { listening.set(false) }
    }

    fun catalogGeneration(): Long = generation.get()

    @Suppress("DEPRECATION")
    private fun catalogKey(context: Context): CatalogKey = CatalogKey(
        generation.get(), context.resources.configuration.locale.toLanguageTag(),
        context.resources.displayMetrics.densityDpi,
    )

    /** Warm PM/bitmap/Palette work while the home screen is idle, not as part of the fade. */
    fun prewarmDrawer(context: Context) {
        startCatalogMonitor(context)
        if (catalog?.key == catalogKey(context) || !warming.compareAndSet(false, true)) return
        val app = context.applicationContext
        prewarmExecutor.execute {
            try { drawerCatalog(app, context.resources) } catch (_: Exception) { /* retry on open */ }
            finally { warming.set(false) }
        }
    }

    private fun drawerCatalog(context: Context, resources: android.content.res.Resources = context.resources): List<AppInfo> {
        val requested = CatalogKey(generation.get(), resources.configuration.locale.toLanguageTag(), resources.displayMetrics.densityDpi)
        catalog?.takeIf { it.key == requested }?.let { return it.entries }
        // A single slow build is shared between the home prewarm and first drawer.
        // Never acquire this worker lock from a main-thread invalidation.
        synchronized(catalogBuildLock) {
            catalog?.takeIf { it.key == requested }?.let { return it.entries }
            val entries = getAllApps(context)
            entries.forEach { NotificationDotColor.forIcon(it.key, it.icon) }
            if (generation.get() == requested.generation) catalog = Catalog(requested, entries)
            return entries
        }
    }

    /**
     * Clears every icon-related cache. Call after any change that alters how
     * icons look (icon shape/pack/override/background prefs) or which apps exist
     * (package add/remove/replace).
     */
    fun invalidateIconCaches() {
        generation.incrementAndGet()
        catalog = null
        renderedIconCache.evictAll()
        NotificationDotColor.clear()
        IconPackRepository.clearCaches()
    }

    /** Every launchable app except this launcher itself, sorted by label. */
    @Suppress("DEPRECATION") // int-flags overload kept for minSdk 21 compatibility
    fun getAllApps(context: Context): List<AppInfo> {
        val pm = context.packageManager
        val prefs = LauncherPrefs(context)
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val self = context.packageName
        return pm.queryIntentActivities(intent, 0)
            .asSequence()
            .mapNotNull { ri ->
                val ai = ri.activityInfo ?: return@mapNotNull null
                // Settings is accessed from Home; never surface a duplicate
                // launcher entry in our own drawer.
                if (ai.packageName == self) return@mapNotNull null
                val key = ComponentName(ai.packageName, ai.name).flattenToString()
                val resolved = resolveIcon(context, prefs, key) { ri.loadIcon(pm) }
                AppInfo(
                    label = ri.loadLabel(pm).toString(),
                    packageName = ai.packageName,
                    activityName = ai.name,
                    icon = resolved.drawable,
                    iconMaskShape = resolved.mask,
                )
            }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    /** Return a ready snapshot without querying PM, loading icons or blocking on
     * the background build lock. Used to bind the first drawer frame. */
    fun peekVisibleApps(context: Context, prefs: LauncherPrefs): List<AppInfo>? {
        val ready = catalog?.takeIf { it.key == catalogKey(context) } ?: return null
        return cloneVisibleApps(context, ready.entries, prefs)
    }

    /** Apps shown to the user (hidden ones removed). Slow path runs off main. */
    fun getVisibleApps(context: Context, prefs: LauncherPrefs): List<AppInfo> =
        cloneVisibleApps(context, drawerCatalog(context), prefs)

    private fun cloneVisibleApps(context: Context, apps: List<AppInfo>, prefs: LauncherPrefs): List<AppInfo> {
        val hidden = prefs.getHiddenKeys()
        return apps.filter { it.key !in hidden }.map { app ->
            // A drawable cannot have two View callbacks/bounds; consumers get
            // independent instances while reusing the cached bitmap/state.
            val copy = app.icon.constantState?.newDrawable(context.resources)?.mutate() ?: app.icon
            app.copy(icon = copy)
        }
    }

    /**
     * Every launchable, exported activity declared by [packageName] — the source
     * for the activity picker, so a shortcut can target a deep screen rather than
     * only an app's main entry point.
     */
    fun getActivities(context: Context, packageName: String): List<AppInfo> {
        val pm = context.packageManager
        val prefs = LauncherPrefs(context)
        return try {
            @Suppress("DEPRECATION")
            val info = pm.getPackageInfo(packageName, PackageManager.GET_ACTIVITIES)
            (info.activities ?: emptyArray()).asSequence()
                .filter { it.exported && it.enabled }
                .map { ai ->
                    val key = ComponentName(packageName, ai.name).flattenToString()
                    val resolved = resolveIcon(context, prefs, key) { ai.loadIcon(pm) }
                    AppInfo(
                        label = ai.loadLabel(pm).toString(),
                        packageName = packageName,
                        activityName = ai.name,
                        icon = resolved.drawable,
                        iconMaskShape = resolved.mask,
                    )
                }
                .sortedBy { it.activityName }
                .toList()
        } catch (e: PackageManager.NameNotFoundException) {
            emptyList()
        }
    }

    /**
     * Resolve a stored shortcut [key] (any activity component) to a displayable
     * [AppInfo], or null if it no longer exists.
     */
    fun resolveComponent(context: Context, key: String): AppInfo? {
        val component = ComponentName.unflattenFromString(key) ?: return null
        val pm = context.packageManager
        val prefs = LauncherPrefs(context)
        return try {
            @Suppress("DEPRECATION")
            val ai = pm.getActivityInfo(component, 0)
            val resolved = resolveIcon(context, prefs, key) { ai.loadIcon(pm) }
            AppInfo(
                label = ai.loadLabel(pm).toString(),
                packageName = component.packageName,
                activityName = component.className,
                icon = resolved.drawable,
                iconMaskShape = resolved.mask,
            )
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }
    }

    /**
     * Swaps in a per-app icon override if one is set, else the active icon
     * pack's mapping for [componentKey] if it has one, else [fallback] — then
     * masks the result into the user's chosen icon shape. The shaped result is
     * memoized in [renderedIconCache]; the raw/unshaped path isn't cached since
     * those drawables come straight from PM per query anyway.
     */
    private fun resolveIcon(context: Context, prefs: LauncherPrefs, componentKey: String, fallback: () -> Drawable): ResolvedIcon {
        val shape = prefs.getIconShape()
        val wrapEnabled = prefs.isIconWrapEnabled(componentKey)
        if (!wrapEnabled || shape == LauncherPrefs.IconShape.NONE) {
            return ResolvedIcon(rawIcon(context, prefs, componentKey, fallback()), LauncherPrefs.IconShape.NONE)
        }
        val legacyBg = prefs.isLegacyIconBackgroundEnabled()
        val cacheKey = iconCacheKey(context, prefs, componentKey, shape, legacyBg)
        renderedIconCache.get(cacheKey)?.let { return ResolvedIcon(BitmapDrawable(context.resources, it.bitmap), it.mask) }

        val raw = rawIcon(context, prefs, componentKey, fallback())
        val rendered = IconShapeRenderer.render(
            context = context,
            source = raw,
            shape = shape,
            wrapEnabled = true,
            legacyBackgroundEnabled = legacyBg,
        )
        val adaptive = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && raw is AdaptiveIconDrawable
        val mask = IconShapeGeometry.renderedMask(shape, wrapEnabled, adaptive, legacyBg)
        (rendered as? BitmapDrawable)?.bitmap?.let { renderedIconCache.put(cacheKey, CachedIcon(it, mask)) }
        return ResolvedIcon(rendered, mask)
    }

    private fun iconCacheKey(
        context: Context,
        prefs: LauncherPrefs,
        componentKey: String,
        shape: LauncherPrefs.IconShape,
        legacyBg: Boolean,
    ): String {
        val override = prefs.getIconOverride(componentKey)
        val pack = prefs.getActiveIconPack()
        val dpi = context.resources.displayMetrics.densityDpi
        return "$componentKey|ovr=${override?.first}:${override?.second}|pack=$pack|shape=$shape|bg=$legacyBg|dpi=$dpi"
    }

    private fun rawIcon(context: Context, prefs: LauncherPrefs, componentKey: String, fallback: Drawable): Drawable {
        val override = prefs.getIconOverride(componentKey) ?: packageIconOverride(context, prefs, componentKey)
        override?.let { (pack, name) ->
            val drawable = if (pack == BuiltInIcons.PACK_ID) {
                BuiltInIcons.loadIcon(context, name)
            } else {
                IconPackRepository.loadIcon(context, pack, name)
            }
            drawable?.let { return it }
        }
        val activePack = prefs.getActiveIconPack() ?: return fallback
        val name = IconPackRepository.iconNameFor(context, activePack, componentKey) ?: return fallback
        return IconPackRepository.loadIcon(context, activePack, name) ?: fallback
    }

    /**
     * Falls back to the icon override set on the app's main entry point, so an
     * activity picked via [ActivityPickerActivity] (a deep screen, not the app's
     * main icon) still picks up a custom icon when used as a Home shortcut.
     */
    private fun packageIconOverride(context: Context, prefs: LauncherPrefs, componentKey: String): Pair<String, String>? {
        val packageName = ComponentName.unflattenFromString(componentKey)?.packageName ?: return null
        val mainKey = context.packageManager.getLaunchIntentForPackage(packageName)?.component?.flattenToString()
            ?: return null
        if (mainKey == componentKey) return null
        return prefs.getIconOverride(mainKey)
    }

    /**
     * Intent that launches the activity identified by [key]. Uses a bare explicit
     * component (no MAIN/LAUNCHER category) so it works for any exported activity,
     * not just an app's home-screen entry.
     */
    fun launchIntentFor(key: String): Intent? {
        val component = ComponentName.unflattenFromString(key) ?: return null
        // RESET_TASK_IF_NEEDED used to ride along with NEW_TASK here, but combined
        // with our own same-affinity activities (e.g. Launcher Settings, which is
        // exported so it can appear in the drawer) it makes the system swallow the
        // launch instead of pushing the activity onto the current task.
        return Intent()
            .setComponent(component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
