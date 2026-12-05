package dev.reixaforge.cardsnx.connection.usb

import java.io.ByteArrayOutputStream

/**
 * The USB cable link's framing, the daemon's `usb_mux.hpp` (read its header first): an 8-byte
 * header (kind, 0, channel u16 LE, length u32 LE) and the payload. No write is a whole number of
 * 512-byte packets ([finishWrite] adds a 9-byte Pad), and none exceeds [MAX_WRITE].
 */
object UsbMux {
    const val HELLO = 1
    const val OPEN = 2
    const val DATA = 3
    const val CLOSE = 4
    const val PAD = 5

    const val VERSION = 1
    const val HEADER = 8
    const val MAX_WRITE = 16384
    const val PACKET = 512
    const val MAX_PAYLOAD = MAX_WRITE - HEADER - (HEADER + 1)
    const val MAX_ACCEPTED = 1 shl 20

    fun put(out: ByteArrayOutputStream, kind: Int, channel: Int, data: ByteArray = EMPTY, offset: Int = 0, length: Int = 0) {
        out.write(kind)
        out.write(0)
        out.write(channel and 0xFF)
        out.write((channel ushr 8) and 0xFF)
        out.write(length and 0xFF)
        out.write((length ushr 8) and 0xFF)
        out.write((length ushr 16) and 0xFF)
        out.write((length ushr 24) and 0xFF)
        if (length > 0) out.write(data, offset, length)
    }

    fun finishWrite(out: ByteArrayOutputStream) {
        if (out.size() > 0 && out.size() % PACKET == 0) put(out, PAD, 0, byteArrayOf(0), 0, 1)
    }

    private val EMPTY = ByteArray(0)
}

/** Turns what is read from the cable back into frames, across reads. */
class UsbMuxDecoder {
    private var buf = ByteArray(2 * UsbMux.MAX_WRITE)
    private var size = 0

    /**
     * Adds [n] bytes of [data]; each complete frame goes to [onFrame] (kind, channel, bytes, offset,
     * length; the bytes valid only during the call). False: the stream is broken (an unknown kind
     * or an impossible length).
     */
    fun feed(data: ByteArray, n: Int, onFrame: (Int, Int, ByteArray, Int, Int) -> Unit): Boolean {
        if (size + n > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, size + n))
        System.arraycopy(data, 0, buf, size, n)
        size += n
        var at = 0
        while (size - at >= UsbMux.HEADER) {
            val kind = buf[at].toInt() and 0xFF
            val channel = (buf[at + 2].toInt() and 0xFF) or ((buf[at + 3].toInt() and 0xFF) shl 8)
            val len = (buf[at + 4].toLong() and 0xFF) or ((buf[at + 5].toLong() and 0xFF) shl 8) or
                ((buf[at + 6].toLong() and 0xFF) shl 16) or ((buf[at + 7].toLong() and 0xFF) shl 24)
            if (kind !in UsbMux.HELLO..UsbMux.PAD || len > UsbMux.MAX_ACCEPTED) {
                size = 0
                return false
            }
            if (size - at - UsbMux.HEADER < len) break
            if (kind != UsbMux.PAD) onFrame(kind, channel, buf, at + UsbMux.HEADER, len.toInt())
            at += UsbMux.HEADER + len.toInt()
        }
        if (at > 0) {
            System.arraycopy(buf, at, buf, 0, size - at)
            size -= at
        }
        return true
    }
}
