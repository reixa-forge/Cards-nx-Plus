package dev.reixaforge.cardsnx.connection

import dev.reixaforge.cardsnx.pairing.Discovery
import dev.reixaforge.cardsnx.pairing.PairedSwitch
import dev.reixaforge.cardsnx.pairing.ProbeResult
import dev.reixaforge.cardsnx.pairing.Prober
import dev.reixaforge.cardsnx.protocol.GamesCmd
import dev.reixaforge.cardsnx.protocol.Hello
import dev.reixaforge.cardsnx.protocol.Launch
import dev.reixaforge.cardsnx.protocol.SwitchMessage
import dev.reixaforge.cardsnx.protocol.SwitchState
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okio.ByteString.Companion.toByteString
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The coroutines run on a test dispatcher with virtual time; the sockets are real (OkHttp threads
 * against a [FakeSwitch]). [pumpUntil] runs what is due now, without moving virtual time, until a
 * real event has arrived.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SwitchConnectionTest {
    private val key = "0123456789abcdef0123456789abcdef"
    private val scheduler = TestCoroutineScheduler()
    private val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(scheduler))
    private val clock = Clock { scheduler.currentTime }
    private val attempts = CopyOnWriteArrayList<ConnectAttempt>()
    private val switches = mutableListOf<FakeSwitch>()
    private val ipChanges = CopyOnWriteArrayList<String>()

    private val noNetwork = object : NetworkInfo {
        override fun phoneIpv4(): Pair<String, Int>? = null
    }
    private val nothingProber = Prober { _, _ -> ProbeResult.Nothing }

    @After
    fun tearDown() {
        scope.cancel()
        scheduler.runCurrent()
        switches.forEach { it.close() }
    }

    private fun fakeSwitch() = FakeSwitch().also { switches += it }

    private fun connection(
        client: OkHttpClient,
        network: NetworkInfo = noNetwork,
        prober: Prober = nothingProber,
        direct: () -> String? = { null },
    ) = SwitchConnection(client, scope, Discovery(prober), network, { ipChanges += it }, clock, direct)

    private fun clientTo(vararg routes: Pair<String, FakeSwitch>): OkHttpClient {
        val map = routes.toMap()
        return routedClient(attempts, { scheduler.currentTime }) { host -> map[host]?.port }
    }

    private fun pumpUntil(what: String, timeoutMs: Long = 5000, cond: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (true) {
            scheduler.runCurrent()
            if (cond()) return
            if (System.nanoTime() > end) fail("timed out waiting for: $what")
            Thread.sleep(5)
        }
    }

    /** Lets real I/O settle for [ms] while running what is due, then runs it once more. */
    private fun settle(ms: Long = 300) {
        val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms)
        while (System.nanoTime() < end) {
            scheduler.runCurrent()
            Thread.sleep(5)
        }
        scheduler.runCurrent()
    }

    private fun advance(ms: Long) {
        scheduler.advanceTimeBy(ms)
        scheduler.runCurrent()
    }

    private fun collect(c: SwitchConnection): Pair<MutableList<SwitchMessage>, MutableList<ByteArray>> {
        val msgs = CopyOnWriteArrayList<SwitchMessage>()
        val frames = CopyOnWriteArrayList<ByteArray>()
        scope.launch { c.messages.collect { msgs += it } }
        scope.launch { c.frames.collect { frames += it } }
        scheduler.runCurrent()
        return msgs to frames
    }

    @Test
    fun connects_and_goes_online_on_hello() {
        val sw = fakeSwitch()
        val c = connection(clientTo("10.0.0.7" to sw))
        val (msgs, _) = collect(c)
        assertEquals(LinkState.NotPaired, c.state.value)
        c.start(PairedSwitch(key, "10.0.0.7"))
        assertEquals(LinkState.Connecting, c.state.value)
        pumpUntil("online") { c.state.value == LinkState.Online("10.0.0.7") }
        pumpUntil("hello delivered") { msgs.isNotEmpty() }
        assertEquals(Hello(true, null), msgs.first())
        // OkHttp reports ws:// as http:// once the request is built.
        assertEquals(listOf("http://10.0.0.7:8765/ws?key=$key"), attempts.map { it.url })
        assertEquals("/ws?key=$key", sw.server.takeRequest(1, TimeUnit.SECONDS)!!.path)
        assertEquals(1, sw.opens.get())
        assertTrue(ipChanges.isEmpty())
    }

    @Test
    fun decodes_text_and_forwards_binary() {
        val sw = fakeSwitch()
        val frame = byteArrayOf(1, 0, 0, 0, 1, 0x67)
        sw.onOpen = { ws ->
            ws.send("""{"type":"state","playing":null,"battery":80,"charging":true,"todayMinutes":12}""")
            ws.send("""{"type":"zzz"}""")
            ws.send(frame.toByteString())
        }
        val c = connection(clientTo("10.0.0.7" to sw))
        val (msgs, frames) = collect(c)
        c.start(PairedSwitch(key, "10.0.0.7"))
        pumpUntil("state and frame") { msgs.size >= 2 && frames.isNotEmpty() }
        settle(100)
        assertEquals(listOf(Hello(true, null), SwitchState(null, 80, true, 12)), msgs.toList())
        assertEquals(1, frames.size)
        assertArrayEquals(frame, frames.first())
    }

    @Test
    fun send_encodes_commands() {
        val sw = fakeSwitch()
        val c = connection(clientTo("10.0.0.7" to sw))
        assertFalse(c.send(GamesCmd))
        c.start(PairedSwitch(key, "10.0.0.7"))
        assertFalse(c.send(GamesCmd))
        pumpUntil("online") { c.state.value is LinkState.Online }
        assertTrue(c.send(GamesCmd))
        assertTrue(c.send(Launch("0100000000010000")))
        assertEquals("""{"cmd":"games"}""", sw.received.poll(2, TimeUnit.SECONDS))
        val launch = Json.parseToJsonElement(sw.received.poll(2, TimeUnit.SECONDS)!!).jsonObject
        assertEquals("launch", launch["cmd"]!!.jsonPrimitive.content)
        assertEquals("0100000000010000", launch["tid"]!!.jsonPrimitive.content)
        c.stop()
        assertEquals(LinkState.NotPaired, c.state.value)
        assertFalse(c.send(GamesCmd))
    }

    @Test
    fun watchdog_reconnects_after_60s_silence() {
        val sw = fakeSwitch()
        val c = connection(clientTo("10.0.0.7" to sw))
        c.start(PairedSwitch(key, "10.0.0.7"))
        pumpUntil("online") { c.state.value is LinkState.Online }
        advance(59_999)
        settle(100)
        assertTrue(c.state.value is LinkState.Online)
        assertEquals(1, sw.opens.get())
        assertEquals(1, attempts.size)

        advance(2) // 60 001 ms of silence: the link is dropped
        assertEquals(LinkState.Connecting, c.state.value)
        pumpUntil("old socket gone") { sw.open.isEmpty() }
        assertEquals(1, attempts.size)

        advance(1_000) // first reconnect after 1000 ms, to the same IP
        pumpUntil("online again") { c.state.value is LinkState.Online && sw.opens.get() == 2 }
        assertEquals(listOf("10.0.0.7", "10.0.0.7"), attempts.map { it.host })
        assertEquals(1, sw.open.size)
    }

    @Test
    fun messages_keep_the_watchdog_quiet() {
        val sw = fakeSwitch()
        val server = CopyOnWriteArrayList<okhttp3.WebSocket>()
        sw.onOpen = { server += it }
        val c = connection(clientTo("10.0.0.7" to sw))
        val (msgs, _) = collect(c)
        c.start(PairedSwitch(key, "10.0.0.7"))
        pumpUntil("online") { c.state.value is LinkState.Online && server.isNotEmpty() && msgs.size == 1 }
        advance(50_000)
        server.first().send("""{"type":"sys","brightness":40}""")
        pumpUntil("sys delivered") { msgs.size == 2 }
        advance(50_000) // 100 s since open, 50 s since the last message
        settle(100)
        assertTrue(c.state.value is LinkState.Online)
        assertEquals(1, attempts.size)
        advance(10_001)
        assertEquals(LinkState.Connecting, c.state.value)
    }

    @Test
    fun backoff_doubles_to_15s() {
        val c = connection(routedClient(attempts, { scheduler.currentTime }) { null })
        c.start(PairedSwitch(key, "10.0.0.9"))
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (attempts.size < 7) {
            scheduler.advanceUntilIdle()
            if (System.nanoTime() > end) fail("only ${attempts.size} attempts: $attempts")
            Thread.sleep(2)
        }
        assertEquals(LinkState.Offline, c.state.value)
        val times = attempts.take(7).map { it.at }
        assertEquals(listOf(0L, 1_000L, 3_000L, 7_000L, 15_000L, 30_000L, 45_000L), times)
        assertTrue(attempts.all { it.host == "10.0.0.9" })
    }

    @Test
    fun pause_resume_keeps_one_socket() {
        val sw = fakeSwitch()
        val c = connection(clientTo("10.0.0.7" to sw))
        c.start(PairedSwitch(key, "10.0.0.7"))
        pumpUntil("online") { c.state.value is LinkState.Online && sw.open.size == 1 }

        repeat(3) { i ->
            c.pause()
            assertFalse(c.send(GamesCmd))
            pumpUntil("closed on pause #$i") { sw.open.isEmpty() }
            // Paused: no retries, however long.
            advance(120_000)
            settle(100)
            assertEquals(i + 1, sw.opens.get())
            assertTrue(sw.open.isEmpty())

            c.resume()
            c.resume() // a second resume while connecting adds nothing
            pumpUntil("online after resume #$i") { c.state.value is LinkState.Online && sw.open.size == 1 }
        }
        // A burst without waiting in between still ends with one socket.
        c.pause()
        c.resume()
        c.pause()
        c.resume()
        c.resume()
        pumpUntil("online after burst") { c.state.value is LinkState.Online }
        settle(300)
        assertEquals(1, sw.open.size)
        // 1 + 3 resumes = 4 sockets before the burst. The burst's first pause closes the 4th; its first
        // resume is cancelled by the next pause before it runs, so only the last resume opens one: 5.
        assertEquals(5, sw.opens.get())
    }

    @Test
    fun busy_and_wrong_key_stop_retrying_fast() {
        for (code in listOf(503, 403)) {
            val sw = fakeSwitch().apply { this.code = code }
            attempts.clear()
            val start = scheduler.currentTime
            val c = connection(clientTo("10.0.0.7" to sw))
            c.start(PairedSwitch(key, "10.0.0.7"))
            val expected = if (code == 503) LinkState.Busy else LinkState.WrongKey
            pumpUntil("$code refused") { c.state.value == expected && sw.server.requestCount == 1 }
            advance(14_000)
            settle(200)
            assertEquals(1, sw.server.requestCount)
            advance(1_000)
            pumpUntil("$code retried") { sw.server.requestCount == 2 }
            pumpUntil("$code refused again") { c.state.value == expected }
            advance(20_000 - (scheduler.currentTime - start))
            settle(200)
            assertTrue("$code: ${sw.server.requestCount} attempts", sw.server.requestCount <= 2)
            assertEquals(expected, c.state.value)
            c.stop()
        }
    }

    @Test
    fun the_usb_cable_is_used_first_and_its_address_is_never_saved_or_scanned() {
        val cable = fakeSwitch()
        val wifi = fakeSwitch()
        val probed = CopyOnWriteArrayList<String>()
        val prober = Prober { ip, _ ->
            probed += ip
            ProbeResult.Nothing
        }
        val network = object : NetworkInfo {
            override fun phoneIpv4() = "192.168.1.5" to 24
        }
        val plugged = java.util.concurrent.atomic.AtomicBoolean(true)
        val c = connection(
            clientTo("127.0.0.1" to cable, "192.168.1.20" to wifi), network, prober,
            direct = { if (plugged.get()) "127.0.0.1" else null },
        )
        c.start(PairedSwitch(key, "192.168.1.20"))
        pumpUntil("online by cable") { c.state.value == LinkState.Online("127.0.0.1") }
        assertEquals(listOf("127.0.0.1"), attempts.map { it.host })

        // The cable refuses: the saved Wi-Fi address instead, never scanned around, never saved
        // as the Switch's IP.
        cable.open.forEach { it.close(1000, null) }
        cable.close()
        pumpUntil("dropped") { c.state.value !is LinkState.Online }
        advance(1_000) // (the reconnect's backoff)
        pumpUntil("online on Wi-Fi") { c.state.value == LinkState.Online("192.168.1.20") }
        assertTrue(probed.isEmpty())
        assertTrue(ipChanges.isEmpty())

        // Unplugged: stays on the Wi-Fi address.
        plugged.set(false)
        c.reroute()
        pumpUntil("online on Wi-Fi again") { c.state.value == LinkState.Online("192.168.1.20") }
        assertTrue(ipChanges.isEmpty())
        c.stop()
    }

    @Test
    fun moved_switch_uses_discovery_and_reports_new_ip() {
        val sw = fakeSwitch()
        val probed = CopyOnWriteArrayList<String>()
        val prober = Prober { ip, k ->
            probed += "$ip/$k"
            if (ip == "192.168.1.37") ProbeResult.Found else ProbeResult.Nothing
        }
        val network = object : NetworkInfo {
            override fun phoneIpv4() = "192.168.1.5" to 24
        }
        // The old IP refuses; the Switch now answers at .37.
        val c = connection(clientTo("192.168.1.37" to sw), network, prober)
        c.start(PairedSwitch(key, "192.168.1.20"))
        pumpUntil("online at the new IP") { c.state.value == LinkState.Online("192.168.1.37") }
        assertEquals(listOf("192.168.1.37"), ipChanges.toList())
        // The IP that just refused is not probed again (the Switch would drop it in its cooldown).
        assertFalse(probed.any { it.startsWith("192.168.1.20/") })
        assertTrue(probed.all { it.endsWith("/$key") })
        assertEquals(listOf("192.168.1.20", "192.168.1.37"), attempts.map { it.host })

        // After a drop it goes back to the new IP, not the old one.
        sw.open.forEach { it.close(1000, null) }
        pumpUntil("dropped") { c.state.value == LinkState.Connecting }
        advance(1_000)
        pumpUntil("online again") { c.state.value == LinkState.Online("192.168.1.37") && sw.opens.get() == 2 }
        assertEquals("192.168.1.37", attempts.last().host)
        assertEquals(1, ipChanges.size)
    }

    @Test
    fun no_ip_goes_straight_to_discovery() {
        val sw = fakeSwitch()
        val prober = Prober { ip, _ -> if (ip == "192.168.1.37") ProbeResult.Found else ProbeResult.Nothing }
        val network = object : NetworkInfo {
            override fun phoneIpv4() = "192.168.1.5" to 24
        }
        val c = connection(clientTo("192.168.1.37" to sw), network, prober)
        c.start(PairedSwitch(key, null))
        pumpUntil("online") { c.state.value == LinkState.Online("192.168.1.37") }
        assertEquals(listOf("192.168.1.37"), attempts.map { it.host })
        assertEquals(listOf("192.168.1.37"), ipChanges.toList())
    }

    @Test
    fun wrong_key_with_network_probes_the_known_ip_once_per_cycle() {
        // The known IP answers 403; the subnet has nothing else. Discovery must not probe it again.
        val sw = fakeSwitch().apply { code = 403 }
        val route = { host: String -> if (host == "10.0.0.7") sw.port else null }
        val prober = OkHttpProber(routedClient { route(it) })
        val network = object : NetworkInfo {
            override fun phoneIpv4() = "10.0.0.5" to 28
        }
        val c = connection(routedClient(attempts, { scheduler.currentTime }) { route(it) }, network, prober)
        c.start(PairedSwitch(key, "10.0.0.7"))
        pumpUntil("refused") { c.state.value == LinkState.WrongKey }
        settle(200)
        assertEquals(1, sw.server.requestCount)
        advance(14_000)
        settle(200)
        assertEquals(1, sw.server.requestCount)
        advance(1_000)
        pumpUntil("retried") { sw.server.requestCount == 2 }
        settle(300)
        advance(5_000) // 20 s in all
        settle(200)
        assertEquals(2, sw.server.requestCount)
        assertEquals(LinkState.WrongKey, c.state.value)
    }

    @Test
    fun network_error_is_a_failed_attempt_not_a_dead_link() {
        val sw = fakeSwitch()
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val network = object : NetworkInfo {
            override fun phoneIpv4(): Pair<String, Int> {
                if (calls.getAndIncrement() == 0) throw IllegalStateException("no link properties")
                return "192.168.1.5" to 24
            }
        }
        val prober = Prober { ip, _ -> if (ip == "192.168.1.37") ProbeResult.Found else ProbeResult.Nothing }
        val c = connection(clientTo("192.168.1.37" to sw), network, prober)
        c.start(PairedSwitch(key, "192.168.1.20"))
        pumpUntil("offline after the error") { c.state.value == LinkState.Offline && calls.get() == 1 }
        advance(999)
        settle(100)
        assertEquals(1, calls.get())
        advance(1)
        pumpUntil("online after backoff") { c.state.value == LinkState.Online("192.168.1.37") }
        assertEquals(2, calls.get())
        assertEquals(listOf("192.168.1.37"), ipChanges.toList())
    }

    @Test
    fun nudge_ends_the_backoff_and_reconnects_now() {
        val c = connection(routedClient(attempts, { scheduler.currentTime }) { null })
        c.start(PairedSwitch(key, "10.0.0.9"))
        // Refused attempts at 0, 1, 3, 7 and 15 s; after the fifth the run waits the full 15 s.
        for ((i, t) in listOf(0L, 1_000L, 3_000L, 7_000L, 15_000L).withIndex()) {
            if (t > scheduler.currentTime) advance(t - scheduler.currentTime)
            pumpUntil("attempt ${i + 1}") { attempts.size == i + 1 }
            settle(150) // the refusal arrives; the run is in its next wait
        }
        assertEquals(LinkState.Offline, c.state.value)
        advance(5_000) // 20 s: 10 s of the 15 s backoff left
        settle(100)
        assertEquals(5, attempts.size)

        c.nudge()
        pumpUntil("attempt right after the nudge") { attempts.size == 6 }
        assertEquals(20_000L, attempts[5].at)
        settle(150)
        // The backoff starts again from 1 s.
        advance(999)
        settle(100)
        assertEquals(6, attempts.size)
        advance(1)
        pumpUntil("attempt 1 s later") { attempts.size == 7 }
        assertEquals(21_000L, attempts[6].at)

        // Paused: a nudge starts nothing.
        settle(150)
        c.pause()
        c.nudge()
        advance(60_000)
        settle(200)
        assertEquals(7, attempts.size)
    }

    @Test
    fun nudge_while_online_does_nothing() {
        val sw = fakeSwitch()
        val c = connection(clientTo("10.0.0.7" to sw))
        c.start(PairedSwitch(key, "10.0.0.7"))
        pumpUntil("online") { c.state.value is LinkState.Online && sw.open.size == 1 }
        c.nudge()
        settle(200)
        assertTrue(c.state.value is LinkState.Online)
        assertEquals(1, attempts.size)
        // A dropped link still waits its 1 s (no nudge was kept for later).
        sw.open.forEach { it.close(1000, null) }
        pumpUntil("dropped") { c.state.value == LinkState.Connecting }
        advance(999)
        settle(100)
        assertEquals(1, attempts.size)
        advance(1)
        pumpUntil("reconnected") { attempts.size == 2 }
    }

    @Test
    fun pause_never_shows_offline_and_resume_shows_connecting() {
        // Online, then paused: not Offline (the screen would say the Switch can't be found on return).
        val sw = fakeSwitch()
        val c = connection(clientTo("10.0.0.7" to sw))
        c.start(PairedSwitch(key, "10.0.0.7"))
        pumpUntil("online") { c.state.value is LinkState.Online }
        c.pause()
        assertEquals(LinkState.Connecting, c.state.value)
        assertFalse(c.send(GamesCmd))
        c.resume()
        assertEquals(LinkState.Connecting, c.state.value)
        pumpUntil("online again") { c.state.value is LinkState.Online }
        c.stop()

        // Offline, then paused: the last state stays; resume shows Connecting at once.
        val d = connection(routedClient(attempts, { scheduler.currentTime }) { null })
        d.start(PairedSwitch(key, "10.0.0.9"))
        pumpUntil("offline") { d.state.value == LinkState.Offline }
        d.pause()
        assertEquals(LinkState.Offline, d.state.value)
        d.resume()
        assertEquals(LinkState.Connecting, d.state.value)
    }

    @Test
    fun nudge_before_a_wrong_key_wait_does_not_cut_it() {
        val sw = fakeSwitch().apply { code = 403 }
        val c = connection(clientTo("10.0.0.7" to sw))
        c.start(PairedSwitch(key, "10.0.0.7"))
        c.nudge() // sent during the attempt (the nudge after a pairing, or Wi-Fi changing mid-attempt)
        pumpUntil("refused") { c.state.value == LinkState.WrongKey && sw.server.requestCount == 1 }
        settle(200)
        advance(14_999)
        settle(200)
        assertEquals(1, sw.server.requestCount)
        advance(1)
        pumpUntil("retried after 15 s") { sw.server.requestCount == 2 }
    }

    @Test
    fun nudge_during_a_wrong_key_wait_cuts_it() {
        // The deliberate exception: a real network change (or pairing again) during the wait.
        val sw = fakeSwitch().apply { code = 403 }
        val c = connection(clientTo("10.0.0.7" to sw))
        c.start(PairedSwitch(key, "10.0.0.7"))
        pumpUntil("refused") { c.state.value == LinkState.WrongKey && sw.server.requestCount == 1 }
        settle(200)
        advance(5_000)
        c.nudge()
        pumpUntil("retried at once") { sw.server.requestCount == 2 }
    }
}
