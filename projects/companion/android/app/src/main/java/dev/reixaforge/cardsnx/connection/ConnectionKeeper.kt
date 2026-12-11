package dev.reixaforge.cardsnx.connection

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import dev.reixaforge.cardsnx.pairing.PairedSwitch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/** What [ConnectionKeeper] drives: [SwitchConnection]'s start/pause/resume/stop/nudge. */
interface LinkControl {
    fun start(paired: PairedSwitch)
    fun pause()
    fun resume()
    fun stop()
    fun nudge()
}

/**
 * Keeps the one connection in step with the app, for the life of the process: it connects to the
 * paired Switch only while the app is in the foreground ([lifecycle] = `ProcessLifecycleOwner`),
 * pauses in the background, resumes on return, and restarts when another Switch (key) is paired.
 * A new IP for the same Switch saved by the connection itself changes nothing; a pairing the user
 * made again ([repaired], e.g. the QR code scanned again) restarts with its IP.
 * When [wifi] changes to a network while in the foreground, the link retries at once ([LinkControl.nudge]).
 *
 * Process-wide on purpose: an activity (and its ViewModel) can go away before the process's
 * delayed ON_STOP, and the link must still be paused then.
 */
class ConnectionKeeper(
    paired: Flow<PairedSwitch?>,
    private val link: LinkControl,
    lifecycle: Lifecycle,
    scope: CoroutineScope,
    wifi: Flow<Any?> = emptyFlow(),
) : DefaultLifecycleObserver {
    private val lock = Any()
    private var foreground = false
    /** Held connected while in the background too ([hold]: the "Stay connected" service runs). */
    private var held = false
    private var current: PairedSwitch? = null
    /** The key the link was started with (null: not started, or stopped). */
    private var startedKey: String? = null
    /** The pairing the link was last started with. */
    private var startedWith: PairedSwitch? = null
    /** The user paired again while in the background: start (not resume) on return. */
    private var restartPending = false
    /**
     * The link was (re)started by the store's flow and no [repaired] has followed yet: the
     * [repaired] that follows a save of a new key only confirms that start (no nudge).
     */
    private var startedByFlow = false

    init {
        scope.launch {
            paired.distinctUntilChangedBy { it?.key }.collect {
                synchronized(lock) {
                    current = it
                    apply()
                }
            }
        }
        scope.launch {
            wifi.distinctUntilChanged().filterNotNull().collect {
                synchronized(lock) {
                    if (foreground && startedKey != null) link.nudge()
                }
            }
        }
        lifecycle.addObserver(this)
    }

    /**
     * The user paired [p] again (after it was saved). Restarts the link with [p]'s IP, even for
     * the same key; the same pairing as the running link only retries at once (unless the link was
     * just started for it by the store's flow).
     */
    fun repaired(p: PairedSwitch) {
        synchronized(lock) {
            current = p
            if (!foreground) {
                restartPending = true
                apply()
            } else if (startedWith == p) {
                // Just started for this pairing by the store's flow: nothing more. Otherwise the
                // same pairing again: retry now.
                if (startedByFlow) startedByFlow = false else link.nudge()
            } else {
                start(p)
            }
        }
    }

    private fun start(p: PairedSwitch) {
        // start() connects even when paused: only ever called in the foreground.
        link.start(p)
        startedKey = p.key
        startedWith = p
        restartPending = false
        startedByFlow = false
    }

    private fun apply() {
        val p = current
        if (p == null) {
            if (startedKey != null) link.stop()
            startedKey = null
            startedWith = null
            restartPending = false
            return
        }
        if (!foreground) {
            // Another Switch was paired while in the background: drop the old link now, start later.
            if (startedKey != null && startedKey != p.key) {
                link.stop()
                startedKey = null
                startedWith = null
            }
            return
        }
        if (startedKey != p.key || restartPending) {
            val byFlow = !restartPending
            start(p)
            startedByFlow = byFlow
        } else {
            link.resume()
        }
    }

    override fun onStart(owner: LifecycleOwner) = synchronized(lock) {
        visible = true
        foreground = true
        apply()
    }

    override fun onStop(owner: LifecycleOwner) = synchronized(lock) {
        visible = false
        startedByFlow = false
        if (held) return@synchronized
        foreground = false
        if (startedKey != null) link.pause()
    }

    /**
     * [on]: keep the link up in the background as in the foreground (the Switch's notifications
     * reach the phone with the app closed); off: back to pausing it whenever the app goes.
     */
    fun hold(on: Boolean) {
        synchronized(lock) {
            if (held == on) return
            held = on
            if (on) {
                foreground = true
                apply()
            } else if (!visible) {
                foreground = false
                startedByFlow = false
                if (startedKey != null) link.pause()
            }
        }
    }

    /** The app is on screen (not only held connected). */
    private var visible = false
}
