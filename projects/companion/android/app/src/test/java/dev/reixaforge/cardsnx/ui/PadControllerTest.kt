package dev.reixaforge.cardsnx.ui

import dev.reixaforge.cardsnx.connection.Clock
import dev.reixaforge.cardsnx.protocol.Command
import dev.reixaforge.cardsnx.protocol.PadButton
import dev.reixaforge.cardsnx.protocol.PadCmd
import dev.reixaforge.cardsnx.ui.remote.PadController
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PadControllerTest {
    private val sent = mutableListOf<Command>()

    private fun TestScope.controller() = PadController(
        send = { sent += it; true },
        scope = backgroundScope,
        clock = Clock { testScheduler.currentTime },
    )

    private fun pad(b: Long = 0, x: Float = 0f, y: Float = 0f, rx: Float = 0f, ry: Float = 0f) = PadCmd(b, x, y, rx, ry)

    @Test
    fun press_release_sends_bits() = runTest {
        val pad = controller()
        pad.press(PadButton.A)
        pad.press(PadButton.A) // already held: nothing new
        pad.press(PadButton.Up)
        assertEquals(setOf(PadButton.A, PadButton.Up), pad.pressed.value)
        pad.release(PadButton.A)
        pad.release(PadButton.Up)
        pad.release(PadButton.Up) // not held: nothing new
        assertEquals(listOf(pad(1), pad(8193), pad(8192), pad(0)), sent)
        assertTrue(pad.pressed.value.isEmpty())

        sent.clear()
        pad.press(PadButton.Home)
        pad.press(PadButton.Capture)
        assertEquals(listOf(pad(262144), pad(262144 + 524288)), sent)
    }

    @Test
    fun held_button_resent_every_2500ms() = runTest {
        val pad = controller()
        pad.press(PadButton.B)
        runCurrent()
        assertEquals(1, sent.size)
        advanceTimeBy(2_499)
        assertEquals(1, sent.size)
        advanceTimeBy(2)
        assertEquals(listOf(pad(2), pad(2)), sent)
        advanceTimeBy(2_500)
        assertEquals(3, sent.size)

        // A change resets the clock: the next resend is 2500 ms after it.
        advanceTimeBy(1_000)
        pad.press(PadButton.X)
        assertEquals(4, sent.size)
        advanceTimeBy(2_499)
        assertEquals(4, sent.size)
        advanceTimeBy(2)
        assertEquals(pad(2 + 4), sent.last())

        // Let go: the empty pad once, then quiet.
        pad.release(PadButton.B)
        pad.release(PadButton.X)
        val count = sent.size
        advanceTimeBy(20_000)
        assertEquals(count, sent.size)
        assertEquals(pad(0), sent.last())

        // A stick off-centre counts as held too.
        pad.stick(false, 0.5f, 0f)
        advanceTimeBy(2_501)
        assertEquals(listOf(pad(rx = 0.5f), pad(rx = 0.5f)), sent.takeLast(2))
    }

    @Test
    fun stick_throttled_to_70ms() = runTest {
        val pad = controller()
        pad.stick(true, 0.5f, 0f) // t=0: at once
        assertEquals(listOf(pad(x = 0.5f)), sent)
        advanceTimeBy(10)
        pad.stick(true, 0.6f, 0f) // t=10: waits for t=70
        advanceTimeBy(10)
        pad.stick(true, 0.7f, 0.25f) // t=20: the waiting send takes it
        advanceTimeBy(48) // t=68
        assertEquals(1, sent.size)
        advanceTimeBy(3) // t=71
        assertEquals(listOf(pad(x = 0.5f), pad(x = 0.7f, y = 0.25f)), sent)

        // Rounded to 2 decimals and clamped; NaN reads as 0.
        advanceTimeBy(100)
        pad.stick(true, 0.123f, 7f)
        assertEquals(pad(x = 0.12f, y = 1f), sent.last())
        advanceTimeBy(100)
        pad.stick(false, Float.NaN, -3f)
        assertEquals(pad(x = 0.12f, y = 1f, rx = 0f, ry = -1f), sent.last())
        // The same position again sends nothing.
        val count = sent.size
        advanceTimeBy(100)
        pad.stick(false, 0f, -1f)
        assertEquals(count, sent.size)

        // Back to the centre goes at once, even inside the 70 ms.
        advanceTimeBy(100)
        pad.stick(true, 0.3f, 0.3f)
        advanceTimeBy(5)
        pad.stick(true, 0f, 0f)
        assertEquals(pad(rx = 0f, ry = -1f), sent.last())
        advanceTimeBy(200)
        assertEquals(pad(rx = 0f, ry = -1f), sent.last())

        // Never more than one stick send per 70 ms while dragging.
        sent.clear()
        repeat(100) { i ->
            pad.stick(true, (i % 10) / 10f + 0.05f, 0f)
            advanceTimeBy(7)
        }
        advanceTimeBy(100)
        assertTrue("sends: ${sent.size}", sent.size in 9..12)
        assertEquals(pad(x = 0.95f, ry = -1f), sent.last())
    }

    @Test
    fun release_all_on_exit() = runTest {
        val pad = controller()
        pad.releaseAll() // nothing held: nothing to say
        assertEquals(emptyList<Command>(), sent)

        pad.press(PadButton.ZR)
        pad.stick(true, 0.3f, -0.4f)
        advanceTimeBy(30)
        pad.stick(false, 1f, 0f) // waiting for its 70 ms
        pad.releaseAll()
        assertEquals(pad(0), sent.last())
        assertTrue(pad.pressed.value.isEmpty())
        val count = sent.size
        advanceTimeBy(10_000)
        assertEquals("no resend, no late stick send", count, sent.size)

        // A release after it (the finger lifting later) adds nothing.
        pad.release(PadButton.ZR)
        assertEquals(count, sent.size)
    }
}
