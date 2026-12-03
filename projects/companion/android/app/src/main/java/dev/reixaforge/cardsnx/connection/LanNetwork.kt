package dev.reixaforge.cardsnx.connection

import javax.net.SocketFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient

/**
 * The phone's Wi-Fi (or Ethernet) network and an [OkHttpClient] bound to it.
 *
 * Sockets on the default network go wrong for a LAN-only peer: right after screen-on the default
 * can still be cellular, a Wi-Fi without internet is not the default at all, and a VPN takes the
 * traffic. So everything that talks to the Switch uses [client], whose sockets come from the
 * Wi-Fi network's own socket factory. [N] is `android.net.Network` in the app (tests use any key);
 * the Android side only calls [set] when the Wi-Fi network appears, changes or goes.
 */
class LanNetwork<N : Any>(
    private val base: OkHttpClient,
    private val socketFactoryOf: (N) -> SocketFactory,
) {
    private val _current = MutableStateFlow<N?>(null)

    /** The Wi-Fi network, or null without one (then [client] is the plain client). */
    val current: StateFlow<N?> = _current.asStateFlow()

    private val lock = Any()
    private var cached: Pair<N, OkHttpClient>? = null

    fun set(network: N?) {
        _current.value = network
    }

    /** The client for the current network: one per network, sharing [base]'s pool and threads. */
    fun client(): OkHttpClient {
        val n = _current.value ?: return base
        synchronized(lock) {
            cached?.let { (network, client) -> if (network == n) return client }
            val client = base.newBuilder().socketFactory(socketFactoryOf(n)).build()
            cached = n to client
            return client
        }
    }
}

/**
 * [source]'s current client with [tune] applied (timeouts), rebuilt only when [source] hands out
 * another client (the Wi-Fi network changed).
 */
internal class DerivedClient(
    private val source: () -> OkHttpClient,
    private val tune: (OkHttpClient.Builder) -> OkHttpClient.Builder,
) {
    @Volatile private var cached: Pair<OkHttpClient, OkHttpClient>? = null

    fun get(): OkHttpClient {
        val base = source()
        cached?.let { (from, client) -> if (from === base) return client }
        val client = tune(base.newBuilder()).build()
        cached = base to client
        return client
    }
}
