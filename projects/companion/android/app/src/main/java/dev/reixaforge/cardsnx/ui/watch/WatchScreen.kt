package dev.reixaforge.cardsnx.ui.watch

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.connection.SwitchLink
import dev.reixaforge.cardsnx.protocol.Command
import dev.reixaforge.cardsnx.protocol.Ping
import dev.reixaforge.cardsnx.protocol.Pong
import dev.reixaforge.cardsnx.protocol.Screen
import dev.reixaforge.cardsnx.protocol.ScreenOff
import dev.reixaforge.cardsnx.ui.components.FullScreenDialogWindow
import dev.reixaforge.cardsnx.ui.components.findActivity
import dev.reixaforge.cardsnx.ui.theme.Cards
import dev.reixaforge.cardsnx.ui.theme.HaloPalette
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** While watching, `screen` is sent this often; the Switch stops sending once it isn't (as the page). */
const val SCREEN_REPEAT_MS = 4_000L

/** How often the link's round trip is measured while watching. */
const val PING_MS = 1_000L

/** After this many decoders in a row could not be set up, the phone can't play the stream. */
const val MAX_OPEN_FAILURES = 3

/** Once the picture is live, the close button and label hide after this long (a tap shows them). */
private const val CHROME_MS = 3_000L

/** The longest the screen waits for the phone to turn to landscape before showing anyway. */
private const val TURN_WAIT_MS = 700L

private const val VIDEO_RATIO = VIDEO_WIDTH.toFloat() / VIDEO_HEIGHT

object WatchTags {
    const val SCREEN = "watchScreen"
    const val WAITING = "watchWaiting"
    const val RECONNECTING = "watchReconnecting"
    const val LATENCY = "watchLatency"
}

/**
 * Watching the Switch's screen, without Android's views (so it is tested with a fake decoder).
 * While started ([start] to [stop], the screen in sight) it sends [Screen] at once and every
 * [SCREEN_REPEAT_MS] (and again when the link comes back), and feeds [frames] through [gate] to the
 * decoder of the current surface; [stop] sends [ScreenOff] and releases the decoder. The decoder
 * comes from [attach] (a surface exists) and goes at [detach] (the surface is gone). [showing] is
 * false ("Waiting for the game's picture…") until a decoder reports its first frame via [rendered].
 * When the link comes back, frames may have been lost, so the gate waits for a keyframe. After
 * [MAX_OPEN_FAILURES] decoders in a row failed to start ([openFailed]), [unplayable] turns true.
 */
