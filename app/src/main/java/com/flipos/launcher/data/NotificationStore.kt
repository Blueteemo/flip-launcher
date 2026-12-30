package com.flipos.launcher.data

import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArraySet
import java.security.MessageDigest

/** One active notification, as shown in the custom Notices screen. */
data class NoticeItem(
    val key: String,
    val packageName: String,
    val title: String,
    val text: String,
    val postTime: Long,
    val icon: Drawable?,
    val clearable: Boolean,
) {
    internal fun identity(): LocalNoticeDismissals.Entry {
        // Only an in-memory digest of visible content, never the original text.
        // Repeated system reposts of identical ongoing content stay hidden.
        val digest = MessageDigest.getInstance("SHA-256")
        listOf(packageName, title, text).forEach {
            val bytes = it.toByteArray(Charsets.UTF_8)
            digest.update(bytes.size.toString().toByteArray(Charsets.UTF_8))
            digest.update(0.toByte())
            digest.update(bytes)
        }
        val hex = "0123456789abcdef"
        val signature = buildString(64) {
            for (byte in digest.digest()) {
                val value = byte.toInt() and 255
                append(hex[value ushr 4])
                append(hex[value and 15])
            }
        }
        return LocalNoticeDismissals.Entry(key, signature, clearable)
    }
}

/**
 * Live list of active notifications, fed by
 * [com.flipos.launcher.service.NotificationCountService], backing the custom
 * Notices screen (we don't use the system shade - see NoticesActivity).
 *
 * [update] runs on the listener's binder thread while the UI reads on the main
 * thread, so state is [Volatile], the listener set is copy-on-write, and
 * callbacks are marshalled to the main thread.
 */
object NotificationStore {

    @Volatile
    var items: List<NoticeItem> = emptyList()
        private set

    private val lock = Any()
    private val dismissals = LocalNoticeDismissals()
    private var activeItems: List<NoticeItem> = emptyList()
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun update(items: List<NoticeItem>) {
        synchronized(lock) {
            activeItems = items
            refreshVisibleLocked()
        }
        notifyListeners()
    }

    /** A dialog may stay open as notifications arrive. Avoid clearing an
     * unrelated row or new content that replaced the originally selected key. */
    fun matchingVisible(selected: List<NoticeItem>): List<NoticeItem> = synchronized(lock) {
        val current = items.associateBy { it.key }
        selected.mapNotNull { old ->
            current[old.key]?.takeIf { it.identity() == old.identity() }
        }
    }

    /** Suppress only the exact ongoing rows selected by the user. A changed
     * or vanished row is not hidden by a stale dialog action. */
    fun hideOngoing(selected: List<NoticeItem>): Int {
        val changed = synchronized(lock) {
            val current = activeItems.associateBy { it.key }
            var count = 0
            for (item in selected) {
                if (item.clearable) continue
                val identity = item.identity()
                val active = current[item.key]?.identity() ?: continue
                if (active == identity && dismissals.hide(active)) count++
            }
            refreshVisibleLocked()
            count
        }
        if (changed > 0) notifyListeners()
        return changed
    }

    private fun refreshVisibleLocked() {
        if (dismissals.isEmpty()) {
            items = activeItems
            return
        }
        val visible = dismissals.visible(activeItems.map { it.identity() }).mapTo(HashSet()) { it.key }
        items = activeItems.filter { it.key in visible }
    }

    private fun notifyListeners() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            listeners.forEach { it() }
        } else {
            mainHandler.post { listeners.forEach { it() } }
        }
    }
}
