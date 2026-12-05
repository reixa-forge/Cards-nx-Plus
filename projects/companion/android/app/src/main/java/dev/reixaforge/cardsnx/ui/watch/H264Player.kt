package dev.reixaforge.cardsnx.ui.watch

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteBuffer

/** The Switch's screen stream: 1280x720 at 30 fps, H.264. */
const val VIDEO_WIDTH = 1280
const val VIDEO_HEIGHT = 720
private const val VIDEO_FPS = 30
private const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC

/** Room for the largest frame the Switch sends (its recorder's 0x60000, plus parameter sets). */
private const val MAX_INPUT = 512 * 1024

/** What [WatchSession] needs of a decoder (so the session is tested without MediaCodec). */
interface VideoPlayer {
    /**
     * How many frames behind the decoder is: frames waiting for an input buffer, plus frames inside
     * it beyond what it always holds (see [DecoderLag]).
     */
    val queued: Int

    /** One Annex-B access unit; nothing happens until the first [keyframe]. */
    fun feed(annexB: ByteArray, keyframe: Boolean)

    /** Lets go of the decoder; [feed] does nothing afterwards (also one still running on another thread). */
    fun release()
}

/**
 * The phone's H.264 decoder drawing onto [surface] (a SurfaceView's), in callback mode on its own
 * thread. It is set up from the first keyframe (its SPS and PPS; the Switch puts them in every
 * keyframe), with the low-latency hints where the decoder has them. Each frame's timestamp is its
 * arrival time on the [System.nanoTime] clock and every decoded frame is rendered at once, so the
 * display shows the newest one and drops any that are already late. A decoder error drops the
 * decoder; the next keyframe starts a new one. [onRendered] runs (on the decoder's thread) for the
 * first frame shown by each decoder; [onOpenFailed] each time no decoder could be set up;
 * [onDecoded] for every frame shown, with the microseconds it spent in the decoder.
 *
 * Setting a decoder up and letting one go can take a while, so neither happens under [lock]
 * (which [release] and the decoder's callbacks need): the decoder is made and started outside it,
 * then published under it, or released at once if [release] came meanwhile.
 * [newDecoder] makes the unconfigured decoder (tests give their own).
 */
