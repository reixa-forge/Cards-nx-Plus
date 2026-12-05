package dev.reixaforge.cardsnx.connection

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

const val HELLO = """{"type":"hello","online":true,"state":null}"""

/**
 * A pretend Switch on a [MockWebServer]: answers `/ws` with [code] (101 = WebSocket upgrade,
 * anything else = that HTTP status) and keeps count of the sockets it has open.
 */
class FakeSwitch : Closeable {
    @Volatile var code = 101
    @Volatile var sendHello = true
    @Volatile var onOpen: (WebSocket) -> Unit = {}

    /** Server-side sockets currently open. */
    val open = CopyOnWriteArraySet<WebSocket>()
    /** Server-side sockets ever opened. */
    val opens = AtomicInteger()
    /** Text frames the phone sent. */
    val received = LinkedBlockingQueue<String>()
    /** Close codes the phone sent. */
    val closeCodes = LinkedBlockingQueue<Int>()

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            open += webSocket
            opens.incrementAndGet()
            if (sendHello) webSocket.send(HELLO)
            onOpen(webSocket)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            received += text
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            open -= webSocket
            closeCodes += code
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            open -= webSocket
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            open -= webSocket
        }
    }

    val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (code == 101) MockResponse().withWebSocketUpgrade(listener) else MockResponse().setResponseCode(code)
        }
        start()
    }

    val port: Int get() = server.port

    override fun close() {
        // Server-side sockets of MockWebServer have no call to cancel(): close them, then the server.
        open.forEach { runCatching { it.close(1001, null) } }
        server.shutdown()
    }
}

/** One connection attempt the phone made: the host it asked for, the (virtual) time and the URL as asked. */
data class ConnectAttempt(val host: String, val at: Long, val url: String)

/**
 * A client whose requests go to 127.0.0.1 on the port [route] gives for the asked host
 * (`null` = connection refused, at once). Every attempt is recorded in [attempts] with [now]'s time.
 */
fun routedClient(
    attempts: MutableList<ConnectAttempt> = CopyOnWriteArrayList(),
    now: () -> Long = { 0L },
    route: (String) -> Int?,
): OkHttpClient =
    OkHttpClient.Builder()
        .addInterceptor { chain ->
            val req = chain.request()
            val host = req.url.host
            attempts += ConnectAttempt(host, now(), req.url.toString())
            val port = route(host) ?: throw IOException("refused: $host")
            chain.proceed(req.newBuilder().url(req.url.newBuilder().host("127.0.0.1").port(port).build()).build())
        }
        .build()
