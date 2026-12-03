package dev.reixaforge.cardsnx.connection

import java.net.InetAddress
import java.net.Socket
import javax.net.SocketFactory
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** A socket factory that only marks which network it belongs to. */
private class TaggedFactory(val tag: String) : SocketFactory() {
    override fun createSocket(): Socket = Socket()
    override fun createSocket(host: String?, port: Int): Socket = throw UnsupportedOperationException()
    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket = throw UnsupportedOperationException()
    override fun createSocket(host: InetAddress?, port: Int): Socket = throw UnsupportedOperationException()
    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket = throw UnsupportedOperationException()
}

class LanNetworkTest {
    @Test
    fun client_follows_the_wifi_network() {
        val base = OkHttpClient()
        val factories = mutableMapOf<String, TaggedFactory>()
        val lan = LanNetwork<String>(base) { n -> factories.getOrPut(n) { TaggedFactory(n) } }

        // No Wi-Fi known yet: the plain client.
        assertNull(lan.current.value)
        assertSame(base, lan.client())

        lan.set("wifi-1")
        assertEquals("wifi-1", lan.current.value)
        val first = lan.client()
        assertEquals("wifi-1", (first.socketFactory as TaggedFactory).tag)
        // One client per network, shared by every caller (one pool, one dispatcher).
        assertSame(first, lan.client())
        assertSame(base.dispatcher, first.dispatcher)
        assertSame(base.connectionPool, first.connectionPool)

        lan.set("wifi-2")
        val second = lan.client()
        assertNotSame(first, second)
        assertEquals("wifi-2", (second.socketFactory as TaggedFactory).tag)

        // Wi-Fi gone: back to the plain client.
        lan.set(null)
        assertSame(base, lan.client())
    }
}
