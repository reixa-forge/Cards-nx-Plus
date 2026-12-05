package dev.reixaforge.cardsnx.connection.usb

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One direction of the cable: what is written comes out of [input], write by write. */
private class Pipe {
    private val queue = LinkedBlockingQueue<ByteArray>()
    val writes = CopyOnWriteArrayList<Int>()

    val output = object : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()))
        override fun write(b: ByteArray, off: Int, len: Int) {
            writes += len
            queue.put(b.copyOfRange(off, off + len))
        }
    }

    val input = object : InputStream() {
        private var cur = ByteArray(0)
        private var pos = 0
        override fun read(): Int = throw UnsupportedOperationException()
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (pos >= cur.size) {
                cur = queue.take()
                pos = 0
                if (cur.isEmpty()) return -1 // (the end)
            }
            val n = minOf(len, cur.size - pos)
            System.arraycopy(cur, pos, b, off, n)
            pos += n
            return n
        }
    }

    fun end() = queue.put(ByteArray(0))
}

/** The Switch's end: answers Hellos, echoes each channel's data upper-cased, records frames. */
private class FakeSwitch(private val fromApp: Pipe, private val toApp: Pipe) {
    val opened = CopyOnWriteArrayList<Int>()
    val closed = CopyOnWriteArrayList<Int>()
    @Volatile var answerHellos = true

    fun send(kind: Int, channel: Int, data: ByteArray = ByteArray(0)) {
        val out = ByteArrayOutputStream()
        UsbMux.put(out, kind, channel, data, 0, data.size)
        UsbMux.finishWrite(out)
        toApp.output.write(out.toByteArray())
    }

    fun run() = thread(isDaemon = true) {
        val d = UsbMuxDecoder()
        val buf = ByteArray(UsbMux.MAX_WRITE)
        while (true) {
            val n = fromApp.input.read(buf, 0, buf.size)
            if (n < 0) break
            d.feed(buf, n) { kind, ch, data, off, len ->
                val bytes = data.copyOfRange(off, off + len)
                when (kind) {
                    UsbMux.HELLO -> if (answerHellos) send(UsbMux.HELLO, 0, bytes)
                    UsbMux.OPEN -> opened += ch
                    UsbMux.DATA -> send(UsbMux.DATA, ch, String(bytes).uppercase().toByteArray())
                    UsbMux.CLOSE -> closed += ch
                }
            }
        }
    }
}

class UsbRelayTest {
    private val fromApp = Pipe()
    private val toApp = Pipe()
    private val sw = FakeSwitch(fromApp, toApp)
    private val port = ServerSocket(0).use { it.localPort }
    private var ended = 0
    private val relay = UsbRelay(toApp.input, fromApp.output, port, maxChannels = 2, onEnded = { ended++ })

    @After fun tearDown() = relay.stop()

    private fun waitFor(ms: Long = 3_000, check: () -> Boolean) {
        val until = System.currentTimeMillis() + ms
        while (!check()) {
            assertTrue("timed out", System.currentTimeMillis() < until)
            Thread.sleep(10)
        }
    }

    private fun Socket.readExactly(n: Int): ByteArray {
        val out = ByteArray(n)
        var at = 0
        while (at < n) {
            val k = getInputStream().read(out, at, n - at)
            if (k < 0) break
            at += k
        }
        return out.copyOf(at)
    }

    @Test fun a_local_connection_reaches_the_switch_and_back() {
        sw.run()
        assertTrue(relay.start())
        waitFor { relay.ready.value }
        Socket("127.0.0.1", port).use { s ->
            s.soTimeout = 3_000
            s.getOutputStream().write("hello switch".toByteArray())
            assertArrayEquals("HELLO SWITCH".toByteArray(), s.readExactly(12))
            waitFor { sw.opened.size == 1 }
        }
        waitFor { sw.closed == sw.opened }
    }

    @Test fun no_write_is_whole_packets() {
        sw.run()
        assertTrue(relay.start())
        waitFor { relay.ready.value }
        Socket("127.0.0.1", port).use { s ->
            s.soTimeout = 3_000
            s.getOutputStream().write(ByteArray(504) { 'a'.code.toByte() }) // 8 + 504 = 512 on the cable
            assertEquals(504, s.readExactly(504).size)
        }
        assertTrue(fromApp.writes.isNotEmpty())
        assertTrue(fromApp.writes.all { it % UsbMux.PACKET != 0 && it <= UsbMux.MAX_WRITE })
    }

    @Test fun connections_wait_for_the_switch_and_an_old_answer_does_not_count() {
        sw.answerHellos = false
        sw.run()
        assertTrue(relay.start())
        // An answer with another nonce: still not ready.
        sw.send(UsbMux.HELLO, 0, byteArrayOf(1, 9, 9, 9, 9))
        Thread.sleep(100)
        assertFalse(relay.ready.value)
        val s = Socket("127.0.0.1", port)
        s.soTimeout = 5_000
        s.getOutputStream().write("x".toByteArray())
        Thread.sleep(200)
        assertTrue(sw.opened.isEmpty()) // (waiting)
        sw.answerHellos = true // the retried Hello (every 2 s) is answered
        waitFor(5_000) { relay.ready.value }
        assertArrayEquals("X".toByteArray(), s.readExactly(1))
        s.close()
    }

    @Test fun the_switch_closing_a_channel_closes_the_local_connection() {
        sw.run()
        assertTrue(relay.start())
        waitFor { relay.ready.value }
        Socket("127.0.0.1", port).use { s ->
            s.soTimeout = 3_000
            s.getOutputStream().write("a".toByteArray())
            s.readExactly(1)
            sw.send(UsbMux.CLOSE, sw.opened.single())
            assertEquals(-1, s.getInputStream().read())
        }
    }

    @Test fun a_hello_the_cable_refuses_is_tried_again() {
        // Android opens the accessory before the Switch has set up its end: writes fail at first.
        var refuse = 1
        val flaky = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()))
            override fun write(b: ByteArray, off: Int, len: Int) {
                if (refuse-- > 0) throw java.io.IOException("ENODEV")
                fromApp.output.write(b, off, len)
            }
        }
        val r = UsbRelay(toApp.input, flaky, ServerSocket(0).use { it.localPort }, onEnded = { ended++ })
        sw.run()
        try {
            assertTrue(r.start())
            waitFor(5_000) { r.ready.value }
            assertEquals(0, ended)
        } finally {
            r.stop()
        }
    }

    @Test fun unplugging_ends_the_link_once() {
        sw.run()
        assertTrue(relay.start())
        waitFor { relay.ready.value }
        toApp.end()
        waitFor { ended == 1 }
        assertFalse(relay.ready.value)
        relay.stop()
        assertEquals(1, ended)
    }

    @Test fun channels_beyond_the_limit_wait_for_a_free_one() {
        sw.run()
        assertTrue(relay.start())
        waitFor { relay.ready.value }
        val a = Socket("127.0.0.1", port)
        val b = Socket("127.0.0.1", port)
        val c = Socket("127.0.0.1", port)
        waitFor { sw.opened.size == 2 }
        Thread.sleep(150)
        assertEquals(2, sw.opened.size)
        a.close()
        waitFor { sw.opened.size == 3 }
        b.close()
        c.close()
        TimeUnit.MILLISECONDS.sleep(50)
    }
}
