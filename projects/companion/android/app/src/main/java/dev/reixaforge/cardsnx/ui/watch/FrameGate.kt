package dev.reixaforge.cardsnx.ui.watch

/** The first byte of a screen frame from the Switch: 1 for a keyframe, else 0. */
const val KEYFRAME: Byte = 1

/**
 * Which of the Switch's screen frames go to the decoder (the page's `waitKey`). Each frame is a
 * byte (1 a keyframe, else 0) then one H.264 Annex-B access unit. Nothing passes until the first
 * keyframe; when the decoder has more than [maxBehind] frames still to show, it drops everything
 * until the next keyframe, which catches the picture up at once.
 */
class FrameGate(private val maxBehind: Int = 8) {
    private var waitKey = true

    /** The access unit (the flag byte stripped) to decode, or null to drop [frame]. */
    @Synchronized
    fun accept(frame: ByteArray, queued: Int): ByteArray? {
        if (frame.size < 2) return null
        val key = frame[0] == KEYFRAME
        if (queued > maxBehind) waitKey = true
        if (waitKey && !key) return null
        waitKey = false
        return frame.copyOfRange(1, frame.size)
    }

    /** A new decoder: wait for a keyframe again. */
    @Synchronized
    fun reset() {
        waitKey = true
    }
}

/** H.264 Annex-B access units: NAL units after `00 00 01` (or `00 00 00 01`) start codes. */
object AnnexB {
    private const val SPS = 7
    private const val PPS = 8
    private val START = byteArrayOf(0, 0, 0, 1)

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

    /** The SPS and PPS in [au], each with a 4-byte start code (as a decoder's csd-0 and csd-1). */
    fun parameterSets(au: ByteArray): Pair<ByteArray, ByteArray>? {
        var sps: ByteArray? = null
        var pps: ByteArray? = null
        for (nal in nalUnits(au)) {
            val bytes = START + au.copyOfRange(nal.first, nal.last + 1)
            when (au[nal.first].toInt() and 0x1F) {
                SPS -> if (sps == null) sps = bytes
                PPS -> if (pps == null) pps = bytes
            }
        }
        return if (sps != null && pps != null) sps to pps else null
    }
}
