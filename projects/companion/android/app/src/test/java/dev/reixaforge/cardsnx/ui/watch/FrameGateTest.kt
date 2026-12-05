package dev.reixaforge.cardsnx.ui.watch

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Writes H.264 syntax elements (u(n), ue, se), then the RBSP stop bit. */
private class BitWriter {
    private val bits = ArrayList<Int>()

    fun u(n: Int, v: Int) = apply { for (i in n - 1 downTo 0) bits += (v shr i) and 1 }

    fun ue(v: Int) = apply {
        val x = v + 1
        val len = 32 - Integer.numberOfLeadingZeros(x)
        u(len - 1, 0)
        u(len, x)
    }

    fun se(v: Int) = ue(if (v > 0) 2 * v - 1 else -2 * v)

    fun bytes(): ByteArray {
        val all = ArrayList(bits).apply { add(1) }
        while (all.size % 8 != 0) all += 0
        return ByteArray(all.size / 8) { i -> (0 until 8).fold(0) { acc, j -> (acc shl 1) or all[i * 8 + j] }.toByte() }
    }
}

private val START = byteArrayOf(0, 0, 0, 1)

/** A baseline SPS with MaxFrameNum = 2^log2. */
private fun sps(log2: Int) = START + byteArrayOf(0x67, 66, 0xC0.toByte(), 31) + BitWriter().ue(0).ue(log2 - 4).ue(0).ue(0).bytes()

