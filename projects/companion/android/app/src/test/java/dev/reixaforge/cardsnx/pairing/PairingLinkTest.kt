package dev.reixaforge.cardsnx.pairing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PairingLinkTest {
    private val key = "0123456789abcdef0123456789abcdef"

    @Test
    fun parses_qr_link() {
        assertEquals(PairedSwitch(key, "192.168.1.37"), PairingLink.parse("http://192.168.1.37:8765/#k=$key"))
        assertEquals(
            PairedSwitch(key, "10.0.0.5"),
            PairingLink.parse("  HTTP://10.0.0.5:8765/#k=${key.uppercase()}\n"),
        )
        assertEquals(PairedSwitch(key, "192.168.1.37"), PairingLink.parse("http://192.168.1.37:8765/?k=$key"))
        assertEquals(PairedSwitch(key, "192.168.1.37"), PairingLink.parse("http://192.168.1.37:8765?k=$key"))
    }

    @Test
    fun parses_bare_key() {
        assertEquals(PairedSwitch(key, null), PairingLink.parse(key))
        assertEquals(PairedSwitch(key, null), PairingLink.parse(" ${key.uppercase()} "))
    }

    @Test
    fun rejects_garbage() {
        assertNull(PairingLink.parse("http://1.2.3.4:8765/#k=xyz"))
        assertNull(PairingLink.parse(key.dropLast(1)))
        assertNull(PairingLink.parse(key + "0"))
        assertNull(PairingLink.parse(""))
        assertNull(PairingLink.parse("   "))
        assertNull(PairingLink.parse("http://example.com:8765/#k=$key"))
        assertNull(PairingLink.parse("http://999.1.1.1:8765/#k=$key"))
        assertNull(PairingLink.parse("http://1.2.3.4:80/#k=$key"))
        assertNull(PairingLink.parse("ftp://1.2.3.4:8765/#k=$key"))
        assertNull(PairingLink.parse("hello world"))
    }

    private fun link(ip: String) = "http://$ip:8765/#k=$key"

    @Test
    fun accepts_lan_addresses_only_at_the_range_edges() {
        for (ip in listOf(
            "10.0.0.0", "10.255.255.255", "172.16.0.0", "172.31.255.255", "192.168.0.0", "192.168.255.255",
            "100.64.0.0", "100.127.255.255", "169.254.0.0", "169.254.255.255",
        )) {
            assertEquals(ip, PairedSwitch(key, ip), PairingLink.parse(link(ip)))
        }
    }

    @Test
    fun rejects_public_and_other_addresses() {
        for (ip in listOf(
            "8.8.8.8", "172.32.0.1", "172.15.255.255", "192.167.255.255", "192.169.0.1", "100.63.255.255", "100.128.0.1",
            "169.253.255.255", "169.255.0.1", "11.0.0.1", "9.255.255.255", "127.0.0.1", "0.0.0.0", "255.255.255.255", "224.0.0.1",
        )) {
            assertNull(ip, PairingLink.parse(link(ip)))
        }
    }
}
