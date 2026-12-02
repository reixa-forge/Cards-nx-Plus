package dev.reixaforge.cardsnx.connection

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import dev.reixaforge.cardsnx.pairing.PairedSwitch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test

/** A process lifecycle the test moves by hand (no main-thread checks). */
private class FakeProcess : LifecycleOwner {
    val registry: LifecycleRegistry = LifecycleRegistry.createUnsafe(this)
    override val lifecycle: Lifecycle get() = registry
}

private class RecordingLink : LinkControl {
    val calls = mutableListOf<String>()
    override fun start(paired: PairedSwitch) { calls += "start ${paired.key.take(4)} ${paired.ip}" }
    override fun pause() { calls += "pause" }
    override fun resume() { calls += "resume" }
    override fun stop() { calls += "stop" }
}

class ConnectionKeeperTest {
    private val a = PairedSwitch("aaaa0000000000000000000000000000", "192.168.1.37")
    private val b = PairedSwitch("bbbb0000000000000000000000000000", null)

    @Test
    fun connection_follows_process_lifecycle() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val process = FakeProcess()
        process.registry.currentState = Lifecycle.State.CREATED
        val paired = MutableStateFlow<PairedSwitch?>(null)
        val link = RecordingLink()
        ConnectionKeeper(paired, link, process.lifecycle, scope)

        // Not paired: the foreground changes nothing.
        process.registry.currentState = Lifecycle.State.STARTED
        assertEquals(emptyList<String>(), link.calls)

        // Paired in the foreground: start.
        paired.value = a
        assertEquals(listOf("start aaaa 192.168.1.37"), link.calls)

        // The connection saved a new IP: same Switch, nothing to do.
        paired.value = a.copy(ip = "192.168.1.80")
        assertEquals(1, link.calls.size)

        // Background, then back: pause, resume (never a second start).
        process.registry.currentState = Lifecycle.State.CREATED
        process.registry.currentState = Lifecycle.State.STARTED
        assertEquals(listOf("start aaaa 192.168.1.37", "pause", "resume"), link.calls)

        // Another Switch paired while in the background: the old link goes, the new starts on return.
        link.calls.clear()
        process.registry.currentState = Lifecycle.State.CREATED
        paired.value = b
        assertEquals(listOf("pause", "stop"), link.calls)
        process.registry.currentState = Lifecycle.State.STARTED
        assertEquals(listOf("pause", "stop", "start bbbb null"), link.calls)

        // Forgotten: stop; the foreground then changes nothing.
        link.calls.clear()
        paired.value = null
        process.registry.currentState = Lifecycle.State.CREATED
        process.registry.currentState = Lifecycle.State.STARTED
        assertEquals(listOf("stop"), link.calls)
        scope.cancel()
    }

    @Test
    fun paired_before_foreground_starts_only_when_started() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val process = FakeProcess()
        process.registry.currentState = Lifecycle.State.CREATED
        val link = RecordingLink()
        ConnectionKeeper(MutableStateFlow(a), link, process.lifecycle, scope)
        assertEquals(emptyList<String>(), link.calls)
        process.registry.currentState = Lifecycle.State.RESUMED
        assertEquals(listOf("start aaaa 192.168.1.37"), link.calls)
        scope.cancel()
    }
}
