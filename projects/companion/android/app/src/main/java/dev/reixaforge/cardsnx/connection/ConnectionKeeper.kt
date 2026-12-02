package dev.reixaforge.cardsnx.connection

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import dev.reixaforge.cardsnx.pairing.PairedSwitch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch

/** What [ConnectionKeeper] drives: [SwitchConnection]'s start/pause/resume/stop. */
interface LinkControl {
    fun start(paired: PairedSwitch)
    fun pause()
    fun resume()
    fun stop()
}

/**
 * Keeps the one connection in step with the app, for the life of the process: it connects to the
 * paired Switch only while the app is in the foreground ([lifecycle] = `ProcessLifecycleOwner`),
 * pauses in the background, resumes on return, and restarts when another Switch (key) is paired.
 * A new IP for the same Switch (saved by the connection itself) changes nothing.
 *
 * Process-wide on purpose: an activity (and its ViewModel) can go away before the process's
 * delayed ON_STOP, and the link must still be paused then.
 */
class ConnectionKeeper(
    paired: Flow<PairedSwitch?>,
    private val link: LinkControl,
    lifecycle: Lifecycle,
    scope: CoroutineScope,
) : DefaultLifecycleObserver {
    private val lock = Any()
    private var foreground = false
    private var current: PairedSwitch? = null
    /** The key the link was started with (null: not started, or stopped). */
    private var startedKey: String? = null

    init {
        scope.launch {
            paired.distinctUntilChangedBy { it?.key }.collect {
                synchronized(lock) {
                    current = it
                    apply()
                }
            }
        }
        lifecycle.addObserver(this)
    }

    private fun apply() {
        val p = current
        if (p == null) {
            if (startedKey != null) link.stop()
            startedKey = null
            return
        }
        if (!foreground) {
            // Another Switch was paired while in the background: drop the old link now, start later.
            if (startedKey != null && startedKey != p.key) {
                link.stop()
                startedKey = null
            }
            return
        }
        if (startedKey != p.key) {
            // start() connects even when paused: only ever called in the foreground.
            link.start(p)
            startedKey = p.key
        } else {
            link.resume()
        }
    }

    override fun onStart(owner: LifecycleOwner) = synchronized(lock) {
        foreground = true
        apply()
    }

    override fun onStop(owner: LifecycleOwner) = synchronized(lock) {
        foreground = false
        if (startedKey != null) link.pause()
    }
}
