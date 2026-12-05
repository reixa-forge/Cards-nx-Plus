package dev.reixaforge.cardsnx.ui.watch

/** The first byte of a screen frame from the Switch: 1 for a keyframe, else 0. */
const val KEYFRAME: Byte = 1

/**
 * Which of the Switch's screen frames go to the decoder (the page's `waitKey`). Each frame is a
 * byte (1 a keyframe, else 0) then one H.264 Annex-B access unit. Nothing passes until the first
 * keyframe; when the decoder is more than [maxBehind] frames behind (see [DecoderLag]), or a
 * reference frame went missing on the way ([FrameNumCheck]), it drops everything until the next
 * keyframe, which catches the picture up at once instead of smearing it.
 */
class FrameGate(private val maxBehind: Int = 8) {
    private var waitKey = true
    private val frameNums = FrameNumCheck()

    /** The access unit (the flag byte stripped) to decode, or null to drop [frame]. */
    @Synchronized
    fun accept(frame: ByteArray, queued: Int): ByteArray? {
        if (frame.size < 2) return null
        val key = frame[0] == KEYFRAME
        if (queued > maxBehind) waitKey = true
        if (waitKey && !key) return null
        val au = frame.copyOfRange(1, frame.size)
        if (!frameNums.next(au, key)) {
            waitKey = true // (a reference frame was lost: the next ones would smear)
            return null
        }
        waitKey = false
        return au
    }

    /** A new decoder, or frames may have been lost (a reconnect): wait for a keyframe again. */
    @Synchronized
    fun reset() {
        waitKey = true
    }
}

/**
 * Notices a lost reference frame from the slices' `frame_num` (H.264 7.4.3): after a reference
 * picture, the next picture's `frame_num` is one more, modulo MaxFrameNum (the stream has no fields). The field's
 * size comes from the SPS (the Switch puts one in every keyframe); with no SPS seen, nothing is
 * checked.
 */
class FrameNumCheck {
    private var sps: AnnexB.Sps? = null
    private var prevRef = -1

    /** False when [au] shows that a reference frame before it is missing. */
    fun next(au: ByteArray, key: Boolean): Boolean {
        var slice: IntRange? = null
        for (nal in AnnexB.nalUnits(au)) {
            when (au[nal.first].toInt() and 0x1F) {
                AnnexB.NAL_SPS -> sps = AnnexB.parseSps(au, nal) // (unreadable: nothing checked)
                1, AnnexB.NAL_IDR -> if (slice == null) slice = nal
            }
        }
        val s = sps
        val nal = slice
        if (s == null || nal == null) {
            if (key) prevRef = -1
            return true
        }
        val type = au[nal.first].toInt() and 0x1F
        val ref = ((au[nal.first].toInt() shr 5) and 3) != 0
        val frameNum = AnnexB.frameNum(au, nal, s) ?: return true.also { if (key) prevRef = -1 }
        if (type == AnnexB.NAL_IDR || key) {
            prevRef = frameNum
            return true
        }
        val max = 1 shl s.log2MaxFrameNum
        // Every frame after a reference frame is one more (equal only for second fields: none here).
        val ok = prevRef < 0 || frameNum == (prevRef + 1) % max
        if (!ok) {
            prevRef = -1
            return false
        }
        if (ref) prevRef = frameNum
        return true
    }
}

/**
 * How far behind a decoder is, in frames: the frames it holds beyond what it always holds (a
 * decoder without low-latency mode keeps several for reordering, about 9 at 720p, and still keeps
 * up). That steady hold is learned again after every keyframe: the fewest frames left inside after
 * an output of a frame from that keyframe on. Outputs of older frames (a decoder may give out all it
 * holds when an IDR comes in) don't count, so such a flush never makes the hold look smaller.
 *
 * The first hold learned for a decoder is its baseline: a hold learned again later is never more
 * than that, so a decoder slowly falling behind can't pass its backlog off as hold. Until the hold
 * is learned again after a keyframe the baseline stands in for it (16, H.264's most, before there is
 * one). A decoder that stalls still counts as behind: frames pile up inside past the hold (or wait
 * for input buffers, counted by the player).
 */
