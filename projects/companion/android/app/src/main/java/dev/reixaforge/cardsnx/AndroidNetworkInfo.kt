package dev.reixaforge.cardsnx

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import dev.reixaforge.cardsnx.connection.LanNetwork
import dev.reixaforge.cardsnx.connection.NetworkInfo
import java.net.Inet4Address

/**
 * The phone's Wi-Fi (or Ethernet) network, not the default one: the default can be cellular right
 * after screen-on, a Wi-Fi without internet is never the default, and a VPN may be. It tracks
 * those networks with a [ConnectivityManager.NetworkCallback] and hands the newest one to [lan]
 * (whose client binds the Switch's sockets to it). [phoneIpv4] is the phone's address on it.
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

    override fun phoneIpv4(): Pair<String, Int>? = try {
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
}
