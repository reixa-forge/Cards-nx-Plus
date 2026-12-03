package dev.reixaforge.cardsnx.ui.watch

import dev.reixaforge.cardsnx.protocol.Command
import dev.reixaforge.cardsnx.protocol.Screen
import dev.reixaforge.cardsnx.protocol.ScreenOff
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A decoder that keeps what it was given. */
private class FakePlayer(var behind: Int = 0) : VideoPlayer {
    val fed = mutableListOf<Pair<ByteArray, Boolean>>()
    var released = false

    override val queued: Int get() = behind

    override fun feed(annexB: ByteArray, keyframe: Boolean) {
        check(!released) { "fed after release" }
        fed += annexB to keyframe
    }

    override fun release() {
        released = true
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class WatchLifecycleTest {
    private val sent = mutableListOf<Command>()
    private val frames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 16)
    private val key = byteArrayOf(1, 0, 0, 0, 1, 0x65, 0x11)
    private val delta = byteArrayOf(0, 0, 0, 0, 1, 0x41, 0x22)

    private fun session(online: MutableStateFlow<Boolean>? = null) =
        if (online == null) WatchSession(send = { sent += it; true }, frames = frames)
        else WatchSession(send = { sent += it; true }, frames = frames, online = online)

    @Test
    fun screen_repeats_every_4s() = runTest {
        val s = session()
        s.start(backgroundScope)
        runCurrent()
        assertEquals(listOf<Command>(Screen), sent)
        advanceTimeBy(3_999)
        assertEquals(1, sent.size)
        advanceTimeBy(2)
        assertEquals(listOf<Command>(Screen, Screen), sent)
        advanceTimeBy(4_000)
        assertEquals(3, sent.size)
        // Started twice (a lifecycle catch-up): still one repeat.
        s.start(backgroundScope)
        advanceTimeBy(4_000)
        assertEquals(4, sent.size)
        s.stop()
        advanceTimeBy(20_000)
        assertEquals(listOf<Command>(Screen, Screen, Screen, Screen, ScreenOff), sent)
    }

    @Test
    fun leaving_watch_sends_screen_off_and_releases() = runTest {
        val s = session()
        val player = FakePlayer()
        s.attach { player }
        s.start(backgroundScope)
        runCurrent()
        frames.emit(delta) // before any keyframe: not for the decoder
        frames.emit(key)
        frames.emit(delta)
        runCurrent()
        assertEquals(2, player.fed.size)
        assertArrayEquals(key.copyOfRange(1, key.size), player.fed[0].first)
        assertTrue(player.fed[0].second)
        assertFalse(player.fed[1].second)

        s.rendered()
        assertTrue(s.showing.value)

        s.stop()
        assertEquals(ScreenOff, sent.last())
        assertTrue(player.released)
        assertFalse(s.showing.value)

        // Nothing after leaving: no frames fed, no more asking, one screen_off only.
        frames.emit(key)
        advanceTimeBy(20_000)
        assertEquals(2, player.fed.size)
        assertEquals(listOf<Command>(Screen, ScreenOff), sent)
        s.stop()
        s.detach()
        assertEquals(1, sent.count { it == ScreenOff })
    }

    @Test
    fun background_releases_and_starts_again_at_a_keyframe() = runTest {
        val s = session()
        val first = FakePlayer()
        s.attach { first }
        s.start(backgroundScope)
        runCurrent()
        frames.emit(key)
        runCurrent()
        assertEquals(1, first.fed.size)

        // To the background: the lifecycle stops, then the surface goes.
        s.stop()
        s.detach()
        assertTrue(first.released)
        assertEquals(ScreenOff, sent.last())

        // Back: asks again; the new surface's decoder starts at the next keyframe.
        val second = FakePlayer()
        s.start(backgroundScope)
        runCurrent()
        assertEquals(Screen, sent.last())
        frames.emit(key) // no surface yet: dropped
        runCurrent()
        s.attach { second }
        frames.emit(delta)
        frames.emit(key)
        runCurrent()
        assertEquals(1, second.fed.size)
        assertTrue(second.fed[0].second)
        assertEquals(1, first.fed.size)
    }

    @Test
    fun surface_gone_releases_the_decoder() = runTest {
        val s = session()
        val player = FakePlayer()
        s.attach { player }
        s.start(backgroundScope)
        runCurrent()
        frames.emit(key)
        runCurrent()
        s.rendered()
        s.detach()
        assertTrue(player.released)
        assertFalse(s.showing.value)
        frames.emit(key)
        runCurrent()
        assertEquals(1, player.fed.size)
    }

    @Test
    fun decoder_behind_waits_for_the_next_keyframe() = runTest {
        val s = session()
        val player = FakePlayer()
        s.attach { player }
        s.start(backgroundScope)
        runCurrent()
        frames.emit(key)
        runCurrent()
        player.behind = 9
        frames.emit(delta)
        runCurrent()
        player.behind = 0
        frames.emit(delta)
        frames.emit(key)
        runCurrent()
        assertEquals(listOf(true, true), player.fed.map { it.second })
    }

    @Test
    fun waiting_until_the_first_frame_and_asks_again_when_back_online() = runTest {
        val online = MutableStateFlow(true)
        val s = session(online)
        s.attach { FakePlayer() }
        assertFalse(s.showing.value)
        s.rendered() // not watching: ignored
        assertFalse(s.showing.value)
        s.start(backgroundScope)
        runCurrent()
        assertFalse(s.showing.value)
        s.rendered()
        assertTrue(s.showing.value)
        assertEquals(1, sent.size)

        online.value = false
        runCurrent()
        online.value = true
        runCurrent()
        assertEquals(listOf<Command>(Screen, Screen), sent)
        s.stop()
    }

    @Test
    fun reconnect_drops_frames_until_a_keyframe() = runTest {
        val online = MutableStateFlow(true)
        val s = session(online)
        val player = FakePlayer()
        s.attach { player }
        s.start(backgroundScope)
        runCurrent()
        frames.emit(key)
        frames.emit(delta)
        runCurrent()
        assertEquals(2, player.fed.size)

        // The link drops and comes back: frames were lost on the way.
        online.value = false
        runCurrent()
        online.value = true
        runCurrent()
        frames.emit(delta)
        frames.emit(delta)
        runCurrent()
        assertEquals(2, player.fed.size)
        frames.emit(key)
        frames.emit(delta)
        runCurrent()
        assertEquals(listOf(true, false, true, false), player.fed.map { it.second })
        s.stop()
    }

    @Test
    fun unplayable_after_three_failed_decoders_in_a_row() = runTest {
        val s = session()
        s.attach { FakePlayer() }
        s.start(backgroundScope)
        runCurrent()
        s.openFailed()
        s.openFailed()
        s.rendered() // one worked: the count starts over
        s.openFailed()
        s.openFailed()
        assertFalse(s.unplayable.value)
        s.openFailed()
        assertTrue(s.unplayable.value)
        // Watching again (or a new surface) tries afresh.
        s.stop()
        s.start(backgroundScope)
        assertFalse(s.unplayable.value)
        s.openFailed()
        s.openFailed()
        s.openFailed()
        assertTrue(s.unplayable.value)
        s.attach { FakePlayer() }
        assertFalse(s.unplayable.value)
        s.stop()
    }

    /** A decoder that is stuck inside [feed] (a codec being set up) until [unblock]. */
    private class StuckPlayer : VideoPlayer {
        val entered = java.util.concurrent.CountDownLatch(1)
        private val gate = java.util.concurrent.CountDownLatch(1)
        @Volatile var released = false
        override val queued: Int get() = 0

        override fun feed(annexB: ByteArray, keyframe: Boolean) {
            entered.countDown()
            gate.await(10, java.util.concurrent.TimeUnit.SECONDS)
        }

        override fun release() {
            released = true
        }

        fun unblock() = gate.countDown()
    }

    /** Runs [leave] on another thread while a frame is stuck in the decoder; true if it came back in time. */
    private fun leavesWhileFeedIsStuck(leave: (WatchSession) -> Unit): Boolean {
        val stuckFrames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 16)
        val s = WatchSession(send = { true }, frames = stuckFrames)
        val player = StuckPlayer()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        try {
            s.attach { player }
            s.start(scope, kotlinx.coroutines.Dispatchers.Default)
            kotlinx.coroutines.runBlocking { stuckFrames.subscriptionCount.first { it > 0 } }
            check(stuckFrames.tryEmit(key))
            assertTrue("feed never started", player.entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            val done = java.util.concurrent.CountDownLatch(1)
            Thread { leave(s); done.countDown() }.start()
            return done.await(2, java.util.concurrent.TimeUnit.SECONDS)
        } finally {
            player.unblock()
            scope.cancel()
        }
    }

    @Test
    fun detach_does_not_wait_for_a_frame_stuck_in_the_decoder() {
        assertTrue("detach waited for feed", leavesWhileFeedIsStuck { it.detach() })
    }

    @Test
    fun stop_does_not_wait_for_a_frame_stuck_in_the_decoder() {
        assertTrue("stop waited for feed", leavesWhileFeedIsStuck { it.stop() })
    }
}
