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
    override fun nudge() { calls += "nudge" }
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
    fun held_link_stays_up_in_the_background() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val process = FakeProcess()
        process.registry.currentState = Lifecycle.State.CREATED
        val paired = MutableStateFlow<PairedSwitch?>(a)
        val link = RecordingLink()
        val keeper = ConnectionKeeper(paired, link, process.lifecycle, scope)

        // "Stay connected" on with the app closed: the link starts at once.
        keeper.hold(true)
        assertEquals(listOf("start aaaa 192.168.1.37"), link.calls)

        // In and out of the foreground: never paused while held.
        process.registry.currentState = Lifecycle.State.STARTED
        process.registry.currentState = Lifecycle.State.CREATED
        assertEquals(listOf("start aaaa 192.168.1.37", "resume"), link.calls)

        // Off again in the background: paused now.
        keeper.hold(false)
        assertEquals(listOf("start aaaa 192.168.1.37", "resume", "pause"), link.calls)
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

    @Test
    fun repair_with_the_same_key_restarts_with_the_scanned_ip() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val process = FakeProcess()
        process.registry.currentState = Lifecycle.State.STARTED
        val paired = MutableStateFlow<PairedSwitch?>(a)
        val link = RecordingLink()
        val keeper = ConnectionKeeper(paired, link, process.lifecycle, scope)
        assertEquals(listOf("start aaaa 192.168.1.37"), link.calls)

        // The connection itself saved a new IP: nothing.
        paired.value = a.copy(ip = "192.168.1.80")
        assertEquals(1, link.calls.size)

        // The user scanned the QR code again (same key, new IP): AppViewModel saves, then tells the keeper.
        val scanned = a.copy(ip = "192.168.1.99")
        paired.value = scanned
        keeper.repaired(scanned)
        assertEquals(listOf("start aaaa 192.168.1.37", "start aaaa 192.168.1.99"), link.calls)

        // The same pairing again: no second start, only a retry now.
        keeper.repaired(scanned)
        assertEquals("nudge", link.calls.last())
        assertEquals(3, link.calls.size)

        // Background, then back: resume (the run already has the scanned IP).
        process.registry.currentState = Lifecycle.State.CREATED
        process.registry.currentState = Lifecycle.State.STARTED
        assertEquals(listOf("pause", "resume"), link.calls.takeLast(2))
        scope.cancel()
    }

    @Test
    fun repair_to_another_key_starts_once() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val process = FakeProcess()
        process.registry.currentState = Lifecycle.State.STARTED
        val paired = MutableStateFlow<PairedSwitch?>(a)
        val link = RecordingLink()
        val keeper = ConnectionKeeper(paired, link, process.lifecycle, scope)
        val other = PairedSwitch("bbbb0000000000000000000000000000", "192.168.1.50")
        // The store's flow first, then the keeper's signal: one start, and no nudge after it (the
        // fresh run's first WrongKey wait must not be cut short).
        paired.value = other
        keeper.repaired(other)
        assertEquals(listOf("start aaaa 192.168.1.37", "start bbbb 192.168.1.50"), link.calls)
        // The same pairing once more, later: a retry now.
        keeper.repaired(other)
        assertEquals("nudge", link.calls.last())

        // The signal first, then the flow: still one start (the flow only resumes the running link).
        link.calls.clear()
        val third = PairedSwitch("cccc0000000000000000000000000000", "192.168.1.60")
        keeper.repaired(third)
        paired.value = third
        assertEquals(listOf("start cccc 192.168.1.60", "resume"), link.calls)
        scope.cancel()
    }

    @Test
    fun repair_in_the_background_restarts_on_return() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val process = FakeProcess()
        process.registry.currentState = Lifecycle.State.STARTED
        val paired = MutableStateFlow<PairedSwitch?>(a)
        val link = RecordingLink()
        val keeper = ConnectionKeeper(paired, link, process.lifecycle, scope)
        process.registry.currentState = Lifecycle.State.CREATED
        val scanned = a.copy(ip = "192.168.1.99")
        paired.value = scanned
        keeper.repaired(scanned)
        assertEquals(listOf("start aaaa 192.168.1.37", "pause"), link.calls)
        process.registry.currentState = Lifecycle.State.STARTED
        assertEquals(listOf("start aaaa 192.168.1.37", "pause", "start aaaa 192.168.1.99"), link.calls)
        scope.cancel()
    }

    @Test
    fun wifi_change_nudges_only_a_started_link_in_the_foreground() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val process = FakeProcess()
        process.registry.currentState = Lifecycle.State.CREATED
        val paired = MutableStateFlow<PairedSwitch?>(null)
        val wifi = MutableStateFlow<Any?>(null)
        val link = RecordingLink()
        ConnectionKeeper(paired, link, process.lifecycle, scope, wifi)

        // Not paired: nothing to nudge.
        process.registry.currentState = Lifecycle.State.STARTED
        wifi.value = "wifi-1"
        assertEquals(emptyList<String>(), link.calls)

        paired.value = a
        wifi.value = "wifi-2"
        assertEquals(listOf("start aaaa 192.168.1.37", "nudge"), link.calls)

        // Wi-Fi lost: nothing to retry on.
        wifi.value = null
        assertEquals(2, link.calls.size)

        // In the background a new Wi-Fi changes nothing (the link is paused).
        process.registry.currentState = Lifecycle.State.CREATED
        wifi.value = "wifi-3"
        assertEquals(listOf("start aaaa 192.168.1.37", "nudge", "pause"), link.calls)
        scope.cancel()
    }
}
