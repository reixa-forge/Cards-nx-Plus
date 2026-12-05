package dev.reixaforge.cardsnx

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import dev.reixaforge.cardsnx.connection.Hotspot
import dev.reixaforge.cardsnx.connection.InterfaceAddress4
import dev.reixaforge.cardsnx.connection.LanNetwork
import dev.reixaforge.cardsnx.connection.NetworkInfo
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.SocketException

/**
 * The phone's Wi-Fi (or Ethernet) network, not the default one: the default can be cellular right
 * after screen-on, a Wi-Fi without internet is never the default, and a VPN may be. It tracks
 * those networks with a [ConnectivityManager.NetworkCallback] and hands the newest one to [lan]
 * (whose client binds the Switch's sockets to it). [phoneIpv4] is the phone's address on it, or on
 * the phone's own hotspot when there is no Wi-Fi.
 */
class AndroidNetworkInfo(context: Context, private val lan: LanNetwork<Network>) : NetworkInfo {
    private val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)

    /** Wi-Fi and Ethernet networks that are up, oldest first. */
    private val available = LinkedHashSet<Network>()

    init {
        // What is up already (the callback reports it too, but later and on another thread).
        try {
            @Suppress("DEPRECATION")
            val now = connectivity?.allNetworks?.filter { isLan(it) }.orEmpty()
            update { available.addAll(now) }
        } catch (e: RuntimeException) {
            // No answer: the callback fills it in.
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            // A Wi-Fi with no internet (a travel router, a hotspot) is still the Switch's LAN.
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        try {
            connectivity?.registerNetworkCallback(
                request,
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) = update {
                        available.remove(network)
                        available.add(network) // the newest network is the one used
                    }

                    override fun onLost(network: Network) = update { available.remove(network) }
                },
            )
        } catch (e: RuntimeException) {
            // Without the callback the networks found above are all we know.
        }
    }

    private fun update(change: () -> Any) {
        synchronized(available) {
            change()
            lan.set(available.lastOrNull())
        }
    }

    private fun isLan(network: Network): Boolean {
        val caps = connectivity?.getNetworkCapabilities(network) ?: return false
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    /**
     * The phone's address on its Wi-Fi network; without one, its address on the network it shares
     * out as a hotspot (the Switch may have joined it). [lan]'s client is then unbound, which is
     * what a tethered subnet needs.
     */
    override fun phoneIpv4(): Pair<String, Int>? = wifiIpv4() ?: if (lan.current.value == null) hotspotIpv4() else null

    private fun wifiIpv4(): Pair<String, Int>? = try {
        val network = lan.current.value
        val link: LinkProperties? = network?.let { connectivity?.getLinkProperties(it) }
        link?.linkAddresses
            ?.firstOrNull { val a = it.address; a is Inet4Address && !a.isLoopbackAddress && !a.isLinkLocalAddress }
            ?.let { (it.address.hostAddress ?: return@let null) to it.prefixLength }
    } catch (e: SecurityException) {
        null
    } catch (e: RuntimeException) {
        null
    }

    private fun hotspotIpv4(): Pair<String, Int>? = try {
        val addresses = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().flatMap { nif ->
            // One interface going away mid-listing must not hide the others.
            try {
                val up = nif.isUp
                val loopback = nif.isLoopback
                nif.interfaceAddresses.mapNotNull { a ->
                    val ip = (a?.address as? Inet4Address)?.takeIf { !it.isLinkLocalAddress }?.hostAddress ?: return@mapNotNull null
                    InterfaceAddress4(nif.name, ip, a.networkPrefixLength.toInt(), up, loopback)
                }
            } catch (e: SocketException) {
                emptyList()
            }
        }
        Hotspot.pick(addresses)
    } catch (e: SocketException) {
        null
    } catch (e: SecurityException) {
        null
    } catch (e: RuntimeException) {
        null
    }
}
