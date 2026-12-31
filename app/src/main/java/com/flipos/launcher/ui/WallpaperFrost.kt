package com.flipos.launcher.ui

import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Build
import android.util.AtomicFile
import android.util.DisplayMetrics
import android.view.View
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.flipos.launcher.R
import com.flipos.launcher.util.FrostPixels
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream

/** Static frost from only an image selected by the user in the launcher.
 * Never reads the system wallpaper, requests storage access or runs a service.
 */
internal object WallpaperFrost {
    private const val CACHE_NAME = "selected-wallpaper-frost.bin"
    private const val MAGIC = 0x46524F32
    private const val MAX_SOURCE_SIDE = 2048
    private val cacheLock = Any()
    private data class SharedBackdrop(val key: FrostPixels.Key, val bitmap: Bitmap)
    // The small decoded thumbnail is reused across Home, Drawer and Control
    // Center windows. It remains read-only; old keys age out when no view holds them.
    @Volatile private var sharedBackdrop: SharedBackdrop? = null

    data class Screen(val width: Int, val height: Int, val densityDpi: Int) {
        fun key(id: Int) = FrostPixels.Key(id, width, height, densityDpi)
    }

    @Suppress("DEPRECATION")
    fun screen(context: Context): Screen {
        val metrics = DisplayMetrics()
        (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        return Screen(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
    }

    fun decodeResource(context: Context, resId: Int): Bitmap =
        decodeStream { context.resources.openRawResource(resId) }

    fun decodeSelected(context: Context, uri: Uri): Bitmap {
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val size = FrostPixels.fit(info.size.width, info.size.height, MAX_SOURCE_SIDE)
                decoder.setTargetSize(size.width, size.height)
            }
        }
        return decodeStream { context.contentResolver.openInputStream(uri) ?: error("No image") }
    }

