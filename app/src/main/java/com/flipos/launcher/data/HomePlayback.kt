package com.flipos.launcher.data

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import com.flipos.launcher.service.NotificationCountService

/** A transient view of an active local Android media session. Never fetches music/art or stores metadata. */
internal data class HomePlayback(
    val title: String, val artist: String, val art: Bitmap?,
    val playing: Boolean, val positionMs: Long, val durationMs: Long,
    val updatedAtMs: Long, val speed: Float,
    val canToggle: Boolean, val canPrevious: Boolean, val canNext: Boolean,
) {
    fun currentPosition(now: Long = SystemClock.elapsedRealtime()): Long =
        PlaybackProgress.position(positionMs, durationMs, updatedAtMs, speed, playing, now)
}

/** Pure elapsed-time interpolation; a player that reports no position/duration stays indeterminate. */
internal object PlaybackProgress {
    fun position(position: Long, duration: Long, updatedAt: Long, speed: Float, playing: Boolean, now: Long): Long {
        if (position < 0) return -1
        val elapsed = if (playing && updatedAt > 0 && speed.isFinite()) (now - updatedAt).coerceAtLeast(0) else 0
        val next = (position + elapsed * speed.toDouble()).coerceAtLeast(0.0).toLong()
        return if (duration > 0) next.coerceAtMost(duration) else next
    }

    /** Prefer an actually playing session over one merely left paused by another app. */
    fun priority(playing: Boolean, paused: Boolean, changing: Boolean): Int =
        if (playing) 3 else if (changing) 2 else if (paused) 1 else 0
}

/** At boot, media services may recreate and release paused sessions while
 * restoring their queues. Real playback is always allowed immediately. */
internal object PlaybackBootPolicy {
    const val QUIET_MS = 30_000L

    fun deferMs(uptimeMs: Long, playing: Boolean, presentedBefore: Boolean): Long =
        if (playing || presentedBefore) 0L
        else (QUIET_MS - uptimeMs.coerceAtLeast(0L)).coerceAtLeast(0L)
}

internal enum class PlaybackCommand { TOGGLE, PREVIOUS, NEXT }

/**
 * Uses the user's existing notification-listener access, never a new privileged permission.
 * Register only during visible Home. Release callbacks and controller references when hidden.
 */
internal class HomePlaybackObserver(context: Context, private val update: (HomePlayback?) -> Unit) {
    private val app = context.applicationContext
    private val manager = app.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
    private val listenerComponent = ComponentName(app, NotificationCountService::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private class Entry(val controller: MediaController, val callback: MediaController.Callback,
                        var metadata: MediaMetadata?, var state: PlaybackState?)
    private val entries = LinkedHashMap<MediaSession.Token, Entry>()
    private var selected: Entry? = null
    // A player may briefly clear metadata/state while reopening its service.
    // Keep the existing pixels only for that same still-active session.
    private var displayedEntry: Entry? = null
    private var missingSnapshotTimeout: Runnable? = null
    private var bootQuietTimeout: Runnable? = null
    // Keep this across Home visibility changes, so a deliberately started
    // player can still be controlled after it returns to pause during boot.
    private var presentedBefore = false
    private var running = false
    private var commandGeneration = 0L
    private var pendingToggle: PendingToggle? = null
    private var pendingFallback: Runnable? = null
    private data class PendingToggle(
        val generation: Long, val token: MediaSession.Token, val entry: Entry,
        val initialState: Int, val action: Long, val keyCode: Int,
    )
    private val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        if (running) setControllers(controllers.orEmpty())
    }

    fun start() {
        if (running) return
        running = true
        try {
            manager.addOnActiveSessionsChangedListener(listener, listenerComponent, handler)
            refresh()
        } catch (_: SecurityException) {
            // No notification access; do not prompt or show a fake player.
            stop()
            update(null)
        }
    }

    fun stop() {
        if (!running) return
        running = false
        cancelFallback()
        cancelMissingSnapshot()
        cancelBootQuiet()
        displayedEntry = null
        runCatching { manager.removeOnActiveSessionsChangedListener(listener) }
        entries.values.forEach { runCatching { it.controller.unregisterCallback(it.callback) } }
        entries.clear()
        selected = null
    }

    private fun refresh() {
        if (!running) return
        try { setControllers(manager.getActiveSessions(listenerComponent)) }
        catch (_: SecurityException) { stop(); update(null) }
    }

