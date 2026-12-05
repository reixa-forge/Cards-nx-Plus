package dev.reixaforge.cardsnx.connection

/** One IPv4 address of a network interface, as `java.net.NetworkInterface` lists it. */
data class InterfaceAddress4(val name: String, val ip: String, val prefixLength: Int, val up: Boolean, val loopback: Boolean)

/**
 * The phone's own address on a network it shares out (Wi-Fi hotspot, USB or Bluetooth tethering,
 * Wi-Fi Direct): the Switch can join the phone's hotspot and talk to it with no router between them.
 *
 * Android gives such a network no `android.net.Network`, so it is found by interface. Only names
 * that tethering uses count: cellular (`rmnet*`, `ccmni*`), VPN (`tun*`, `ipsec*`) and 464xlat
 * (`v4-*`) interfaces also carry private addresses and must never be scanned. Sockets to it need no
 * binding: Android routes unbound sockets to tethered subnets through its local-network table.
 */
object Hotspot {
    private val TETHER = Regex("^(ap|swlan|softap|wlan|wigig|p2p|rndis|usb|ncm|bt-pan|eth)[\\w.-]*$")

    /** The first tethered address in [addresses] other than [exclude] (the phone's Wi-Fi address). */
    fun pick(addresses: List<InterfaceAddress4>, exclude: String? = null): Pair<String, Int>? =
        addresses.firstOrNull {
            it.up && !it.loopback && it.ip != exclude && TETHER.matches(it.name) && isPrivate(it.ip) &&
                it.prefixLength in 8..30
        }?.let { it.ip to it.prefixLength }

    /** 10/8, 172.16/12 or 192.168/16: where Android puts its hotspot subnets. */
    private fun isPrivate(ip: String): Boolean {
        val p = ip.split('.').mapNotNull { it.toIntOrNull() }
        if (p.size != 4) return false
        return p[0] == 10 || (p[0] == 172 && p[1] in 16..31) || (p[0] == 192 && p[1] == 168)
    }
}