    private fun decodeStream(open: () -> InputStream): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_SOURCE_SIDE) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return open().use { BitmapFactory.decodeStream(it, null, opts) } ?: error("Invalid image")
    }

    /** Must run off the UI thread. Only the system (home) wallpaper is selected on API 24+. */
    fun setSelectedWallpaper(context: Context, screen: Screen, source: Bitmap) {
        val size = FrostPixels.fit(screen.width, screen.height, MAX_SOURCE_SIDE)
        val crop = FrostPixels.centerCrop(source.width, source.height, size.width, size.height)
        val prepared = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        try {
            Canvas(prepared).apply {
                drawColor(Color.BLACK)
                drawBitmap(source, Rect(crop.left, crop.top, crop.right, crop.bottom),
                    Rect(0, 0, size.width, size.height), Paint(Paint.FILTER_BITMAP_FLAG))
            }
            val wm = WallpaperManager.getInstance(context)
            if (Build.VERSION.SDK_INT >= 24) {
                val id = wm.setBitmap(prepared, Rect(0, 0, size.width, size.height), false, WallpaperManager.FLAG_SYSTEM)
                check(id > 0) { "Wallpaper was not set" }
                // Wallpaper is already set. Cache failure must not turn a
                // successful wallpaper change into a false error or crash.
                runCatching {
                    if (wm.getWallpaperId(WallpaperManager.FLAG_SYSTEM) == id)
                        writeCache(context, screen.key(id), prepared)
                    Unit
                }
            } else {
                wm.setBitmap(prepared)
            }
        } finally {
            prepared.recycle()
        }
    }

    private fun cache(context: Context) = AtomicFile(File(context.cacheDir, CACHE_NAME))

    private fun writeCache(context: Context, key: FrostPixels.Key, prepared: Bitmap) {
        val size = FrostPixels.thumbnail(key.width, key.height)
        val small = Bitmap.createScaledBitmap(prepared, size.width, size.height, true)
        val result = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        try {
            val pixels = IntArray(size.width * size.height)
            small.getPixels(pixels, 0, size.width, 0, 0, size.width, size.height)
            val sigma = FrostPixels.cacheSigma(key, size)
            val blurred = FrostPixels.blur(pixels, size.width, size.height, sigma)
            result.setPixels(blurred, 0, size.width, 0, 0, size.width, size.height)
            synchronized(cacheLock) {
                val file = cache(context)
                val raw = file.startWrite()
                try {
                    val out = DataOutputStream(raw)
                    out.writeInt(MAGIC)
                    out.writeInt(key.wallpaperId)
                    out.writeInt(key.width)
                    out.writeInt(key.height)
                    out.writeInt(key.densityDpi)
                    check(result.compress(Bitmap.CompressFormat.PNG, 100, out))
                    out.flush()
                    file.finishWrite(raw)
                } catch (e: Exception) {
                    file.failWrite(raw)
                    throw e
                }
            }
        } finally {
            if (small !== prepared) small.recycle()
            result.recycle()
        }
    }

    private fun readCache(context: Context, screen: Screen): Bitmap? {
        if (Build.VERSION.SDK_INT < 24) return null
        val wm = WallpaperManager.getInstance(context)
        val current = screen.key(wm.getWallpaperId(WallpaperManager.FLAG_SYSTEM))
        if (current.wallpaperId <= 0) return null
        val bitmap = synchronized(cacheLock) {
            val file = cache(context)
            if (file.baseFile.length() > 512 * 1024) return null
            DataInputStream(file.openRead()).use { input ->
                if (input.readInt() != MAGIC) return null
                val stored = FrostPixels.Key(input.readInt(), input.readInt(), input.readInt(), input.readInt())
                if (!stored.matches(current)) return null
                BitmapFactory.decodeStream(input)
            }
        } ?: return null
        val size = FrostPixels.thumbnail(current.width, current.height)
        if (bitmap.width != size.width || bitmap.height != size.height ||
            wm.getWallpaperId(WallpaperManager.FLAG_SYSTEM) != current.wallpaperId) {
            bitmap.recycle()
            return null
        }
        return bitmap
    }

    /**
     * A small same-window popup can use the already-decoded panel backdrop at
     * its true screen coordinates. The bitmap is immutable and no new blur,
     * cache decode, screen capture, or background thread is needed. Return
     * null for stale/missing cache so the popup can keep a legible fallback.
     */
    fun cachedPanelMaterial(view: View, panelScrim: Int = 0xA80B101A.toInt()): Drawable? {
        if (Build.VERSION.SDK_INT < 24) return null
        val geometry = runCatching { screen(view.context) }.getOrNull() ?: return null
        val key = runCatching {
            geometry.key(WallpaperManager.getInstance(view.context).getWallpaperId(WallpaperManager.FLAG_SYSTEM))
        }.getOrNull() ?: return null
        val ready = sharedBackdrop?.takeIf { it.key == key && !it.bitmap.isRecycled } ?: return null
        val material = ContextCompat.getDrawable(view.context, R.drawable.bg_f21_softkey_material) ?: return null
        return LayerDrawable(arrayOf(
            Backdrop(view, ready.bitmap, geometry, true, panel = true, panelScrim = panelScrim), material))
    }

    /** Reuse the current owned thumbnail without a new blur or permission. */
    fun cachedCardMaterial(view: View): Drawable? {
        val ready = sharedBackdrop?.takeUnless { it.bitmap.isRecycled } ?: return null
        val geometry = runCatching { screen(view.context) }.getOrNull() ?: return null
        if (Build.VERSION.SDK_INT < 24) return null
        val key = runCatching {
            geometry.key(WallpaperManager.getInstance(view.context).getWallpaperId(WallpaperManager.FLAG_SYSTEM))
        }.getOrNull() ?: return null
        if (ready.key != key) return null
        return Backdrop(view, ready.bitmap, geometry, false, panel = true, panelScrim = 0x98232229.toInt())
    }

    /** Resumed-screen only. Reads a tiny owned cache off-thread and paints it
     * under the original material; a stale/missing ID retains the fallback.
     */
    class Controller(private val bar: View, private val drawer: Boolean, private val fullPanel: Boolean = false,
                     private val panelScrim: Int? = null, private val onMaterialChanged: (() -> Unit)? = null) {
        private val context = bar.context.applicationContext
        private var active = false
        private var registered = false
        private var generation = 0
        private var appliedKey: FrostPixels.Key? = null
        private val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) { if (active) refresh() }
        }

        fun start() {
            if (active) return
            active = true
            registered = runCatching {
                ContextCompat.registerReceiver(context, receiver, IntentFilter(Intent.ACTION_WALLPAPER_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED)
                true
            }.getOrDefault(false)
            refresh()
        }

        fun stop() {
            active = false
            generation++
            if (registered) context.unregisterReceiver(receiver)
            registered = false
        }

        private fun refresh() {
            val request = ++generation
            val geometry = runCatching { screen(bar.context) }.getOrNull() ?: return
            if (geometry.width <= 0 || geometry.height <= 0 || geometry.densityDpi <= 0) return
            val wallpaperKey = runCatching {
                if (Build.VERSION.SDK_INT >= 24)
                    geometry.key(WallpaperManager.getInstance(context).getWallpaperId(WallpaperManager.FLAG_SYSTEM))
                else null
            }.getOrNull()
            // A retained controller can reuse the exact same owned cached
            // material on resume. Never re-read the bitmap during a transition
            // if the wallpaper/geometry has not changed.
            if (wallpaperKey != null && wallpaperKey == appliedKey && bar.background != null) return
            appliedKey = null
            val ready = sharedBackdrop?.takeIf { it.key == wallpaperKey && !it.bitmap.isRecycled }
            if (ready != null) {
                applyBackdrop(ready.bitmap, geometry, ready.key)
                return
            }
            if (fullPanel) bar.setBackgroundColor(Color.TRANSPARENT)
            else bar.setBackgroundResource(R.drawable.bg_f21_softkey_material)
            onMaterialChanged?.invoke()
            Thread {
                val bitmap = runCatching { readCache(context, geometry) }.getOrNull() ?: return@Thread
                bar.post {
                    if (!active || request != generation) {
                        bitmap.recycle()
                        return@post
                    }
                    if (wallpaperKey != null) sharedBackdrop = SharedBackdrop(wallpaperKey, bitmap)
                    applyBackdrop(bitmap, geometry, wallpaperKey)
                }
            }.start()
        }

        private fun applyBackdrop(bitmap: Bitmap, geometry: Screen, key: FrostPixels.Key?) {
            if (fullPanel) {
                bar.background = Backdrop(bar, bitmap, geometry, drawer, panel = true, panelScrim = panelScrim)
                appliedKey = key
                return
            }
            val material = ContextCompat.getDrawable(bar.context, R.drawable.bg_f21_softkey_material) ?: return
            bar.background = LayerDrawable(arrayOf(Backdrop(bar, bitmap, geometry, drawer), material))
            appliedKey = key
            onMaterialChanged?.invoke()
        }
    }

    /** Draw the same full-screen coordinates under the actual bar location,
     * including status/navigation inset differences. No blur in the draw path.
     */
    private class Backdrop(private val bar: View, private val bitmap: Bitmap,
                           private val screen: Screen, drawer: Boolean, panel: Boolean = false, panelScrim: Int? = null) : Drawable() {
        private val loc = IntArray(2)
        private val photo = Paint(Paint.FILTER_BITMAP_FLAG)
        private val rect = RectF(0f, 0f, screen.width.toFloat(), screen.height.toFloat())
        private val scrim = Paint().apply {
            if (panel) color = panelScrim ?: 0xA80B101A.toInt()
            else if (drawer) color = 0xB3000000.toInt()
            else shader = LinearGradient(0f, 0f, 0f, screen.height.toFloat(),
                intArrayOf(0x59000000, 0x00000000, 0x80000000.toInt()),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        }

        override fun draw(canvas: Canvas) {
            bar.getLocationOnScreen(loc)
            if (loc[0] < 0 || loc[1] < 0 || loc[0] + bounds.width() > screen.width ||
                loc[1] + bounds.height() > screen.height) return
            val save = canvas.save()
            canvas.clipRect(bounds)
            canvas.translate((bounds.left - loc[0]).toFloat(), (bounds.top - loc[1]).toFloat())
            canvas.drawBitmap(bitmap, null, rect, photo)
            canvas.drawRect(rect, scrim)
            canvas.restoreToCount(save)
        }

        override fun setAlpha(alpha: Int) { photo.alpha = alpha; invalidateSelf() }
        override fun setColorFilter(colorFilter: ColorFilter?) { photo.colorFilter = colorFilter; invalidateSelf() }
        @Deprecated("Deprecated in Android")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