    private fun setControllers(controllers: List<MediaController>) {
        val tokens = controllers.map { it.sessionToken }.toSet()
        val obsolete = entries.keys.filterNot { it in tokens }
        obsolete.forEach { token ->
            entries.remove(token)?.let { runCatching { it.controller.unregisterCallback(it.callback) } }
        }
        val reordered = LinkedHashMap<MediaSession.Token, Entry>()
        controllers.forEach { controller ->
            val token = controller.sessionToken
            val entry = entries[token] ?: run {
                val callback = object : MediaController.Callback() {
                    override fun onMetadataChanged(metadata: MediaMetadata?) {
                        if (running) { entries[token]?.metadata = metadata; publish() }
                    }
                    override fun onPlaybackStateChanged(state: PlaybackState?) {
                        if (running) { entries[token]?.state = state; publish() }
                    }
                    override fun onSessionDestroyed() {
                        if (running) {
                            entries.remove(token)?.let { runCatching { it.controller.unregisterCallback(it.callback) } }
                            publish()
                        }
                    }
                }
                val added = runCatching { controller.registerCallback(callback, handler) }.isSuccess
                if (!added) return@forEach
                Entry(controller, callback, runCatching { controller.metadata }.getOrNull(),
                    runCatching { controller.playbackState }.getOrNull())
            }
            reordered[token] = entry
        }
        entries.clear()
        entries.putAll(reordered)
        publish()
    }

    private fun priority(state: Int) = PlaybackProgress.priority(
        state == PlaybackState.STATE_PLAYING, state == PlaybackState.STATE_PAUSED,
        state == PlaybackState.STATE_BUFFERING || state == PlaybackState.STATE_CONNECTING ||
            state == PlaybackState.STATE_FAST_FORWARDING || state == PlaybackState.STATE_REWINDING ||
            state == PlaybackState.STATE_SKIPPING_TO_NEXT || state == PlaybackState.STATE_SKIPPING_TO_PREVIOUS ||
            state == PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM,
    )

