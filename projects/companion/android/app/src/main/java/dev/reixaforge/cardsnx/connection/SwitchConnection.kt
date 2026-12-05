package dev.reixaforge.cardsnx.connection

import dev.reixaforge.cardsnx.pairing.Discovery
import dev.reixaforge.cardsnx.pairing.DiscoveryResult
import dev.reixaforge.cardsnx.pairing.PairedSwitch
import dev.reixaforge.cardsnx.protocol.Codec
import dev.reixaforge.cardsnx.protocol.Command
import dev.reixaforge.cardsnx.protocol.Hello
import dev.reixaforge.cardsnx.protocol.SwitchMessage
import dev.reixaforge.cardsnx.protocol.Unknown
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

sealed interface LinkState {
    data object NotPaired : LinkState
    data object Connecting : LinkState
    data class Online(val ip: String) : LinkState
    /** Our Switch answered but already has two phones. */
    data object Busy : LinkState
    /** A Switch answered but has another key (the pairing was reset). */
    data object WrongKey : LinkState
    data object Offline : LinkState
}

/** The phone's own IPv4 address and prefix length on the current network, or null without one. */
interface NetworkInfo {
    fun phoneIpv4(): Pair<String, Int>?
}

/**
 * The one link to the paired Switch, over its `/ws` WebSocket on port 8765.
 *
 * Online after `hello`. A link silent for [WATCHDOG_MS] is dropped. Lost links reconnect after
 * 1000 ms, doubling to [MAX_BACKOFF_MS] while attempts fail. When the known IP doesn't answer (or a
 * Switch with another key does), [Discovery] looks for the Switch on the phone's subnet and a new IP
 * goes to [onIpChanged]. [LinkState.Busy] and [LinkState.WrongKey] retry every [REFUSED_RETRY_MS].
 * [nudge] (the Wi-Fi came back or changed) ends a backoff wait at once. [pause] closes the socket
 * and stops retrying until [resume]; it never shows [LinkState.Offline] (the app is out of sight,
 * and on return the user should see Connecting, not "can't find your Switch").
 *
 * While [direct] gives an address (the USB cable's local end), every attempt goes there instead,
 * without discovery; [reroute] moves a running link when the cable comes or goes.
 *
 * Each socket uses the client [clients] gives at that moment (the one bound to the Wi-Fi network).
 * All the logic runs in [scope] (one coroutine per run); socket callbacks only feed it events.
 * Binary frames go straight to [frames] from the socket thread.
 */
