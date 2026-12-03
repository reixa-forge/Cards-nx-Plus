package dev.reixaforge.cardsnx.ui.watch

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FrameGateTest {
    private val idr = byteArrayOf(0, 0, 0, 1, 0x65, 0x11)
    private val slice = byteArrayOf(0, 0, 0, 1, 0x41, 0x22)

    /** A frame as the Switch sends it: 1 for a keyframe, else 0, then the access unit. */
    private fun frame(key: Boolean, au: ByteArray) = byteArrayOf(if (key) 1 else 0) + au

    @Test
    fun gate_waits_for_keyframe() {
        val gate = FrameGate()
        assertNull(gate.accept(frame(false, slice), 0))
        assertNull(gate.accept(frame(false, slice), 0))
        assertArrayEquals(idr, gate.accept(frame(true, idr), 0))
        assertArrayEquals(slice, gate.accept(frame(false, slice), 0))
        // Nothing to strip a payload from.
        assertNull(gate.accept(ByteArray(0), 0))
        // Starting again (a new decoder) waits for a keyframe again.
        gate.reset()
        assertNull(gate.accept(frame(false, slice), 0))
        assertArrayEquals(idr, gate.accept(frame(true, idr), 0))
    }

    @Test
    fun gate_drops_to_next_keyframe_when_behind() {
        val gate = FrameGate(maxBehind = 8)
        assertArrayEquals(idr, gate.accept(frame(true, idr), 0))
        assertArrayEquals(slice, gate.accept(frame(false, slice), 8)) // 8 behind: still fine
        assertNull(gate.accept(frame(false, slice), 9)) // more than 8: drop
        assertNull(gate.accept(frame(false, slice), 0)) // caught up, but no keyframe yet: still dropping
        assertArrayEquals(idr, gate.accept(frame(true, idr), 0))
        assertArrayEquals(slice, gate.accept(frame(false, slice), 1))
        // A keyframe while behind starts over at once.
        assertArrayEquals(idr, gate.accept(frame(true, idr), 20))
        assertArrayEquals(slice, gate.accept(frame(false, slice), 0))
    }

    @Test
    fun parameter_sets_from_keyframe() {
        val sps = byteArrayOf(0x67, 0x64, 0x00, 0x1F, 0x0A)
        val pps = byteArrayOf(0x68, 0xEE.toByte(), 0x3C)
        // 4-byte starts before SPS and PPS, a 3-byte one before the slice.
        val au = byteArrayOf(0, 0, 0, 1) + sps + byteArrayOf(0, 0, 0, 1) + pps + byteArrayOf(0, 0, 1, 0x65, 0x01, 0x02)
        val sets = AnnexB.parameterSets(au)!!
        assertArrayEquals(byteArrayOf(0, 0, 0, 1) + sps, sets.first)
        assertArrayEquals(byteArrayOf(0, 0, 0, 1) + pps, sets.second)
        assertNull(AnnexB.parameterSets(slice))
    }
}
