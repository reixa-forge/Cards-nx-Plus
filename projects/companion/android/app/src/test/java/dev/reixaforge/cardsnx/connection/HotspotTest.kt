package dev.reixaforge.cardsnx.connection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HotspotTest {
    private fun a(name: String, ip: String, prefix: Int = 24, up: Boolean = true, loopback: Boolean = false) =
        InterfaceAddress4(name, ip, prefix, up, loopback)

    @Test fun picks_the_wifi_hotspot_interface() {
        val list = listOf(a("lo", "127.0.0.1", 8, loopback = true), a("rmnet_data0", "10.45.3.2", 30), a("ap0", "192.168.71.1"))
        assertEquals("192.168.71.1" to 24, Hotspot.pick(list))
    }

    @Test fun samsung_and_usb_tethering_count() {
        assertEquals("192.168.43.1" to 24, Hotspot.pick(listOf(a("swlan0", "192.168.43.1"))))
        assertEquals("192.168.42.129" to 24, Hotspot.pick(listOf(a("rndis0", "192.168.42.129"))))
    }

    @Test fun cellular_vpn_and_clat_are_never_scanned() {
        val list = listOf(
            a("rmnet_data1", "10.0.0.5"), a("ccmni0", "10.1.2.3"), a("tun0", "10.8.0.2"),
            a("v4-rmnet_data0", "192.0.0.4", 29), a("ipsec1", "172.16.0.2"),
        )
        assertNull(Hotspot.pick(list))
    }

    @Test fun down_public_excluded_and_oversized_subnets_are_skipped() {
        assertNull(Hotspot.pick(listOf(a("ap0", "192.168.1.1", up = false))))
        assertNull(Hotspot.pick(listOf(a("wlan1", "203.0.113.5"))))
        assertNull(Hotspot.pick(listOf(a("wlan0", "192.168.1.20")), exclude = "192.168.1.20"))
        assertNull(Hotspot.pick(listOf(a("ap0", "192.168.1.1", prefix = 32))))
    }
}
