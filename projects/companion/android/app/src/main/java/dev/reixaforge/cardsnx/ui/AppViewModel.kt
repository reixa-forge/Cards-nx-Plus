package dev.reixaforge.cardsnx.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.ImageLoader
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.connection.SwitchLink
import dev.reixaforge.cardsnx.data.FilesModel
import dev.reixaforge.cardsnx.data.SwitchRepository
import dev.reixaforge.cardsnx.data.Tab
import dev.reixaforge.cardsnx.pairing.PairedSwitch
import dev.reixaforge.cardsnx.pairing.PairingStore
import dev.reixaforge.cardsnx.ui.online.OnlineFeed
import dev.reixaforge.cardsnx.update.UpdateModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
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
 * The screens' state: whether a Switch is paired, the link, the repository. It only reads and
 * writes state; the connection's foreground/background life belongs to the app ([ConnectionKeeper]).
 * [repaired] tells the keeper that the user paired (again), after the pairing was saved.
 */
class AppViewModel(
    private val store: PairingStore,
    private val connection: SwitchLink,
    val repository: SwitchRepository,
    val icons: ImageLoader,
    private val repaired: (PairedSwitch) -> Unit = {},
    /** "Check for updates" in Settings (null: no update row actions, as in tests). */
    val updates: UpdateModel? = null,
    /** The Files screen, the Switch's SD card (null: no Files row, as in tests). */
    val files: FilesModel? = null,
    /** The USB cable link's step (null: no cable), shown in the pill while it isn't online. */
    val usbStatus: StateFlow<String?> = MutableStateFlow(null),
    /** The Online tab's Nextendo counts (null, as in tests: friends' games only). */
    val online: OnlineFeed? = null,
) : ViewModel() {

    val pairState: StateFlow<PairState> = store.paired
        .map { if (it == null) PairState.None else PairState.Paired(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, PairState.Loading)

    val link: StateFlow<LinkState> get() = connection.state

    /** The link the screens send through. */
    val connectionLink: SwitchLink get() = connection

    /** Saves [s] and restarts the link with its IP (also when it is the same Switch). */
    fun pair(s: PairedSwitch) {
        viewModelScope.launch {
            // Another Switch (another key): nothing of the old one stays, not even its newest photo.
            if (store.paired.first()?.key != s.key) repository.clear()
            store.save(s)
            repaired(s)
        }
    }

    fun forget() {
        viewModelScope.launch {
            store.forget()
            repository.clear()
        }
    }

    fun refresh(tab: Tab) = repository.refresh(tab)
}
