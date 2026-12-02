package dev.reixaforge.cardsnx.connection

import dev.reixaforge.cardsnx.protocol.Command
import dev.reixaforge.cardsnx.protocol.SwitchMessage
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** The part of [SwitchConnection] the data layer uses (so tests can play the Switch's side). */
interface SwitchLink {
    val state: StateFlow<LinkState>

    /** No replay: collect before the connection starts, or `hello` is missed. */
    val messages: SharedFlow<SwitchMessage>

    /** False when not [LinkState.Online]. */
    fun send(cmd: Command): Boolean
}
