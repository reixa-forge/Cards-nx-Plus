package dev.reixaforge.cardsnx.ui

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.ImageLoader
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.connection.SwitchConnection
import dev.reixaforge.cardsnx.connection.SwitchLink
import dev.reixaforge.cardsnx.data.SwitchRepository
import dev.reixaforge.cardsnx.data.Tab
import dev.reixaforge.cardsnx.pairing.PairedSwitch
import dev.reixaforge.cardsnx.pairing.PairingStore
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Whether a Switch is paired; [Loading] until the store was read (so nothing flashes at launch). */
sealed interface PairState {
    data object Loading : PairState
    data object None : PairState
    data class Paired(val switch: PairedSwitch) : PairState
}

/**
 * The app's state holder. Starts the connection for the paired Switch while the app is in the
 * foreground ([processLifecycle] = `ProcessLifecycleOwner`), pauses it in the background, resumes it
 * on return, and restarts it when another Switch is paired.
 */
class AppViewModel(
    private val store: PairingStore,
    private val connection: SwitchConnection,
    val repository: SwitchRepository,
    val icons: ImageLoader,
    private val processLifecycle: Lifecycle,
) : ViewModel(), DefaultLifecycleObserver {

    val pairState: StateFlow<PairState> = store.paired
        .map { if (it == null) PairState.None else PairState.Paired(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, PairState.Loading)

    val link: StateFlow<LinkState> get() = connection.state

    /** The link the screens send through. */
    val connectionLink: SwitchLink get() = connection

    private var foreground = false
    private var current: PairedSwitch? = null
    /** The key the connection was started with (null: not started, or stopped). */
    private var startedKey: String? = null

    init {
        viewModelScope.launch {
            // A new IP for the same Switch is saved by the connection itself: only a new key restarts.
            store.paired.distinctUntilChangedBy { it?.key }.collect {
                current = it
                apply()
            }
        }
        processLifecycle.addObserver(this)
    }

    private fun apply() {
        val p = current
        if (p == null || (startedKey != null && startedKey != p.key)) {
            if (startedKey != null) connection.stop()
            startedKey = null
        }
        if (p == null || !foreground) return
        if (startedKey == null) {
            // start() connects even when paused: only ever called in the foreground.
            connection.start(p)
            startedKey = p.key
        } else {
            connection.resume()
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        foreground = true
        apply()
    }

    override fun onStop(owner: LifecycleOwner) {
        foreground = false
        connection.pause()
    }

    fun pair(s: PairedSwitch) {
        viewModelScope.launch { store.save(s) }
    }

    fun forget() {
        viewModelScope.launch { store.forget() }
    }

    fun refresh(tab: Tab) = repository.refresh(tab)

    override fun onCleared() {
        processLifecycle.removeObserver(this)
    }
}