    private fun snapshot(entry: Entry): HomePlayback? = runCatching {
        val state = entry.state ?: return null
        if (priority(state.state) == 0) return null
        val metadata = entry.metadata ?: return null
        val title = metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?.takeIf { it.isNotBlank() } ?: metadata.getString(MediaMetadata.METADATA_KEY_TITLE)
        if (title.isNullOrBlank()) return null
        val artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)?.takeIf { it.isNotBlank() }
            ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty()
        val cover = metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val playing = state.state == PlaybackState.STATE_PLAYING
        val wantsPause = playing || state.state == PlaybackState.STATE_BUFFERING
        val action = if (wantsPause) PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY
        HomePlayback(title, artist, cover, wantsPause, state.position,
            metadata.getLong(MediaMetadata.METADATA_KEY_DURATION), state.lastPositionUpdateTime,
            if (playing) state.playbackSpeed else 0f,
            state.actions and (action or PlaybackState.ACTION_PLAY_PAUSE) != 0L,
            state.actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L,
            state.actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L)
    }.getOrNull()

    private fun publish(allowGrace: Boolean = true) {
        if (!running) return
        var bestPriority = 0
        var best: HomePlayback? = null
        selected = null
        entries.values.forEach { entry ->
            val p = priority(entry.state?.state ?: PlaybackState.STATE_NONE)
            if (p > bestPriority) {
                val data = snapshot(entry)
                if (data != null) {
                    bestPriority = p
                    selected = entry
                    best = data
                }
            }
        }
        pendingToggle?.let { pending ->
            // Position-only callbacks with the same playback state are not a
            // transition. A changed state/selection invalidates the old click.
            if (selected !== pending.entry || entries[pending.token] !== pending.entry ||
                pending.entry.state?.state != pending.initialState) cancelFallback()
        }
        if (best != null) {
            cancelMissingSnapshot()
            val defer = PlaybackBootPolicy.deferMs(
                SystemClock.elapsedRealtime(),
                selected?.state?.state == PlaybackState.STATE_PLAYING,
                presentedBefore,
            )
            if (defer > 0L) {
                // Do not flash a restored-but-paused queue during startup.
                // Its session might be released before the boot window ends.
                // Only one deadline, not a repeating poll.
                selected = null
                if (bootQuietTimeout == null) {
                    val timeout = Runnable {
                        bootQuietTimeout = null
                        publish()
                    }
                    bootQuietTimeout = timeout
                    handler.postDelayed(timeout, defer)
                }
                return
            }
            cancelBootQuiet()
            presentedBefore = true
            displayedEntry = selected
            update(best)
            return
        }
        cancelBootQuiet()
        // No valid command target during the gap: selected remains null.
        // Never defer removal after session destruction, permission loss,
        // explicit stop/error or switch to a different session.
        val previous = displayedEntry
        if (allowGrace && previous != null &&
            entries[previous.controller.sessionToken] === previous &&
            (previous.state == null || previous.state?.state == PlaybackState.STATE_NONE ||
                priority(previous.state?.state ?: PlaybackState.STATE_NONE) > 0)) {
            if (missingSnapshotTimeout == null) {
                val timeout = Runnable {
                    missingSnapshotTimeout = null
                    publish(allowGrace = false)
                }
                missingSnapshotTimeout = timeout
                handler.postDelayed(timeout, 500L)
            }
            return
        }
        cancelMissingSnapshot()
        displayedEntry = null
        update(null)
    }

    private fun cancelBootQuiet() {
        bootQuietTimeout?.let(handler::removeCallbacks)
        bootQuietTimeout = null
    }

    private fun cancelMissingSnapshot() {
        missingSnapshotTimeout?.let(handler::removeCallbacks)
        missingSnapshotTimeout = null
    }

    private fun cancelFallback() {
        commandGeneration++
        pendingFallback?.let(handler::removeCallbacks)
        pendingFallback = null
        pendingToggle = null
    }

    private fun sendMediaButton(controller: MediaController, code: Int) {
        val time = SystemClock.uptimeMillis()
        controller.dispatchMediaButtonEvent(KeyEvent(time, time, KeyEvent.ACTION_DOWN, code, 0))
        controller.dispatchMediaButtonEvent(KeyEvent(time, time, KeyEvent.ACTION_UP, code, 0))
    }

    private fun scheduleExplicitFallback(entry: Entry, state: PlaybackState, action: Long, keyCode: Int) {
        val token = entry.controller.sessionToken
        val pending = PendingToggle(commandGeneration, token, entry, state.state, action, keyCode)
        pendingToggle = pending
        val callback = Runnable {
            if (!running || pendingToggle !== pending ||
                commandGeneration != pending.generation || selected !== entry || entries[token] !== entry)
                return@Runnable
            // Read the real current state rather than trusting a potentially
            // delayed notification/callback or pretending the action succeeded.
            val actual = runCatching { entry.controller.playbackState }.getOrNull()
            cancelFallback()
            if (actual == null || actual.state != pending.initialState ||
                actual.actions and pending.action == 0L) return@Runnable
            runCatching { sendMediaButton(entry.controller, pending.keyCode) }
        }
        pendingFallback = callback
        handler.postDelayed(callback, 450L)
    }

    /** Only a visible user's click/OK issues a command to the currently selected, supported session. */
    fun command(command: PlaybackCommand) {
        if (!running) return
        // Each intentional input invalidates any older deferred retry.
        cancelFallback()
        val entry = selected ?: return
        val data = snapshot(entry) ?: return
        val controller = entry.controller
        runCatching {
            val transport = controller.transportControls
            when (command) {
                PlaybackCommand.PREVIOUS -> if (data.canPrevious) transport.skipToPrevious()
                PlaybackCommand.NEXT -> if (data.canNext) transport.skipToNext()
                PlaybackCommand.TOGGLE -> if (data.canToggle) {
                    val state = entry.state ?: return
                    val direct = if (data.playing) PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY
                    if (state.actions and direct != 0L) {
                        if (data.playing) transport.pause() else transport.play()
                        // Some sessions advertise explicit transport actions
                        // but accept only media keys. Try the same explicit
                        // direction once if the state has not changed.
                        scheduleExplicitFallback(entry, state, direct,
                            if (data.playing) KeyEvent.KEYCODE_MEDIA_PAUSE else KeyEvent.KEYCODE_MEDIA_PLAY)
                    } else {
                        // Preserve the original single toggle for sessions
                        // that advertise only ACTION_PLAY_PAUSE; never retry it.
                        sendMediaButton(controller, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                    }
                }
            }
        }
    }
}