class WatchSession(
    private val send: (Command) -> Boolean,
    private val frames: Flow<ByteArray>,
    private val online: Flow<Boolean> = emptyFlow(),
    private val gate: FrameGate = FrameGate(),
    /** The Switch's answers to [Ping]; null: no pinging (no latency readout). */
    private val pongs: Flow<Long>? = null,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    /** The link's and the decoder's delay while watching. */
    val latency = LatencyMeter()

    private val lock = Any()
    private var job: Job? = null
    private var newPlayer: (() -> VideoPlayer)? = null
    private var player: VideoPlayer? = null

    @Volatile private var started = false

    private val _showing = MutableStateFlow(false)
    val showing: StateFlow<Boolean> = _showing.asStateFlow()

    private val openFailures = java.util.concurrent.atomic.AtomicInteger()
    private val _unplayable = MutableStateFlow(false)
    val unplayable: StateFlow<Boolean> = _unplayable.asStateFlow()

    /**
     * Starts watching in [scope]; frames are fed in [feed] (off the main thread in the app). Does
     * nothing when already started.
     */
    fun start(scope: CoroutineScope, feed: CoroutineContext = EmptyCoroutineContext) {
        synchronized(lock) {
            if (job != null) return
            started = true
            gate.reset()
            clearUnplayable()
            if (player == null) player = newPlayer?.invoke()
            latency.reset()
            job = scope.launch {
                pongs?.let { answers ->
                    launch { answers.collect { latency.roundTrip(clock() - it) } }
                    launch {
                        while (true) {
                            send(Ping(clock()))
                            delay(PING_MS)
                        }
                    }
                }
                launch {
                    while (true) {
                        send(Screen)
                        delay(SCREEN_REPEAT_MS)
                    }
                }
                launch {
                    // The page asks again as soon as the socket is back (not up to 4 s later).
                    var was: Boolean? = null
                    online.collect { now ->
                        if (was == false && now) {
                            // Frames were lost meanwhile: decoding on from them would smear.
                            synchronized(lock) { gate.reset() }
                            send(Screen)
                        }
                        was = now
                    }
                }
                launch(feed) { frames.collect { onFrame(it) } }
            }
        }
    }

    /** Stops watching: no more asking, `screen_off`, the decoder released. Nothing if not started. */
    fun stop() {
        val p = synchronized(lock) {
            val j = job ?: return
            j.cancel()
            job = null
            started = false
            _showing.value = false
            player.also { player = null }
        }
        send(ScreenOff)
        p?.release()
    }

    /** A surface to draw on: [newPlayer] makes its decoder (now if watching, else at [start]). */
    fun attach(newPlayer: () -> VideoPlayer) {
        val old = synchronized(lock) {
            this.newPlayer = newPlayer
            clearUnplayable()
            val old = player
            player = if (job != null) newPlayer() else null
            gate.reset()
            _showing.value = false
            old
        }
        old?.release()
    }

    /** The surface is gone: its decoder is released. */
    fun detach() {
        val p = synchronized(lock) {
            newPlayer = null
            gate.reset()
            _showing.value = false
            player.also { player = null }
        }
        p?.release()
    }

    /** A frame spent [us] in the decoder (from the decoder's thread). */
    fun decoded(us: Long) = latency.decoded(us)

    /** The decoder showed its first frame (from the decoder's thread). */
    fun rendered() {
        openFailures.set(0)
        if (started) _showing.value = true
    }

    /** A new start or surface tries decoders afresh. */
    private fun clearUnplayable() {
        openFailures.set(0)
        _unplayable.value = false
    }

    /** No decoder could be set up for a keyframe (from the feeding thread). */
    fun openFailed() {
        if (openFailures.incrementAndGet() >= MAX_OPEN_FAILURES) _unplayable.value = true
    }

    private fun onFrame(frame: ByteArray) {
        // Decided under the lock, fed outside it: feed can set up a codec (it takes a while), and
        // attach, detach and stop run on the main thread and need the lock. A player released
        // meanwhile ignores the frame (see [VideoPlayer.feed]).
        val p: VideoPlayer
        val data: ByteArray
        synchronized(lock) {
            val current = player
            if (current == null || job == null) {
                gate.reset() // (the next decoder starts at a keyframe)
                return
            }
            data = gate.accept(frame, current.queued) ?: return
            p = current
        }
        p.feed(data, frame[0] == KEYFRAME)
    }
}

/**
 * The Switch's screen, full screen and landscape, over the app (the page's `#screenView`). It
 * watches while it is in sight: going to the background or closing it stops the stream and
 * releases the decoder; coming back starts again.
 */
@Composable
fun WatchScreen(link: SwitchLink, onClose: () -> Unit) {
    val linkState by link.state.collectAsStateWithLifecycle()
    val session = remember(link) {
        WatchSession(
            link::send, link.frames, link.state.map { it is LinkState.Online },
            pongs = link.messages.filterIsInstance<Pong>().map { it.t },
        )
    }
    val latency by session.latency.now.collectAsStateWithLifecycle()
    val showing by session.showing.collectAsStateWithLifecycle()
    val unplayable by session.unplayable.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    // In sight (started) = watching. The observer gets the current state at once.
    DisposableEffect(session, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> session.start(scope, Dispatchers.Default)
                Lifecycle.Event.ON_STOP -> session.stop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            session.stop()
        }
    }

    // Landscape while watching; the activity handles the turn itself (no recreation, the stream goes on).
    val activity = LocalContext.current.findActivity()
    DisposableEffect(activity) {
        val before = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose { if (activity != null && before != null) activity.requestedOrientation = before }
    }

    // Shown once the turn to landscape has happened, so nothing is laid out upright first and then
    // turned while the picture loads; black over the app meanwhile. Where the system doesn't turn
    // the app (some tablets, a window in multi-window), it is shown after [TURN_WAIT_MS] anyway.
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var waited by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(TURN_WAIT_MS)
        waited = true
    }
    if (!landscape && !waited) {
        BackHandler(onBack = onClose)
        Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures { } })
        return
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        FullScreenDialogWindow()
        val context = LocalContext.current
        var fill by remember { mutableStateOf(WatchPrefs.fill(context)) }
        val toggleFill = {
            fill = !fill
            WatchPrefs.setFill(context, fill)
        }
        var chrome by remember { mutableStateOf(true) }
        LaunchedEffect(chrome, showing) {
            if (chrome && showing) {
                delay(CHROME_MS)
                chrome = false
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .testTag(WatchTags.SCREEN)
                .pointerInput(Unit) { detectTapGestures(onTap = { chrome = !chrome }, onDoubleTap = { toggleFill() }) },
        ) {
            AndroidView(
                factory = { context ->
                    SurfaceView(context).apply {
                        keepScreenOn = true
                        holder.setFixedSize(VIDEO_WIDTH, VIDEO_HEIGHT) // (the display scales it)
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                session.attach { H264Player(holder.surface, session::rendered, session::openFailed, onDecoded = session::decoded) }
                            }

                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

                            override fun surfaceDestroyed(holder: SurfaceHolder) = session.detach()
                        })
                    }
                },
                modifier = if (fill) {
                    Modifier.fillMaxSize().cover(VIDEO_RATIO)
                } else {
                    Modifier.align(Alignment.Center).aspectRatio(VIDEO_RATIO)
                },
            )

            val online = linkState is LinkState.Online
            AnimatedVisibility(!showing, enter = fadeIn(tween(200)), exit = fadeOut(tween(400))) {
                Waiting(online, unplayable)
            }

            // The link dropped: the last picture stays, saying so.
            AnimatedVisibility(
                showing && !online,
                modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.displayCutout),
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(300)),
            ) {
                Badge("Reconnecting…", Cards.Amber, Modifier.padding(bottom = 22.dp).testTag(WatchTags.RECONNECTING))
            }

            AnimatedVisibility(
                chrome || !showing,
                modifier = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.displayCutout),
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(300)),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        if (showing && online) {
                            Badge("Live from your Switch", Cards.Red)
                            latencyText(latency)?.let {
                                Spacer(Modifier.width(10.dp))
                                Badge(it, Cards.Teal, Modifier.testTag(WatchTags.LATENCY))
                            }
                        }
                    }
                    if (showing) {
                        RoundButton(
                            if (fill) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                            if (fill) "Fit to screen" else "Fill screen",
                            toggleFill,
                        )
                        Spacer(Modifier.width(10.dp))
                    }
                    RoundButton(Icons.Rounded.Close, "Close", onClose)
                }
            }
        }
    }
}

