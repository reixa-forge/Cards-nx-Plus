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
}
