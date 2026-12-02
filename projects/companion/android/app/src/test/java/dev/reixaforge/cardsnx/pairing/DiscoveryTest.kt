package dev.reixaforge.cardsnx.pairing

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryTest {
    private val key = "0123456789abcdef0123456789abcdef"

    private class Fake(private val answers: Map<String, ProbeResult>) : Prober {
        val calls = mutableListOf<String>()
        override suspend fun probe(ip: String, key: String): ProbeResult {
            calls += ip
            delay(10)
            return answers[ip] ?: ProbeResult.Nothing
        }
    }

    @Test
    fun discovery_tries_last_ip_first() = runTest {
        val fake = Fake(emptyMap())
        val r = Discovery(fake).find(key, "192.168.1.20", "192.168.1.5", 24)
        assertEquals(DiscoveryResult.NotFound, r)
        assertEquals("192.168.1.20", fake.calls.first())
    }

    @Test
    fun discovery_finds_moved_switch() = runTest {
        val fake = Fake(mapOf("192.168.1.37" to ProbeResult.Found))
        val r = Discovery(fake).find(key, "192.168.1.20", "192.168.1.5", 24)
        assertEquals(DiscoveryResult.Found("192.168.1.37"), r)
        assertFalse("192.168.1.5" in fake.calls)
        assertFalse("192.168.1.0" in fake.calls)
        assertFalse("192.168.1.255" in fake.calls)
    }

    @Test
    fun discovery_busy_and_wrong_key() = runTest {
        val busy = Fake(mapOf("192.168.1.50" to ProbeResult.Busy))
        assertEquals(
            DiscoveryResult.Busy("192.168.1.50"),
            Discovery(busy).find(key, null, "192.168.1.5", 24),
        )
        val wrong = Fake(mapOf("192.168.1.60" to ProbeResult.WrongKey))
        assertEquals(
            DiscoveryResult.WrongKey("192.168.1.60"),
            Discovery(wrong).find(key, null, "192.168.1.5", 24),
        )
        val both = Fake(mapOf("192.168.1.60" to ProbeResult.WrongKey, "192.168.1.50" to ProbeResult.Busy))
        assertEquals(
            DiscoveryResult.Busy("192.168.1.50"),
            Discovery(both).find(key, "192.168.1.60", "192.168.1.5", 24),
        )
    }

    @Test
    fun discovery_probes_each_host_once() = runTest {
        val fake = Fake(emptyMap())
        Discovery(fake).find(key, "192.168.1.20", "192.168.1.5", 24)
        assertEquals(fake.calls.size, fake.calls.toSet().size)
        // 254 hosts in a /24 minus the phone itself.
        assertEquals(253, fake.calls.size)
    }

    @Test
    fun found_beats_busy_and_stops_early() = runTest {
        val fake = Fake(mapOf("192.168.1.2" to ProbeResult.Busy, "192.168.1.3" to ProbeResult.Found))
        val r = Discovery(fake, parallelism = 4).find(key, null, "192.168.1.5", 24)
        assertEquals(DiscoveryResult.Found("192.168.1.3"), r)
        assertTrue(fake.calls.size < 253)
    }

    @Test
    fun prefix_handling() = runTest {
        // Larger than /24: clamped to the phone's /24.
        val wide = Fake(emptyMap())
        Discovery(wide).find(key, null, "10.1.2.3", 16)
        assertEquals(253, wide.calls.size)
        assertTrue(wide.calls.all { it.startsWith("10.1.2.") })
        // /28: 14 hosts minus the phone.
        val small = Fake(emptyMap())
        Discovery(small).find(key, null, "192.168.1.5", 28)
        assertEquals(13, small.calls.size)
        assertTrue(small.calls.all { it.substringAfterLast('.').toInt() in 1..14 })
        // Above /30: only lastIp.
        val tiny = Fake(emptyMap())
        Discovery(tiny).find(key, "192.168.1.9", "192.168.1.5", 31)
        assertEquals(listOf("192.168.1.9"), tiny.calls)
        val none = Fake(emptyMap())
        assertEquals(DiscoveryResult.NotFound, Discovery(none).find(key, null, "192.168.1.5", 32))
        assertTrue(none.calls.isEmpty())
    }

    @Test
    fun found_cancels_probes_still_running() = runTest {
        val cancelled = mutableListOf<String>()
        val prober = Prober { ip, _ ->
            when (ip) {
                "192.168.1.2" -> {
                    delay(10)
                    ProbeResult.Found
                }
                "192.168.1.3" -> try {
                    awaitCancellation()
                } finally {
                    cancelled += ip
                }
                else -> {
                    delay(10)
                    ProbeResult.Nothing
                }
            }
        }
        val r = Discovery(prober, parallelism = 4).find(key, null, "192.168.1.5", 24)
        assertEquals(DiscoveryResult.Found("192.168.1.2"), r)
        assertEquals(listOf("192.168.1.3"), cancelled)
    }

    @Test
    fun excluded_ip_is_never_probed() = runTest {
        val fake = Fake(mapOf("192.168.1.20" to ProbeResult.WrongKey))
        val r = Discovery(fake).find(key, "192.168.1.20", "192.168.1.5", 24, exclude = "192.168.1.20")
        assertEquals(DiscoveryResult.NotFound, r)
        assertFalse("192.168.1.20" in fake.calls)
        assertEquals(252, fake.calls.size)
        // Excluded from the subnet too, without a lastIp.
        val other = Fake(emptyMap())
        Discovery(other).find(key, null, "192.168.1.5", 24, exclude = "192.168.1.9")
        assertFalse("192.168.1.9" in other.calls)
        assertEquals(252, other.calls.size)
    }
}