class SwitchConnection(
    clients: () -> OkHttpClient,
    private val scope: CoroutineScope,
    private val discovery: Discovery,
    private val network: NetworkInfo,
    private val onIpChanged: suspend (String) -> Unit,
    private val clock: Clock = SystemClock,
    /** Where to reach the Switch instead of its IP (the USB cable's local end), or null. */
    private val direct: () -> String? = { null },
) : SwitchLink {
    /** One fixed client (tests, or no network binding). */
    constructor(
        client: OkHttpClient,
        scope: CoroutineScope,
        discovery: Discovery,
        network: NetworkInfo,
        onIpChanged: suspend (String) -> Unit,
        clock: Clock = SystemClock,
        direct: () -> String? = { null },
    ) : this({ client }, scope, discovery, network, onIpChanged, clock, direct)

    private val client = DerivedClient(clients) {
        it.connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            // The daemon answers pings: a dead socket shows within seconds (the watchdog below stays as the backstop).
            .pingInterval(PING_INTERVAL_S, TimeUnit.SECONDS)
    }

    private val _state = MutableStateFlow<LinkState>(LinkState.NotPaired)
    override val state: StateFlow<LinkState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<SwitchMessage>(extraBufferCapacity = 64)
    override val messages: SharedFlow<SwitchMessage> = _messages.asSharedFlow()

    private val _frames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val frames: SharedFlow<ByteArray> = _frames.asSharedFlow()

    private val lock = Any()
    private var paired: PairedSwitch? = null
    private var job: Job? = null
    /** The current run's nudges (conflated: many nudges in a row are one). */
    private var nudges: Channel<Unit>? = null
    /** Bumped on every start/pause/resume/stop; a run only touches [state] while it is current. */
    private var generation = 0L
    @Volatile private var onlineSocket: WebSocket? = null

    /** Connects to [paired] (dropping any link to a previous Switch). */
    fun start(paired: PairedSwitch) {
        synchronized(lock) {
            this.paired = paired
            launchRun(paired)
        }
    }

    /**
     * Closes the socket and stops retrying (the app went to the background). The state stays as it
     * was, except that Online (no longer true) becomes Connecting: never Offline, which the user
     * would read as "can't find your Switch" on return.
     */
    fun pause() {
        synchronized(lock) {
            halt()
            if (paired != null && _state.value is LinkState.Online) _state.value = LinkState.Connecting
        }
    }

    /**
     * Retries now: ends the current backoff wait (and starts the backoff again from
     * [FIRST_BACKOFF_MS]). For a network change (the Wi-Fi came back). Does nothing while Online,
     * paused or stopped; a [LinkState.Busy] wait is not cut (that Switch has two phones).
     * A nudge during a connect attempt ends the backoff wait that follows it, but not a
     * [LinkState.WrongKey] wait: only a nudge sent during that wait cuts it (a deliberate exception
     * to the 15 s rule, for a real network change or the user pairing again).
     */
    fun nudge() {
        synchronized(lock) {
            if (job?.isActive == true && _state.value !is LinkState.Online) nudges?.trySend(Unit)
        }
    }

    /**
     * Starts the current run over (the USB cable came or went: the link moves to it or back to
     * Wi-Fi). Does nothing while paused or stopped.
     */
    fun reroute() {
        synchronized(lock) {
            val p = paired
            if (p != null && job?.isActive == true) launchRun(p)
        }
    }

    /** Connects again after [pause]; does nothing while a run is already going. */
    fun resume() {
        synchronized(lock) {
            val p = paired
            if (p != null && job?.isActive != true) launchRun(p)
        }
    }

    /** Forgets the Switch: closes the socket, [LinkState.NotPaired]. */
    fun stop() {
        synchronized(lock) {
            halt()
            paired = null
            _state.value = LinkState.NotPaired
        }
    }

    /** Sends [cmd] if Online; false otherwise (or if the socket refused it). */
    override fun send(cmd: Command): Boolean {
        val ws = onlineSocket ?: return false
        if (_state.value !is LinkState.Online) return false
        return ws.send(Codec.encode(cmd))
    }

    // ---- Runs

    private fun halt() {
        generation++
        job?.cancel()
        job = null
        nudges = null
        onlineSocket = null
    }

    private fun launchRun(p: PairedSwitch) {
        halt()
        val gen = generation
        _state.value = LinkState.Connecting
        val runNudges = Channel<Unit>(Channel.CONFLATED)
        nudges = runNudges
        job = scope.launch { runLink(gen, p, runNudges) }
    }

    private fun setState(gen: Long, s: LinkState) {
        synchronized(lock) {
            if (gen == generation) _state.value = s
        }
    }

    /** Online on [ws]; only for the current run, so a halted run never takes the new run's place. */
    private fun setOnline(gen: Long, ws: WebSocket, ip: String) {
        synchronized(lock) {
            if (gen == generation) {
                onlineSocket = ws
                _state.value = LinkState.Online(ip)
            }
        }
    }

    private suspend fun runLink(gen: Long, p: PairedSwitch, nudges: Channel<Unit>) {
        var ip = p.ip
        var backoff = FIRST_BACKOFF_MS
        var justDiscovered = false

        /** Waits [ms], or less if nudged. True when a nudge ended it. */
        suspend fun wait(ms: Long): Boolean = withTimeoutOrNull(ms) { nudges.receive() } != null

        /** The next backoff after a wait of [backoff]: doubled, or the first step again after a nudge. */
        fun nextBackoff(nudged: Boolean) = if (nudged) FIRST_BACKOFF_MS else (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)

        /** A wait no nudge cuts short (Busy: our Switch is there but full); drops nudges meanwhile. */
        suspend fun refusedWait() {
            delay(REFUSED_RETRY_MS)
            nudges.tryReceive()
        }

        /**
         * WrongKey: retry no faster than every [REFUSED_RETRY_MS] (the Switch has a cooldown for
         * wrong keys). Nudges sent before the wait (during the connect or the scan, or the one that
         * follows a pairing) are dropped; only a nudge sent DURING the wait cuts it. That is a
         * deliberate exception to the 15 s rule: a real network change, or the user pairing again.
         */
        suspend fun wrongKeyWait() {
            nudges.tryReceive()
            if (wait(REFUSED_RETRY_MS)) backoff = FIRST_BACKOFF_MS
        }

        suspend fun failedWait() {
            setState(gen, LinkState.Offline)
            backoff = nextBackoff(wait(backoff))
        }

        suspend fun movedTo(newIp: String) {
            if (newIp == ip) return
            ip = newIp
            val current = synchronized(lock) {
                if (gen == generation) paired = paired?.copy(ip = newIp)
                gen == generation
            }
            if (!current) return // a halted run never saves its IP over the new run's
            try {
                onIpChanged(newIp)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Saving the new IP failed; the link itself goes on.
            }
        }

        while (true) {
            try {
                val via = direct()
                val first = (via ?: ip)?.let { connectOnce(gen, it, p.key) } ?: Outcome.Failed
                // The cable didn't get through (the Switch's end refused it): Wi-Fi, if it's there,
                // rather than nothing. The cable is tried again first next time.
                val wifi = ip
                val outcome = if (via != null && first == Outcome.Failed && wifi != null && wifi != via) {
                    connectOnce(gen, wifi, p.key)
                } else {
                    first
                }
                when (outcome) {
                    Outcome.Online -> {
                        // Was online: reconnect soon, same IP.
                        backoff = FIRST_BACKOFF_MS
                        justDiscovered = false
                        setState(gen, LinkState.Connecting)
                        nudges.tryReceive() // a nudge from before the drop is stale
                        backoff = nextBackoff(wait(backoff))
                    }
                    Outcome.Opened -> {
                        // Our Switch let us in but the link ended before hello: retry the same IP.
                        justDiscovered = false
                        backoff = nextBackoff(wait(backoff))
                    }
                    Outcome.Busy -> {
                        // 503 comes only after the key matched: it is our Switch, it has two phones.
                        justDiscovered = false
                        setState(gen, LinkState.Busy)
                        refusedWait()
                    }
                    Outcome.WrongKey, Outcome.Failed -> {
                        if (via != null) {
                            // The cable: there is nothing to look for on a network.
                            if (outcome == Outcome.WrongKey) {
                                setState(gen, LinkState.WrongKey)
                                wrongKeyWait()
                            } else {
                                failedWait()
                            }
                            continue
                        }
                        if (justDiscovered) {
                            // Discovery just pointed here and it still failed: back off before scanning again.
                            justDiscovered = false
                            if (outcome == Outcome.WrongKey) {
                                setState(gen, LinkState.WrongKey)
                                wrongKeyWait()
                            } else {
                                failedWait()
                            }
                            continue
                        }
                        val net = network.phoneIpv4()
                        val found = if (net == null) {
                            DiscoveryResult.NotFound
                        } else {
                            discovery.find(p.key, ip, net.first, net.second, exclude = ip)
                        }
                        when (found) {
                            is DiscoveryResult.Found -> {
                                movedTo(found.ip)
                                justDiscovered = true
                            }
                            is DiscoveryResult.Busy -> {
                                movedTo(found.ip)
                                setState(gen, LinkState.Busy)
                                refusedWait()
                            }
                            is DiscoveryResult.WrongKey -> {
                                setState(gen, LinkState.WrongKey)
                                wrongKeyWait()
                            }
                            DiscoveryResult.NotFound -> {
                                if (outcome == Outcome.WrongKey) {
                                    setState(gen, LinkState.WrongKey)
                                    wrongKeyWait()
                                } else {
                                    failedWait()
                                }
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Something unexpected (e.g. the network query threw): count it as a failed attempt.
                justDiscovered = false
                failedWait()
            }
        }
    }

    private enum class Outcome { Online, Opened, Busy, WrongKey, Failed }

    private sealed interface Event {
        data object Open : Event
        class Text(val text: String) : Event
        class Ended(val code: Int?) : Event
        data object Silent : Event
    }

    /** One socket, from connect to its end. Returns how it went. */
    private suspend fun connectOnce(gen: Long, ip: String, key: String): Outcome = coroutineScope {
        val events = Channel<Event>(Channel.UNLIMITED)
        val live = AtomicBoolean(true)
        val lastAt = AtomicLong(clock.now())
        val opened = AtomicBoolean(false)
        val request = try {
            Request.Builder().url("ws://$ip:8765/ws?key=$key").build()
        } catch (e: IllegalArgumentException) {
            return@coroutineScope Outcome.Failed
        }
        val ws = client.get().newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    opened.set(true)
                    lastAt.set(clock.now())
                    events.trySend(Event.Open)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    lastAt.set(clock.now())
                    events.trySend(Event.Text(text))
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    lastAt.set(clock.now())
                    if (live.get()) _frames.tryEmit(bytes.toByteArray())
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                    events.trySend(Event.Ended(null))
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    events.trySend(Event.Ended(null))
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    events.trySend(Event.Ended(response?.code))
                }
            },
        )
        var online = false
        var watchdog: Job? = null
        try {
            var outcome: Outcome? = null
            while (outcome == null) {
                when (val ev = events.receive()) {
                    Event.Open -> if (watchdog == null) {
                        watchdog = launch {
                            while (true) {
                                val idle = clock.now() - lastAt.get()
                                if (idle >= WATCHDOG_MS) {
                                    events.trySend(Event.Silent)
                                    break
                                }
                                delay(WATCHDOG_MS - idle)
                            }
                        }
                    }
                    is Event.Text -> {
                        val m = Codec.decode(ev.text)
                        if (m is Hello && !online) {
                            online = true
                            setOnline(gen, ws, ip)
                        }
                        if (m !is Unknown) _messages.emit(m)
                    }
                    Event.Silent -> {
                        ws.cancel() // a dead link can take long to report its close: drop it now
                        outcome = if (online) Outcome.Online else Outcome.Opened
                    }
                    is Event.Ended -> outcome = when {
                        online -> Outcome.Online
                        opened.get() -> Outcome.Opened
                        ev.code == 403 -> Outcome.WrongKey
                        ev.code == 503 -> Outcome.Busy
                        else -> Outcome.Failed
                    }
                }
            }
            outcome
        } finally {
            live.set(false)
            watchdog?.cancel()
            if (onlineSocket === ws) onlineSocket = null
            // Paused or stopped mid-link: say goodbye so the Switch frees our place at once.
            if (!opened.get() || !ws.close(1000, null)) ws.cancel()
        }
    }

    companion object {
        const val WATCHDOG_MS = 60_000L
        const val FIRST_BACKOFF_MS = 1_000L
        const val MAX_BACKOFF_MS = 15_000L
        const val REFUSED_RETRY_MS = 15_000L
        const val CONNECT_TIMEOUT_MS = 5_000L
        const val PING_INTERVAL_S = 10L
    }
}
