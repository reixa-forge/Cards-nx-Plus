package dev.reixaforge.cardsnx.ui.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LatencyTest {
    @Test fun first_reading_is_taken_as_is_then_smoothed() {
        val m = LatencyMeter()
        m.roundTrip(10)
        assertEquals(Latency(10, null), m.now.value)
        m.roundTrip(20) // 10 + 0.2 * 10
        assertEquals(12, m.now.value.networkMs)
        m.decoded(15_400)
        assertEquals(15, m.now.value.decodeMs)
    }

    @Test fun impossible_readings_are_left_out_and_reset_clears() {
        val m = LatencyMeter()
        m.roundTrip(-3)
        m.decoded(9_000_000_000)
        assertEquals(Latency(), m.now.value)
        m.roundTrip(8)
        m.reset()
        assertEquals(Latency(), m.now.value)
    }

    @Test fun text_names_what_was_measured() {
        assertNull(latencyText(Latency()))
        assertEquals("Network 6 ms · decode 12 ms", latencyText(Latency(6, 12)))
        assertEquals("Decode 12 ms", latencyText(Latency(null, 12)))
    }
}