class DecoderLag {
    private val inside = ArrayDeque<Long>()
    private var hold = UNKNOWN_HOLD
    private var learned = false
    private var keyPts = Long.MIN_VALUE
    private var baseline = -1

    /** A frame went into the decoder ([key]: a keyframe, after which the hold is learned again). */
    fun input(ptsUs: Long, key: Boolean = false) {
        inside.addLast(ptsUs)
        if (key) {
            keyPts = ptsUs
            hold = if (baseline >= 0) baseline else UNKNOWN_HOLD
            learned = false
        }
    }

    /** The decoder gave out the frame stamped [ptsUs] (any before it are gone too). */
    fun output(ptsUs: Long) {
        while (inside.isNotEmpty() && inside.first() <= ptsUs) inside.removeFirst()
        if (ptsUs < keyPts) return // (flushed out before the keyframe: says nothing of the hold)
        val now = if (baseline >= 0) minOf(inside.size, baseline) else inside.size
        hold = if (learned) minOf(hold, now) else now
        learned = true
        if (baseline < 0) baseline = hold
    }

    /** Frames behind, beyond the steady hold. */
    val behind: Int get() = (inside.size - hold).coerceAtLeast(0)

    /** A new decoder. */
    fun reset() {
        inside.clear()
        hold = UNKNOWN_HOLD
        learned = false
        keyPts = Long.MIN_VALUE
        baseline = -1
    }

    private companion object {
        const val UNKNOWN_HOLD = 16
    }
}

/** H.264 Annex-B access units: NAL units after `00 00 01` (or `00 00 00 01`) start codes. */
object AnnexB {
    const val NAL_IDR = 5
    const val NAL_SPS = 7
    const val NAL_PPS = 8
    private val START = byteArrayOf(0, 0, 0, 1)

    /** What the slices' `frame_num` needs from the SPS. */
    data class Sps(val log2MaxFrameNum: Int, val separateColourPlane: Boolean)

    /** Each NAL unit's bytes (header first, no start code) as [from, to) ranges. */
    fun nalUnits(au: ByteArray): List<IntRange> {
        val starts = ArrayList<Int>()
        var i = 0
        while (i + 2 < au.size) {
            if (au[i].toInt() == 0 && au[i + 1].toInt() == 0 && au[i + 2].toInt() == 1) {
                starts += i + 3
                i += 3
            } else {
                i++
            }
        }
        return starts.mapIndexed { n, from ->
            var to = if (n + 1 < starts.size) starts[n + 1] - 3 else au.size
            while (to > from && au[to - 1].toInt() == 0) to-- // (a 4-byte start's leading zero)
            from until to
        }.filter { !it.isEmpty() }
    }

    /**
     * The SPS and PPS of the Switch's recorder (1280x720, High profile, level 3.2), each with a
     * 4-byte start code. It sends its own only when a game starts, so a keyframe from a Switch build
     * that doesn't add them (see the daemon's screen_nal.hpp) has none: these stand in.
     */
    val SWITCH_SETS: Pair<ByteArray, ByteArray>
        get() = Pair(
            START + byteArrayOf(0x67, 0x64, 0x0C, 0x20, 0xAC.toByte(), 0x2B, 0x40, 0x28, 0x02, 0xDD.toByte(), 0x35, 0x01, 0x0D, 0x01, 0xE0.toByte(), 0x80.toByte()),
            START + byteArrayOf(0x68, 0xEE.toByte(), 0x3C, 0xB0.toByte()),
        )