/** Until the first frame shows: what the page says, over the night background. */
@Composable
private fun Waiting(online: Boolean, unplayable: Boolean) {
    Column(
        Modifier.fillMaxSize().background(Cards.Night).padding(32.dp).testTag(WatchTags.WAITING),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (unplayable) {
            Text(
                "This phone can't play the Switch's video",
                style = MaterialTheme.typography.titleMedium,
                color = Cards.Ink,
                textAlign = TextAlign.Center,
            )
        } else {
            CircularProgressIndicator(color = Cards.Teal, strokeWidth = 3.dp, modifier = Modifier.size(34.dp))
            Text(
                if (online) "Waiting for the game's picture…" else "Connecting to your Switch…",
                style = MaterialTheme.typography.titleMedium,
                color = Cards.Ink,
                textAlign = TextAlign.Center,
            )
            Text(
                "HOME isn't sent, only games",
                style = MaterialTheme.typography.bodyMedium,
                color = Cards.Muted,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** A small label over the picture: "Live from your Switch" (the page's), or "Reconnecting…". */
@Composable
private fun Badge(text: String, dot: Color, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(50)
    Row(
        modifier.background(Color(0xB3070B1D), shape).border(1.dp, HaloPalette.line, shape).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(8.dp).background(dot, CircleShape))
        Text(text, style = MaterialTheme.typography.labelLarge, color = HaloPalette.ink)
    }
}

/** A round button over the picture: close, fill or fit. */
@Composable
private fun RoundButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier
            .size(44.dp)
            .background(Color(0xB3070B1D), CircleShape)
            .border(1.dp, HaloPalette.line, CircleShape)
            .clickable(source, ripple(bounded = false), role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = HaloPalette.ink) }
}

/**
 * Sizes the content to cover the whole space at [ratio] (width / height), centred: what sticks out
 * on two sides is cut off by the screen's edges (filling the screen without stretching the picture).
 */
internal fun Modifier.cover(ratio: Float): Modifier = layout { measurable, constraints ->
    val w = constraints.maxWidth
    val h = constraints.maxHeight
    val (cw, ch) = coverSize(w, h, ratio)
    val placeable = measurable.measure(Constraints.fixed(cw, ch))
    layout(w, h) { placeable.place((w - cw) / 2, (h - ch) / 2) }
}

/** Whether the picture fills the screen (cut at two sides) or fits in it, kept on the phone. */
object WatchPrefs {
    private const val FILE = "watch"
    private const val FILL = "fill"

    fun fill(context: Context): Boolean = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(FILL, false)

    fun setFill(context: Context, fill: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(FILL, fill).apply()
    }
}
