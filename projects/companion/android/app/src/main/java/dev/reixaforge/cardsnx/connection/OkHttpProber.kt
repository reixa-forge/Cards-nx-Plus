package dev.reixaforge.cardsnx.connection

import dev.reixaforge.cardsnx.pairing.ProbeResult
import dev.reixaforge.cardsnx.pairing.Prober
import dev.reixaforge.cardsnx.protocol.Codec
import dev.reixaforge.cardsnx.protocol.Hello
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * Asks one host whether it is the paired Switch: opens its `/ws` and waits for `hello`.
 * `101` + `hello` → [ProbeResult.Found] (then closes with 1000), `403` → [ProbeResult.WrongKey],
 * `503` → [ProbeResult.Busy], anything else (refused, other status, no hello) → [ProbeResult.Nothing].
 * Each probe takes at most [PROBE_LIMIT_MS]; a cancelled probe cancels its socket. Each probe uses
 * the client [clients] gives at that moment (the one bound to the Wi-Fi network).
 */
class OkHttpProber(clients: () -> OkHttpClient) : Prober {
    /** One fixed client (tests, or no network binding). */
    constructor(client: OkHttpClient) : this({ client })

    private val client = DerivedClient(clients) {
        it.connectTimeout(PROBE_LIMIT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(PROBE_LIMIT_MS, TimeUnit.MILLISECONDS)
            .writeTimeout(PROBE_LIMIT_MS, TimeUnit.MILLISECONDS)
    }

    override suspend fun probe(ip: String, key: String): ProbeResult =
        withTimeoutOrNull(PROBE_LIMIT_MS) { ask(ip, key) } ?: ProbeResult.Nothing

    private suspend fun ask(ip: String, key: String): ProbeResult {
        val request = try {
            Request.Builder().url("ws://$ip:8765/ws?key=$key").build()
        } catch (e: IllegalArgumentException) {
            return ProbeResult.Nothing
        }
        return suspendCancellableCoroutine { cont ->
            val done = AtomicBoolean(false)
            fun finish(ws: WebSocket, r: ProbeResult) {
                if (!done.compareAndSet(false, true)) return
                if (r == ProbeResult.Found) {
                    if (!ws.close(1000, null)) ws.cancel()
                } else {
                    ws.cancel()
                }
                cont.resume(r)
            }
            val ws = client.get().newWebSocket(
                request,
                object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (Codec.decode(text) is Hello) finish(webSocket, ProbeResult.Found)
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) =
                        finish(webSocket, ProbeResult.Nothing)

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) =
                        finish(webSocket, ProbeResult.Nothing)

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
                        finish(
                            webSocket,
                            when (response?.code) {
                                403 -> ProbeResult.WrongKey
                                503 -> ProbeResult.Busy
                                else -> ProbeResult.Nothing
                            },
                        )
                },
            )
            cont.invokeOnCancellation {
                done.set(true)
                ws.cancel()
            }
        }
    }

    companion object {
        const val PROBE_LIMIT_MS = 1_500L
    }
}
