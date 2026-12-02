package dev.reixaforge.cardsnx

import android.content.Context
import android.net.ConnectivityManager
import dev.reixaforge.cardsnx.connection.NetworkInfo
import java.net.Inet4Address

/** The phone's IPv4 address and prefix on the active network (Wi-Fi at home), from [ConnectivityManager]. */
class AndroidNetworkInfo(context: Context) : NetworkInfo {
    private val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)

    override fun phoneIpv4(): Pair<String, Int>? = try {
        val network = connectivity?.activeNetwork
        val link = network?.let { connectivity.getLinkProperties(it) }
        link?.linkAddresses
            ?.firstOrNull { val a = it.address; a is Inet4Address && !a.isLoopbackAddress && !a.isLinkLocalAddress }
            ?.let { (it.address.hostAddress ?: return@let null) to it.prefixLength }
    } catch (e: SecurityException) {
        null
    } catch (e: RuntimeException) {
        null
    }
}