/** A slice NAL: [type] 5 (IDR) or 1, [ref] its nal_ref_idc != 0, then its frame_num. */
private fun slice(type: Int, ref: Boolean, frameNum: Int, log2: Int) =
    START + byteArrayOf(((if (ref) 2 else 0) shl 5 or type).toByte()) + BitWriter().ue(0).ue(if (type == 5) 7 else 5).ue(0).u(log2, frameNum).bytes()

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

    @Test
    fun switch_sets_are_the_recorders_720p_high_profile() {
        val (sps, pps) = AnnexB.SWITCH_SETS
        val au = sps + pps
        val nals = AnnexB.nalUnits(au)
        assertEquals(2, nals.size)
        assertEquals(AnnexB.NAL_SPS, au[nals[0].first].toInt() and 0x1F)
        assertEquals(AnnexB.NAL_PPS, au[nals[1].first].toInt() and 0x1F)
        assertEquals(100, au[nals[0].first + 1].toInt()) // (High)
        assertEquals(AnnexB.Sps(8, false), AnnexB.parseSps(au, nals[0]))
        // The same bytes the daemon puts in front of a keyframe (screen_nal.hpp).
        assertArrayEquals(sps, AnnexB.parameterSets(au)!!.first)
    }

    private fun key(log2: Int = 4) = byteArrayOf(1) + sps(log2) + slice(5, true, 0, log2)
    private fun p(frameNum: Int, ref: Boolean = true, log2: Int = 4) = byteArrayOf(0) + slice(1, ref, frameNum, log2)

    @Test
    fun frame_num_gap_waits_for_the_next_keyframe() {
        val gate = FrameGate()
        assertNotNull(gate.accept(key(), 0))
        // MaxFrameNum 16: 1..15, then round to 0 and 1.
        for (n in (1..15) + listOf(0, 1)) assertNotNull("frame_num $n", gate.accept(p(n), 0))
        // Non-reference frames: one more than the last reference, and again the same.
        assertNotNull(gate.accept(p(2, ref = false), 0))
        assertNotNull(gate.accept(p(2, ref = false), 0))
        assertNotNull(gate.accept(p(2), 0))
        // A lost non-reference frame breaks nothing; a lost reference frame (3) does.
        assertNull(gate.accept(p(4), 0))
        assertNull(gate.accept(p(5), 0))
        assertNotNull(gate.accept(key(), 0))
        assertNotNull(gate.accept(p(1), 0))
        // A reference frame repeating the number (only legal for second fields): something's wrong.
        assertNull(gate.accept(p(1), 0))
        assertNotNull(gate.accept(key(), 0))
        // An SPS that can't be read: nothing is checked until a readable one.
        val broken = byteArrayOf(1) + START + byteArrayOf(0x67) + slice(5, true, 0, 4)
        assertNotNull(gate.accept(broken, 0))
        assertNotNull(gate.accept(p(5), 0))
        assertNotNull(gate.accept(p(9), 0))
    }

    @Test
    fun frame_num_gap_across_the_wrap() {
        val gate = FrameGate()
        assertNotNull(gate.accept(key(), 0))
        for (n in 1..15) assertNotNull(gate.accept(p(n), 0))
        assertNull(gate.accept(p(1), 0)) // 0 went missing
        assertNull(gate.accept(p(2), 0))
        assertNotNull(gate.accept(key(), 0))
        // A larger field (MaxFrameNum 256) from the next keyframe's SPS.
        assertNotNull(gate.accept(key(log2 = 8), 0))
        for (n in 1..255) assertNotNull(gate.accept(p(n, log2 = 8), 0))
        assertNotNull(gate.accept(p(0, log2 = 8), 0))
    }

    @Test
    fun sps_and_escapes() {
        // High profile, with a scaling matrix to skip before log2_max_frame_num.
        val w = BitWriter().ue(0).ue(1).ue(0).ue(0).u(1, 0).u(1, 1)
        w.u(1, 1)
        repeat(16) { w.se(0) }
        repeat(7) { w.u(1, 0) }
        w.ue(4) // log2_max_frame_num = 8
        val high = byteArrayOf(0x67, 100, 0, 31) + w.bytes()
        assertEquals(AnnexB.Sps(8, false), AnnexB.parseSps(high, high.indices))
        assertEquals(AnnexB.Sps(4, false), AnnexB.parseSps(sps(4), 4 until sps(4).size))
        // 00 00 03 xx: the 03 is not data.
        val nal = byteArrayOf(0x41, 0, 0, 3, 1, 0, 0, 3, 0)
        assertArrayEquals(byteArrayOf(0, 0, 1, 0, 0, 0), AnnexB.unescape(nal, nal.indices))
    }

    @Test
    fun decoder_holding_frames_but_keeping_up_is_not_behind() {
        val gate = FrameGate()
        val lag = DecoderLag()
        val inside = ArrayDeque<Long>()
        var pts = 0L
        // It gives a frame out only once 10 are in (9 kept for reordering), every frame after.
        repeat(300) { i ->
            assertNotNull("frame $i", gate.accept(frame(i == 0, if (i == 0) idr else slice), lag.behind))
            lag.input(pts)
            inside.addLast(pts)
            if (inside.size >= 10) lag.output(inside.removeFirst())
            pts += 33_333
        }
        assertTrue(lag.behind <= 1)
    }

    @Test
    fun decoder_falling_behind_drops_to_the_next_keyframe() {
        val gate = FrameGate()
        val lag = DecoderLag()
        val inside = ArrayDeque<Long>()
        var pts = 0L
        var dropped = 0
        // A low-latency decoder that keeps up, then manages only every other frame.
        repeat(60) { i ->
            val out = gate.accept(frame(i == 0, if (i == 0) idr else slice), lag.behind)
            if (out == null) {
                dropped++
            } else {
                lag.input(pts)
                inside.addLast(pts)
            }
            if (inside.isNotEmpty() && (i < 10 || i % 2 == 0)) lag.output(inside.removeFirst())
            pts += 33_333
        }
        assertTrue("dropped $dropped", dropped > 0)
    }

    /** What a simulated decoder run did: the frames the gate dropped, and the most it was behind. */
    private class DecoderRun(val dropped: List<Int>, val maxBehind: Int, val maxInside: Int = 0)

    /**
     * A decoder that keeps [hold] frames for reordering (a frame comes out once one more is in) and
     * gives out everything it holds when an IDR comes in, then refills. From [stallAt] on it gives
     * out nothing.
     */
    private fun runFlushingDecoder(frames: Int, gop: Int, hold: Int = 9, stallAt: Int = Int.MAX_VALUE): DecoderRun {
        val gate = FrameGate()
        val lag = DecoderLag()
        val inside = ArrayDeque<Long>()
        val dropped = ArrayList<Int>()
        var maxBehind = 0
        var pts = 0L
        for (i in 0 until frames) {
            val isKey = i % gop == 0
            maxBehind = maxOf(maxBehind, lag.behind)
            val au = gate.accept(frame(isKey, if (isKey) idr else slice), lag.behind)
            if (au == null) {
                dropped += i
            } else {
                lag.input(pts, isKey)
                inside.addLast(pts)
                if (i < stallAt) {
                    if (isKey) {
                        while (inside.size > 1) lag.output(inside.removeFirst()) // (the flush; the IDR stays)
                    } else if (inside.size >= hold + 1) {
                        lag.output(inside.removeFirst())
                    }
                }
            }
            pts += 33_333
        }
        return DecoderRun(dropped, maxBehind)
    }

    /**
     * A decoder that keeps [hold] decoded frames and decodes [rate] frames per frame that arrives:
     * frames not decoded yet wait inside it. Decoding an IDR gives out every decoded frame it holds.
     */
    private fun runSlowDecoder(frames: Int, gop: Int, hold: Int, rate: Double): DecoderRun {
        val gate = FrameGate()
        val lag = DecoderLag()
        val undecoded = ArrayDeque<Pair<Long, Boolean>>()
        val decoded = ArrayDeque<Long>()
        val dropped = ArrayList<Int>()
        var maxBehind = 0
        var maxInside = 0
        var credit = 0.0
        var pts = 0L
        for (i in 0 until frames) {
            val isKey = i % gop == 0
            maxBehind = maxOf(maxBehind, lag.behind)
            if (gate.accept(frame(isKey, if (isKey) idr else slice), lag.behind) == null) {
                dropped += i
            } else {
                lag.input(pts, isKey)
                undecoded.addLast(pts to isKey)
            }
            credit += rate
            while (credit >= 1.0 && undecoded.isNotEmpty()) {
                credit -= 1.0
                val (p, key) = undecoded.removeFirst()
                if (key) while (decoded.isNotEmpty()) lag.output(decoded.removeFirst())
                decoded.addLast(p)
                while (decoded.size > hold) lag.output(decoded.removeFirst())
            }
            if (undecoded.isEmpty()) credit = minOf(credit, 1.0)
            maxInside = maxOf(maxInside, undecoded.size + decoded.size)
            pts += 33_333
        }
        return DecoderRun(dropped, maxBehind, maxInside)
    }

    @Test
    fun decoder_flushing_at_each_idr_is_not_behind() {
        for (hold in listOf(9, 10)) {
            val run = runFlushingDecoder(frames = 600, gop = 60, hold = hold)
            assertEquals("hold $hold", emptyList<Int>(), run.dropped)
            assertTrue("hold $hold: behind ${run.maxBehind}", run.maxBehind <= 1)
        }
    }

    @Test
    fun decoder_that_stalls_is_still_behind() {
        // Mid-GOP, with the hold learned (9): behind once more than 9 + 8 are inside.
        val mid = runFlushingDecoder(frames = 300, gop = 60, stallAt = 200).dropped
        assertTrue("dropped $mid", mid.isNotEmpty() && mid.first() in 200..215)
        // Right at an IDR, before the hold is learned again (the baseline stands in): still caught.
        val atKey = runFlushingDecoder(frames = 300, gop = 60, stallAt = 240).dropped
        assertTrue("dropped $atKey", atKey.isNotEmpty() && atKey.first() in 240..270)
    }

    @Test
    fun decoder_slowly_falling_behind_is_caught() {
        // Holds 9, decodes at 0.97x the frame rate: the backlog grows by 0.03 frames per frame and
        // an IDR's flush doesn't clear it. Each hold learned again is capped at the first (9), so the
        // backlog shows as behind and the gate catches up at a keyframe.
        val run = runSlowDecoder(frames = 1200, gop = 60, hold = 9, rate = 0.97)
        assertTrue("dropped ${run.dropped.take(3)}", run.dropped.isNotEmpty() && run.dropped.first() <= 330)
        assertTrue("inside at most ${run.maxInside}", run.maxInside <= 9 + 8 + 3)
        // Keeping up at full speed, the same decoder drops nothing.
        val keepsUp = runSlowDecoder(frames = 1200, gop = 60, hold = 9, rate = 1.0)
        assertEquals(emptyList<Int>(), keepsUp.dropped)
        assertTrue(keepsUp.maxBehind <= 1)
    }
}
