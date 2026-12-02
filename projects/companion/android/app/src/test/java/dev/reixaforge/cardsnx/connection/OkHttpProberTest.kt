package dev.reixaforge.cardsnx.connection

import dev.reixaforge.cardsnx.pairing.ProbeResult
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real sockets and real time: each probe ends within its 1500 ms limit. */
class OkHttpProberTest {
    private val key = "0123456789abcdef0123456789abcdef"
    private val switches = mutableListOf<FakeSwitch>()

    @After
    fun tearDown() = switches.forEach { it.close() }

    private fun fakeSwitch(code: Int = 101, hello: Boolean = true) =
        FakeSwitch().also {
            it.code = code
            it.sendHello = hello
            switches += it
        }

    @Test
    fun prober_results() = runBlocking {
        val attempts = CopyOnWriteArrayList<ConnectAttempt>()
        val found = fakeSwitch()
        val wrong = fakeSwitch(403)
        val busy = fakeSwitch(503)
        val other = fakeSwitch(404)
        val routes = mapOf("10.0.0.1" to found, "10.0.0.2" to wrong, "10.0.0.3" to busy, "10.0.0.4" to other)
        val prober = OkHttpProber(routedClient(attempts) { routes[it]?.port })

        assertEquals(ProbeResult.Found, prober.probe("10.0.0.1", key))
        assertEquals(1000, found.closeCodes.poll(2, TimeUnit.SECONDS))
        assertEquals(ProbeResult.WrongKey, prober.probe("10.0.0.2", key))
        assertEquals(ProbeResult.Busy, prober.probe("10.0.0.3", key))
        assertEquals(ProbeResult.Nothing, prober.probe("10.0.0.4", key))
        assertEquals(ProbeResult.Nothing, prober.probe("10.0.0.5", key)) // refused
        assertEquals(ProbeResult.Nothing, prober.probe("not an ip", key))
        assertEquals("http://10.0.0.1:8765/ws?key=$key", attempts.first().url)
    }

    @Test
    fun silent_switch_times_out_as_nothing() = runBlocking {
        val silent = fakeSwitch(hello = false)
        val prober = OkHttpProber(routedClient { silent.port })
        val t0 = System.nanoTime()
        assertEquals(ProbeResult.Nothing, prober.probe("10.0.0.1", key))
        val ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)
        assertTrue("took $ms ms", ms in 1_400..3_000)
        // The socket was released, not left open.
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (silent.open.isNotEmpty() && System.nanoTime() < end) Thread.sleep(10)
        assertTrue(silent.open.isEmpty())
    }

    @Test
    fun cancelled_probe_releases_its_socket() = runBlocking {
        val silent = fakeSwitch(hello = false)
        val prober = OkHttpProber(routedClient { silent.port })
        val probe = async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { prober.probe("10.0.0.1", key) }
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (silent.open.isEmpty() && System.nanoTime() < end) Thread.sleep(5)
        assertEquals(1, silent.opens.get())
        probe.cancel()
        probe.join()
        assertTrue(probe.isCancelled)
        while (silent.open.isNotEmpty() && System.nanoTime() < end + TimeUnit.SECONDS.toNanos(2)) Thread.sleep(10)
        assertTrue(silent.open.isEmpty())
    }
}
