package com.flipos.launcher.activities

import com.flipos.launcher.R

import android.graphics.Bitmap
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.activity.result.contract.ActivityResultContracts
import androidx.recyclerview.widget.GridLayoutManager
import com.flipos.launcher.data.BuiltInWallpapers
import com.flipos.launcher.ui.WallpaperGridAdapter
import com.flipos.launcher.ui.WallpaperFrost

/** Lets the user set the device wallpaper from the launcher's bundled set, pulled
 * straight from [BuiltInWallpapers] — no need to leave the launcher for Photos. */
class WallpaperPickerActivity : BaseListActivity() {

    private lateinit var adapter: WallpaperGridAdapter
    private var applying = false
    private val pickImage = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) applyImage { context -> WallpaperFrost.decodeSelected(context, uri) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        titleView.text = getString(R.string.title_wallpaper_picker)

        adapter = WallpaperGridAdapter(onClick = { name -> applyWallpaper(name) })
        listView.layoutManager = GridLayoutManager(this, COLUMNS)
        listView.adapter = adapter
        adapter.submit(BuiltInWallpapers.names())

        softKeys.setLabels(getString(R.string.softkey_back), null, getString(R.string.wallpaper_picker_more))
        softKeys.setOnLeftBackClick { finish() }
        softKeys.setOnRightClick { chooseMore() }
        focusFirst()
    }

    private fun applyWallpaper(name: String) {
        val resId = BuiltInWallpapers.resId(this, name)
        if (resId == 0) return
        applyImage { context -> WallpaperFrost.decodeResource(context, resId) }
    }

    private fun applyImage(decode: (android.content.Context) -> Bitmap) {
        if (applying) return
        val geometry = runCatching { WallpaperFrost.screen(this) }.getOrNull()
        if (geometry == null || geometry.width <= 0 || geometry.height <= 0 || geometry.densityDpi <= 0) {
            Toast.makeText(this, R.string.wallpaper_set_failed, Toast.LENGTH_SHORT).show()
            return
        }
        applying = true
        val appContext = applicationContext
        Thread {
            val ok = runCatching {
                val bitmap = decode(appContext)
                try {
                    WallpaperFrost.setSelectedWallpaper(appContext, geometry, bitmap)
                } finally {
                    bitmap.recycle()
                }
            }.isSuccess
            runOnUiThread {
                applying = false
                if (!isDestroyed) {
                    Toast.makeText(this, if (ok) R.string.wallpaper_set_toast else R.string.wallpaper_set_failed,
                        Toast.LENGTH_SHORT).show()
                    if (ok) finish()
                }
            }
        }.start()
    }

    private fun chooseMore() {
        if (applying) return
        AlertDialog.Builder(this)
            .setTitle(R.string.title_wallpaper_picker)
            .setItems(arrayOf(getString(R.string.wallpaper_picker_local), getString(R.string.wallpaper_picker_system))) { _, which ->
                if (which == 0) {
                    try {
                        pickImage.launch(arrayOf("image/*"))
                    } catch (e: Exception) {
                        Toast.makeText(this, R.string.toast_not_available, Toast.LENGTH_SHORT).show()
                    }
                } else openSystemChooser()
            }
            .show()
    }

    private fun openSystemChooser() {
        try {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), getString(R.string.opt_set_wallpaper)))
        } catch (e: Exception) {
            Toast.makeText(this, R.string.toast_not_available, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_SOFT_LEFT) {
            finish()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    companion object {
        private const val COLUMNS = 2
    }
}
