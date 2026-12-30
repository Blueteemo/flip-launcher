package com.flipos.launcher.activities

import android.os.Bundle
import android.view.KeyEvent
import android.view.View

/** Shared panel lifecycle, hosted either in the Home window or a legacy Activity. */
internal interface LauncherPanel {
    val view: View
    val closing: Boolean
    fun create(saved: Bundle? = null): View
    fun applyInsets(left: Int, top: Int, right: Int) {
        view.setPadding(left, top, right, 0)
    }
    fun resume()
    fun pause()
    fun destroy()
    fun save(out: Bundle)
    fun close()
    fun key(event: KeyEvent): Boolean
    fun keyDown(keyCode: Int, event: KeyEvent): Boolean
}

internal class EmbeddedPanelCallbacks(
    val enter: () -> Unit,
    val exit: () -> Unit,
    val dismiss: () -> Unit,
)
