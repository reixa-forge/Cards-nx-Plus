package dev.reixaforge.cardsnx.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class PadTest {
    @Test
    fun pad_bits_match_page() {
        assertEquals(1L, padBits(setOf(PadButton.A)))
        assertEquals(8192L, padBits(setOf(PadButton.Up)))
        assertEquals(262144L, padBits(setOf(PadButton.Home)))
        assertEquals(524288L, padBits(setOf(PadButton.Capture)))
        assertEquals(8193L, padBits(setOf(PadButton.A, PadButton.Up)))
        assertEquals(0L, padBits(emptySet()))
        val expected = mapOf(
            PadButton.A to 0, PadButton.B to 1, PadButton.X to 2, PadButton.Y to 3, PadButton.L to 6, PadButton.R to 7,
            PadButton.ZL to 8, PadButton.ZR to 9, PadButton.Plus to 10, PadButton.Minus to 11, PadButton.Left to 12,
            PadButton.Up to 13, PadButton.Right to 14, PadButton.Down to 15, PadButton.Home to 18, PadButton.Capture to 19,
        )
        assertEquals(expected.size, PadButton.entries.size)
        for ((b, bit) in expected) assertEquals(b.name, bit, b.bit)
    }

    @Test
    fun stick_rounding_and_clamp() {
        assertEquals(1f, stickValue(1.7f), 0f)
        assertEquals(-1f, stickValue(-3f), 0f)
        assertEquals(0.33f, stickValue(0.3333f), 0f)
        assertEquals(0.67f, stickValue(0.666f), 0f)
        assertEquals(-0.5f, stickValue(-0.499f), 0f)
        assertEquals(0f, stickValue(0.004f), 0f)
        assertEquals(0f, stickValue(Float.NaN), 0f)
        // negative zero is sent as plain 0
        assertEquals("0.0", stickValue(-0.001f).toString())
    }
}
