package dev.reixaforge.cardsnx.connection.usb

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The phone's end of the USB cable link: a local server on 127.0.0.1:[port] (the Switch's own
 * port, so every address the app builds works unchanged with 127.0.0.1) whose connections each
 * become one [UsbMux] channel over the accessory's [input] and [output], relayed on the Switch to
 * its LAN server.
 *
 * The app speaks first: Hello with a fresh nonce, again every [HELLO_RETRY_MS] until the Switch
 * answers with that same nonce (a Hello the cable refuses is only tried again: the Switch may not
 * have set up its end yet); then the link is [ready] and channels open (connections accepted
 * meanwhile wait). An answer to an older Hello is ignored. A link silent for [SILENT_MS] while
 * channels are open (the Switch dropped it: the WebSocket pings every 10 s) starts over. At most
 * [maxChannels] channels are open at once, as the Switch allows; more connections wait for one.
 * [onEnded] runs once when the cable link ends (unplugged, or [stop]).
 */
class UsbRelay(
    private val input: InputStream,
    private val output: OutputStream,
    private val port: Int = 8765,
    private val maxChannels: Int = 3,
    private val onEnded: () -> Unit = {},
) {
    private val _ready = MutableStateFlow(false)
    /** The Switch answered: connections to 127.0.0.1:[port] reach it. */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private val _status = MutableStateFlow("starting")
    /** The link's last step, in a few words (shown while the cable isn't working, to see why). */
    val status: StateFlow<String> = _status.asStateFlow()
    private fun note(s: String) {
        _status.value = s
    }

    private val lock = Any()
    private val writeLock = Any()
    private val channels = HashMap<Int, Socket>()
    private var nextId = 1
    private val slots = Semaphore(maxChannels)
    private val frame = ByteArrayOutputStream(UsbMux.MAX_WRITE)

    @Volatile private var running = false
    @Volatile private var nonce = 0
    @Volatile private var helloAt = 0L
    @Volatile private var heardAt = 0L
    private var server: ServerSocket? = null

    /** False if the local port can't be had (then the app stays on Wi-Fi). */
    fun start(): Boolean {
        val ss = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(LOOPBACK_V4, port), 8)
            }
        } catch (e: IOException) {
            return false
        }
        synchronized(lock) {
            server = ss
            running = true
        }
        heardAt = now()
        hello()
        thread(name = "usb-read", isDaemon = true) { readLoop() }
        thread(name = "usb-accept", isDaemon = true) { acceptLoop(ss) }
        thread(name = "usb-watch", isDaemon = true) { watchLoop() }
        return true
    }

    /** Ends the link: the local server, every channel, the accessory's streams. */
    fun stop() {
        val ss = synchronized(lock) {
            if (!running) return
            running = false
            _ready.value = false
            closeAllLocked()
            server.also { server = null }
        }
        try { ss?.close() } catch (e: IOException) {}
        try { output.close() } catch (e: IOException) {}
        try { input.close() } catch (e: IOException) {}
        onEnded()
    }

    private fun now() = System.nanoTime() / 1_000_000

    /** A new Hello: what was open is gone on both ends until the Switch answers it. */
    private fun hello() {
        val n = synchronized(lock) {
            _ready.value = false
            closeAllLocked()
            nonce = Random.nextInt()
            helloAt = now()
            nonce
        }
        // (a failed Hello isn't the end: Android opens the accessory before the Switch has set it
        // up, and until then writes fail; the next try is in HELLO_RETRY_MS)
        note("saying hello to the Switch")
        if (!send(UsbMux.HELLO, 0, helloPayload(n), fatal = false)) note("the cable refused hello (retrying)")
    }

    private fun helloPayload(n: Int) = byteArrayOf(
        UsbMux.VERSION.toByte(), (n and 0xFF).toByte(), ((n ushr 8) and 0xFF).toByte(),
        ((n ushr 16) and 0xFF).toByte(), ((n ushr 24) and 0xFF).toByte(),
    )

    private fun watchLoop() {
        while (running) {
            try {
                Thread.sleep(WATCH_MS)
            } catch (e: InterruptedException) {
                return
            }
            val t = now()
            val again = synchronized(lock) {
                when {
                    !running -> false
                    !_ready.value -> t - helloAt >= HELLO_RETRY_MS
                    else -> channels.isNotEmpty() && t - heardAt >= SILENT_MS
                }
            }
            if (again) hello()
        }
    }

    private fun readLoop() {
        val decoder = UsbMuxDecoder()
        // At least the accessory's own buffer: a shorter read can lose the rest of a transfer.
        val buf = ByteArray(UsbMux.MAX_WRITE)
        try {
            while (running) {
                val n = input.read(buf)
                if (n < 0) break
                if (n == 0) continue
                heardAt = now()
                if (!decoder.feed(buf, n, ::onFrame)) {
                    note("the Switch sent something broken")
                    break
                }
            }
        } catch (e: IOException) {
            note("cable read failed: ${e.message}")
        }
        stop()
    }

    private fun onFrame(kind: Int, channel: Int, data: ByteArray, offset: Int, length: Int) {
        when (kind) {
            UsbMux.HELLO -> {
                if (length < 5) return
                val n = (data[offset + 1].toInt() and 0xFF) or ((data[offset + 2].toInt() and 0xFF) shl 8) or
                    ((data[offset + 3].toInt() and 0xFF) shl 16) or ((data[offset + 4].toInt() and 0xFF) shl 24)
                synchronized(lock) {
                    if (running && n == nonce) {
                        _ready.value = true
                        note("the Switch answered")
                    }
                }
            }
            UsbMux.DATA -> {
                val s = synchronized(lock) { channels[channel] } ?: return
                try {
                    s.getOutputStream().write(data, offset, length)
                } catch (e: IOException) {
                    if (forget(channel, s)) send(UsbMux.CLOSE, channel)
                }
            }
            UsbMux.CLOSE -> synchronized(lock) { channels[channel] }?.let {
                note("the Switch closed connection $channel")
                forget(channel, it)
            }
            else -> Unit
        }
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (running) {
            val s = try {
                ss.accept()
            } catch (e: IOException) {
                break
            }
            thread(name = "usb-channel", isDaemon = true) { serve(s) }
        }
    }

    /** One local connection: waits for a free channel and the link, then relays what it sends. */
    private fun serve(s: Socket) {
        note("app connecting")
        if (!slots.tryAcquire(WAIT_MS, TimeUnit.MILLISECONDS)) {
            note("no free connection")
            closeQuietly(s)
            return
        }
        var id = 0
        try {
            val deadline = now() + WAIT_MS
            while (running && !_ready.value && now() < deadline) Thread.sleep(POLL_MS)
            id = synchronized(lock) {
                if (!running || !_ready.value) {
                    note("the Switch didn't answer hello")
                    return
                }
                var candidate = nextId
                while (channels.containsKey(candidate)) candidate = if (candidate >= 0xFFFF) 1 else candidate + 1
                nextId = if (candidate >= 0xFFFF) 1 else candidate + 1
                channels[candidate] = s
                candidate
            }
            s.tcpNoDelay = true
            send(UsbMux.OPEN, id)
            note("connection $id open")
            val input = s.getInputStream()
            val buf = ByteArray(UsbMux.MAX_PAYLOAD)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (n > 0 && !send(UsbMux.DATA, id, buf, 0, n)) break
                if (synchronized(lock) { channels[id] } !== s) return // (closed by the Switch or a new Hello)
            }
            if (forget(id, s)) send(UsbMux.CLOSE, id)
        } catch (e: IOException) {
            if (id != 0 && forget(id, s)) send(UsbMux.CLOSE, id)
        } catch (e: InterruptedException) {
            if (id != 0) forget(id, s)
        } finally {
            closeQuietly(s)
            slots.release()
        }
    }

    /** Removes [s] as [id] if it still is; true if it was (the caller then tells the Switch). */
    private fun forget(id: Int, s: Socket): Boolean {
        val was = synchronized(lock) {
            if (channels[id] === s) {
                channels.remove(id)
                true
            } else {
                false
            }
        }
        closeQuietly(s)
        return was
    }

    private fun closeAllLocked() {
        channels.values.forEach(::closeQuietly)
        channels.clear()
    }

    /** One frame as one USB write. False if the cable refused it (then the link ends, if [fatal]). */
    private fun send(
        kind: Int,
        channel: Int,
        data: ByteArray = ByteArray(0),
        offset: Int = 0,
        length: Int = data.size,
        fatal: Boolean = true,
    ): Boolean {
        if (!running) return false
        try {
            synchronized(writeLock) {
                frame.reset()
                UsbMux.put(frame, kind, channel, data, offset, length)
                UsbMux.finishWrite(frame)
                output.write(frame.toByteArray())
                output.flush()
            }
            return true
        } catch (e: IOException) {
            if (fatal) note("cable write failed: ${e.message}")
            if (fatal) thread(isDaemon = true) { stop() } // (not on a thread that may hold the write lock's peers)
            return false
        }
    }

    private fun closeQuietly(s: Socket) {
        try {
            s.close()
        } catch (e: IOException) {
        }
    }

    companion object {
        /**
         * 127.0.0.1, the address the app connects to. Not InetAddress.getLoopbackAddress(): on
         * Android that is ::1, so nothing on 127.0.0.1 would reach this server.
         */
        val LOOPBACK_V4: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        const val HELLO_RETRY_MS = 2_000L
        const val SILENT_MS = 15_000L
        const val WAIT_MS = 20_000L
        private const val WATCH_MS = 500L
        private const val POLL_MS = 20L
    }
}