class H264Player(
    private val surface: Surface,
    private val onRendered: () -> Unit = {},
    private val onOpenFailed: () -> Unit = {},
    private val newDecoder: (() -> MediaCodec?)? = null,
    private val onDecoded: (Long) -> Unit = {},
) : VideoPlayer {
    private class Input(val data: ByteArray, val key: Boolean, val ptsUs: Long)

    private val lock = Any()
    private val thread = HandlerThread("cardsnx-video").apply { start() }
    private val handler = Handler(thread.looper)

    private var codec: MediaCodec? = null

    /** A decoder being set up by [feed] (not yet [codec]): its callbacks already count. */
    private var opening: MediaCodec? = null
    private var broken = false
    private var released = false
    private var shown = false
    private var lastPts = 0L

    /** Input buffers the decoder offered and nothing was put in yet. */
    private val free = ArrayDeque<Int>()

    /** Frames waiting for an input buffer. */
    private val waiting = ArrayDeque<Input>()

    /** Frames in the decoder that have not come out yet, beyond its steady hold. */
    private val lag = DecoderLag()

    override val queued: Int get() = synchronized(lock) { waiting.size + lag.behind }

    private val callback = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(c: MediaCodec, index: Int) {
            synchronized(lock) {
                if ((c !== codec && c !== opening) || broken) return
                free.addLast(index)
                drain(c)
            }
        }

        override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            var first = false
            var picture = false
            synchronized(lock) {
                if ((c !== codec && c !== opening) || broken) return
                picture = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                if (picture) lag.output(info.presentationTimeUs)
                try {
                    c.releaseOutputBuffer(index, picture)
                } catch (e: IllegalStateException) { // (CodecException too)
                    broken = true
                    return
                }
                if (picture && !shown) {
                    shown = true
                    first = true
                }
            }
            if (first) onRendered()
            // Its timestamp is when it was fed (see [feed]): the time it spent in the decoder.
            if (picture) onDecoded(System.nanoTime() / 1_000 - info.presentationTimeUs)
        }

        override fun onError(c: MediaCodec, e: MediaCodec.CodecException) {
            synchronized(lock) { if (c === codec) broken = true }
        }

        override fun onOutputFormatChanged(c: MediaCodec, format: MediaFormat) = Unit
    }

    override fun feed(annexB: ByteArray, keyframe: Boolean) {
        // A failed decoder goes first (outside the lock: stopping it can take a moment), and the
        // surface is free again before a new one is set up on it.
        val stale = synchronized(lock) {
            if (released) return
            if (broken) {
                broken = false
                takeCodec()
            } else {
                null
            }
        }
        stale?.let(::quietRelease)
        var c = synchronized(lock) {
            if (released) return
            codec
        }
        if (c == null) {
            if (!keyframe) return
            val opened = open(annexB)
            if (opened == null) {
                if (!synchronized(lock) { released }) onOpenFailed()
                return
            }
            // Published only if nobody released the player (or took the surface) meanwhile.
            val lost = synchronized(lock) {
                opening = null
                if (released) {
                    opened
                } else {
                    codec = opened
                    null
                }
            }
            if (lost != null) {
                quietRelease(lost)
                return
            }
            c = opened
        }
        synchronized(lock) {
            if (released || c !== codec) return
            // A keyframe needs nothing before it: frames still waiting for a buffer are dropped.
            if (keyframe) waiting.clear()
            var pts = System.nanoTime() / 1_000
            if (pts <= lastPts) pts = lastPts + 1
            lastPts = pts
            waiting.addLast(Input(annexB, keyframe, pts))
            drain(c)
        }
    }

    override fun release() {
        val c = synchronized(lock) {
            if (released) return
            released = true
            takeCodec()
        }
        c?.let(::quietRelease)
        thread.quitSafely()
    }

    /** Puts waiting frames into free input buffers (under [lock]). */
    private fun drain(c: MediaCodec) {
        while (waiting.isNotEmpty() && free.isNotEmpty()) {
            val index = free.removeFirst()
            val input = waiting.removeFirst()
            try {
                val buffer = c.getInputBuffer(index)
                if (buffer == null) {
                    // No buffer behind the index: hand it back empty and keep the frame for the next.
                    c.queueInputBuffer(index, 0, 0, 0, 0)
                    waiting.addFirst(input)
                    continue
                }
                if (input.data.size > buffer.capacity()) {
                    // Can't take it: give the buffer back empty, and start again at a keyframe.
                    c.queueInputBuffer(index, 0, 0, input.ptsUs, 0)
                    broken = true
                    return
                }
                buffer.clear()
                buffer.put(input.data)
                c.queueInputBuffer(index, 0, input.data.size, input.ptsUs, if (input.key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                lag.input(input.ptsUs, input.key)
            } catch (e: IllegalStateException) { // (CodecException too)
                broken = true
                return
            }
        }
    }

    /** Forgets the current decoder (under [lock]); the caller releases it. */
    private fun takeCodec(): MediaCodec? {
        val c = codec
        codec = null
        free.clear()
        waiting.clear()
        lag.reset()
        shown = false
        return c
    }

    /** A started decoder for the stream [keyframe] begins, or null (tried again at the next one). Not under [lock]. */
    private fun open(keyframe: ByteArray): MediaCodec? {
        val sets = AnnexB.parameterSets(keyframe) ?: AnnexB.SWITCH_SETS // (a keyframe without them: the recorder's own)
        val c = (newDecoder?.invoke() ?: createDecoder()) ?: return null
        // From here its callbacks count (input buffers it offers while it starts are kept).
        synchronized(lock) { opening = c }
        return try {
            try {
                c.setCallback(callback, handler)
                c.configure(format(c, sets, tuned = true), surface, null, 0)
            } catch (e: Exception) {
                // Some decoders refuse a hint: the plain format then.
                c.reset()
                c.setCallback(callback, handler)
                c.configure(format(c, sets, tuned = false), surface, null, 0)
            }
            c.start()
            c
        } catch (e: Exception) {
            synchronized(lock) { if (opening === c) opening = null }
            quietRelease(c)
            null
        }
    }

    /**
     * A hardware decoder that does low latency if there is one (API 30+), else the first decoder
     * for the stream (the list puts hardware ones first). Never a software one picked only for its
     * low latency over a hardware one.
     */
    private fun createDecoder(): MediaCodec? {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        val base = MediaFormat.createVideoFormat(MIME, VIDEO_WIDTH, VIDEO_HEIGHT)
        var name: String? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            name = list.codecInfos.firstOrNull { info ->
                !info.isEncoder && info.isHardwareAccelerated && info.supportedTypes.any { it.equals(MIME, ignoreCase = true) } &&
                    try {
                        val caps = info.getCapabilitiesForType(MIME)
                        caps.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency) && caps.isFormatSupported(base)
                    } catch (e: Exception) {
                        false
                    }
            }?.name
        }
        if (name == null) name = list.findDecoderForFormat(base)
        return try {
            if (name != null) MediaCodec.createByCodecName(name) else MediaCodec.createDecoderByType(MIME)
        } catch (e: Exception) {
            null
        }
    }

    private fun format(c: MediaCodec, sets: Pair<ByteArray, ByteArray>?, tuned: Boolean): MediaFormat =
        MediaFormat.createVideoFormat(MIME, VIDEO_WIDTH, VIDEO_HEIGHT).apply {
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_INPUT)
            if (sets != null) {
                setByteBuffer("csd-0", ByteBuffer.wrap(sets.first))
                setByteBuffer("csd-1", ByteBuffer.wrap(sets.second))
            }
            if (!tuned) return@apply
            setInteger(MediaFormat.KEY_PRIORITY, 0) // (real time)
            setInteger(MediaFormat.KEY_OPERATING_RATE, VIDEO_FPS * 2) // (room to catch up)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && lowLatency(c)) {
                setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
            // Before Android 11, the vendors' own switches for the same thing (others ignore them).
            val name = c.name.lowercase()
            if (name.contains("qcom") || name.contains("qti")) {
                setInteger("vendor.qti-ext-dec-low-latency.enable", 1)
                setInteger("vendor.qti-ext-dec-picture-order.enable", 1)
            } else if (name.contains("exynos")) {
                setInteger("vendor.rtc-ext-dec-low-latency.enable", 1)
            }
        }

    private fun lowLatency(c: MediaCodec): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && try {
            c.codecInfo.getCapabilitiesForType(MIME).isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)
        } catch (e: Exception) {
            false
        }

    private fun quietRelease(c: MediaCodec) {
        try {
            c.stop()
        } catch (e: Exception) {
            // Already stopped or failed: release below either way.
        }
        try {
            c.release()
        } catch (e: Exception) {
            // Nothing more to let go of.
        }
    }
}