    /** The SPS and PPS in [au], each with a 4-byte start code (as a decoder's csd-0 and csd-1). */
    fun parameterSets(au: ByteArray): Pair<ByteArray, ByteArray>? {
        var sps: ByteArray? = null
        var pps: ByteArray? = null
        for (nal in nalUnits(au)) {
            val bytes = START + au.copyOfRange(nal.first, nal.last + 1)
            when (au[nal.first].toInt() and 0x1F) {
                NAL_SPS -> if (sps == null) sps = bytes
                NAL_PPS -> if (pps == null) pps = bytes
            }
        }
        return if (sps != null && pps != null) sps to pps else null
    }

    /** A NAL unit's payload after its header byte, emulation-prevention bytes (00 00 03) removed. */
    fun unescape(au: ByteArray, nal: IntRange): ByteArray {
        val out = java.io.ByteArrayOutputStream(nal.last - nal.first)
        var zeros = 0
        for (i in nal.first + 1..nal.last) {
            val b = au[i].toInt() and 0xFF
            if (zeros >= 2 && b == 3) {
                zeros = 0
                continue
            }
            out.write(b)
            zeros = if (b == 0) zeros + 1 else 0
        }
        return out.toByteArray()
    }

    /** The SPS fields [Sps] keeps, up to `log2_max_frame_num_minus4` (7.3.2.1.1), or null. */
    fun parseSps(au: ByteArray, nal: IntRange): Sps? = try {
        val r = Bits(unescape(au, nal))
        val profile = r.u(8)
        r.u(16) // (constraint flags, level)
        r.ue() // seq_parameter_set_id
        var separate = false
        if (profile in HIGH_PROFILES) {
            val chroma = r.ue()
            if (chroma == 3) separate = r.u(1) == 1
            r.ue() // bit_depth_luma_minus8
            r.ue() // bit_depth_chroma_minus8
            r.u(1) // qpprime_y_zero_transform_bypass_flag
            if (r.u(1) == 1) { // seq_scaling_matrix_present_flag
                for (i in 0 until if (chroma != 3) 8 else 12) {
                    if (r.u(1) == 1) skipScalingList(r, if (i < 6) 16 else 64)
                }
            }
        }
        val log2 = r.ue() + 4
        if (log2 in 4..16) Sps(log2, separate) else null
    } catch (e: IndexOutOfBoundsException) {
        null
    }

    /** A slice's `frame_num` (7.3.3), or null if the slice is too short. */
    fun frameNum(au: ByteArray, nal: IntRange, sps: Sps): Int? = try {
        val r = Bits(unescape(au, nal))
        r.ue() // first_mb_in_slice
        r.ue() // slice_type
        r.ue() // pic_parameter_set_id
        if (sps.separateColourPlane) r.u(2)
        r.u(sps.log2MaxFrameNum)
    } catch (e: IndexOutOfBoundsException) {
        null
    }

    private fun skipScalingList(r: Bits, size: Int) {
        var last = 8
        var next = 8
        for (j in 0 until size) {
            if (next != 0) next = (last + r.se() + 256) % 256
            if (next != 0) last = next
        }
    }

    private val HIGH_PROFILES = setOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)
}

/** Reads bits, most significant first; past the end throws [IndexOutOfBoundsException]. */
class Bits(private val data: ByteArray) {
    private var pos = 0

    fun u(n: Int): Int {
        var v = 0
        repeat(n) {
            val byte = data[pos ushr 3].toInt()
            v = (v shl 1) or ((byte shr (7 - (pos and 7))) and 1)
            pos++
        }
        return v
    }

    /** Exp-Golomb, unsigned. */
    fun ue(): Int {
        var zeros = 0
        while (u(1) == 0) {
            zeros++
            if (zeros > 31) throw IndexOutOfBoundsException("bad exp-golomb")
        }
        return ((1 shl zeros) - 1) + u(zeros)
    }

    /** Exp-Golomb, signed. */
    fun se(): Int {
        val k = ue()
        return if ((k and 1) == 1) (k + 1) / 2 else -(k / 2)
    }
}
