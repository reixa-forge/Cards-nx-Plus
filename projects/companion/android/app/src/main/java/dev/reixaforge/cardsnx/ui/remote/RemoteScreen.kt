package dev.reixaforge.cardsnx.ui.remote

import androidx.compose.material.icons.rounded.Tv
import dev.reixaforge.cardsnx.ui.components.halo
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.BrightnessLow
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.connection.SwitchLink
import dev.reixaforge.cardsnx.data.SwitchRepository
import dev.reixaforge.cardsnx.protocol.Command
import dev.reixaforge.cardsnx.protocol.Find
import dev.reixaforge.cardsnx.protocol.Key
import dev.reixaforge.cardsnx.protocol.Music
import dev.reixaforge.cardsnx.protocol.MusicCmd
import dev.reixaforge.cardsnx.protocol.PadButton
import dev.reixaforge.cardsnx.protocol.Power
import dev.reixaforge.cardsnx.protocol.SysCmd
import dev.reixaforge.cardsnx.protocol.Type
import dev.reixaforge.cardsnx.ui.components.AccentButton
import dev.reixaforge.cardsnx.ui.components.CardsSlider
import dev.reixaforge.cardsnx.ui.components.Eyebrow
import dev.reixaforge.cardsnx.ui.components.FullScreenDialogWindow
import dev.reixaforge.cardsnx.ui.components.Haptics
import dev.reixaforge.cardsnx.ui.components.MutedText
import dev.reixaforge.cardsnx.ui.components.Panel
import dev.reixaforge.cardsnx.ui.components.SectionTitle
import dev.reixaforge.cardsnx.ui.components.Skeleton
import dev.reixaforge.cardsnx.ui.components.SoftButton
import dev.reixaforge.cardsnx.ui.components.pressScale
import dev.reixaforge.cardsnx.ui.components.rememberArriving
import dev.reixaforge.cardsnx.ui.components.rememberHaptics
import dev.reixaforge.cardsnx.ui.theme.Cards
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

object RemoteTags {
    const val SCROLL = "remoteScroll"
    const val STICK_LEFT = "stickLeft"
    const val STICK_RIGHT = "stickRight"
    const val TYPE_FIELD = "typeField"
    const val MUSIC_VOLUME = "musicVolume"
    const val BRIGHTNESS = "brightness"
    const val FULL_PAD = "fullPad"

    fun key(b: PadButton) = "pad-" + b.name
}

/** While the Remote is on screen, what's playing is asked for this often (as the page). */
const val MUSIC_POLL_MS = 4_000L

/** Brightness as the Switch takes it (the page's slider: 5–100). */
val BrightnessRange = 5..100

/** How long a pad button stays held when pressed through its click action (TalkBack). */
private const val ACCESSIBLE_PRESS_MS = 100L

/** Where the brightness slider starts when the Switch did not say (as the page does). */
private const val UnknownBrightness = 50

/** The page's confirm question for each power command. */
internal fun powerQuestion(p: Int): String = when (p) {
    1 -> "Put your Switch to sleep?"
    2 -> "Turn your Switch off?"
    else -> "Restart your Switch?"
}

private fun powerLabel(p: Int): String = when (p) {
    1 -> "Sleep"
    2 -> "Power off"
    else -> "Restart"
}

/**
 * The Remote bound to the link: one [PadController] for the screen's life (everything is let go when
 * the screen leaves or the app goes to the background), and what's playing asked every
 * [MUSIC_POLL_MS] while the screen is visible.
 */
@Composable
fun RemoteRoute(
    repository: SwitchRepository,
    link: SwitchLink,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    onWatch: () -> Unit = {},
) {
    val linkState by link.state.collectAsStateWithLifecycle()
    val music by repository.music.collectAsStateWithLifecycle()
    val brightness by repository.brightness.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val pad = remember(link, scope) { PadController(link::send, scope) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    DisposableEffect(pad, lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) pad.releaseAll() }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            pad.releaseAll()
        }
    }
    val lifecycleState by lifecycle.currentStateAsState()
    val visible = lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    LaunchedEffect(link, visible) {
        while (visible) {
            delay(MUSIC_POLL_MS)
            link.send(MusicCmd())
        }
    }
    RemoteScreen(linkState, music, brightness, pad, link::send, modifier, contentPadding, onWatch)
}

/**
 * The Remote, as the page's tab: what's playing (YouTube Music), the controller (and a full-screen
 * one), typing, and the Switch itself (brightness, sleep, restart, power off, find it).
 */
@Composable
fun RemoteScreen(
    linkState: LinkState,
    music: Music?,
    brightness: Int?,
    pad: PadController,
    send: (Command) -> Boolean,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    onWatch: () -> Unit = {},
) {
    val online = linkState is LinkState.Online
    val haptics = rememberHaptics()
    var fullPad by rememberSaveable { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(0) }

    Column(
        modifier
            .fillMaxSize()
            .testTag(RemoteTags.SCROLL)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
            .padding(top = contentPadding.calculateTopPadding() + 4.dp, bottom = contentPadding.calculateBottomPadding() + 24.dp),
    ) {
        AnimatedVisibility(!online, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            MutedText("The remote works once your Switch is online.", Modifier.padding(bottom = 12.dp))
        }
        ScreenCard(
            online,
            onWatch = {
                if (online) {
                    haptics.tick()
                    onWatch()
                } else {
                    haptics.reject()
                }
            },
            onFullPad = {
                haptics.tick()
                fullPad = true
            },
        )

        Spacer(Modifier.height(14.dp))
        PadPanel(pad, haptics)

        Spacer(Modifier.height(14.dp))
        MusicCard(music, linkState, send, haptics)

        SectionTitle("Type on your Switch")
        MutedText("Open a text box on your Switch first, then type here and tap Send.", Modifier.padding(bottom = 12.dp))
        Typer(online, send, haptics)

        SectionTitle("Switch")
        SwitchPanel(online, brightness, send, onPower = { asking = it }, onFind = {
            if (send(Find)) haptics.confirm()
        })
    }

    if (fullPad) {
        FullPad(pad, haptics, onClose = { fullPad = false })
    }

    if (asking != 0) {
        val p = asking
        AlertDialog(
            onDismissRequest = { asking = 0 },
            containerColor = Cards.Panel2,
            shape = Cards.CardShape,
            title = { Text(powerQuestion(p), style = MaterialTheme.typography.titleLarge) },
            confirmButton = {
                TextButton(onClick = {
                    asking = 0
                    if (send(Power(p))) haptics.confirm()
                }) {
                    Text(powerLabel(p), color = if (p == 2) Cards.Red else Cards.Teal, style = MaterialTheme.typography.labelLarge)
                }
            },
            dismissButton = {
                TextButton(onClick = { asking = 0 }) { Text("Cancel", color = Cards.Muted, style = MaterialTheme.typography.labelLarge) }
            },
        )
    }
}

// ---- The screen

/** The Switch's screen: watch it live, or turn the phone into a full-screen controller. */
@Composable
private fun ScreenCard(online: Boolean, onWatch: () -> Unit, onFullPad: () -> Unit) {
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            val shape = RoundedCornerShape(14.dp)
            Box(Modifier.size(48.dp).halo(shape, on = online, glow = 12.dp).background(Cards.Pill, shape), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Tv, contentDescription = null, tint = Cards.OnPill, modifier = Modifier.size(24.dp))
            }
            Column(Modifier.weight(1f)) {
                Text("Your Switch's screen", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (online) "Watch it live, fit or fill" else "Shows once your Switch is online",
                    style = MaterialTheme.typography.bodySmall,
                    color = Cards.Muted,
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AccentButton(
                "Watch",
                onClick = onWatch,
                enabled = online,
                modifier = Modifier.weight(1f),
                leading = { Icon(Icons.Rounded.Tv, contentDescription = null, modifier = Modifier.size(20.dp)) },
            )
            SoftButton(
                "Full screen controller",
                onClick = onFullPad,
                modifier = Modifier.weight(1.4f),
                leading = { Icon(Icons.Rounded.Fullscreen, contentDescription = null, modifier = Modifier.size(20.dp)) },
            )
        }
    }
}

// ---- Music

@Composable
private fun MusicCard(music: Music?, linkState: LinkState, send: (Command) -> Boolean, haptics: Haptics) {
    val online = linkState is LinkState.Online
    val arriving = rememberArriving(linkState)
    val loading = music == null && arriving
    val on = music?.on == true
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            val art = RoundedCornerShape(18.dp)
            Box(
                Modifier.size(64.dp).background(Cards.Panel2, art).border(1.dp, Cards.Line, art),
                contentAlignment = Alignment.Center,
            ) {
                val playing = on && music?.playing == true
                val glow by animateColorAsState(if (playing) Cards.Teal else Cards.Muted, tween(300), label = "note")
                Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = glow, modifier = Modifier.size(28.dp))
            }
            Column(Modifier.weight(1f)) {
                Eyebrow("YouTube Music")
                if (loading) {
                    Skeleton(Modifier.padding(top = 6.dp).fillMaxWidth(0.7f).height(16.dp), RoundedCornerShape(6.dp))
                    Skeleton(Modifier.padding(top = 6.dp).fillMaxWidth(0.4f).height(12.dp), RoundedCornerShape(5.dp))
                } else {
                    val title = if (on) music?.title?.ifEmpty { null } ?: "Nothing playing" else "Not running"
                    val artist = if (on) music?.artist.orEmpty() else "Start YouTube Music on your Switch"
                    AnimatedContent(title to artist, transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) }, label = "track") { (t, a) ->
                        Column {
                            Text(
                                t,
                                Modifier.padding(top = 2.dp),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (a.isNotEmpty()) {
                                Text(a, style = MaterialTheme.typography.bodySmall, color = Cards.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val tap = { a: String -> { if (send(MusicCmd(a))) haptics.tick() } }
            MusicKey(Icons.Rounded.SkipPrevious, "Previous", online, Modifier.weight(1f), tap("prev"))
            val playing = on && music?.playing == true
            MusicKey(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play", online, Modifier.weight(1f), tap("toggle"))
            MusicKey(Icons.Rounded.SkipNext, "Next", online, Modifier.weight(1f), tap("next"))
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Rounded.VolumeDown, contentDescription = null, tint = Cards.Muted, modifier = Modifier.size(20.dp))
            CardsSlider(
                value = music?.volume?.takeIf { on },
                range = 0..100,
                onSet = { send(MusicCmd("volume", it)) },
                modifier = Modifier.weight(1f).padding(horizontal = 6.dp).testTag(RemoteTags.MUSIC_VOLUME)
                    .semantics { contentDescription = "Music volume" },
                enabled = online && on,
            )
            Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, tint = Cards.Muted, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun MusicKey(icon: ImageVector, label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier
            .pressScale(source, 0.94f)
            .alpha(if (enabled) 1f else 0.45f)
            .height(44.dp)
            .background(Cards.Panel2, shape)
            .border(1.dp, Cards.Line, shape)
            .clickable(source, ripple(), enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = Cards.Ink, modifier = Modifier.size(24.dp)) }
}

// ---- The controller

/** Sizes of one controller layout. */
private class PadSizes(val key: Dp, val stick: Dp, val mid: Dp, val shoulder: Dp)

/**
 * The page's `.pad`: shoulders on top; the left stick, the small middle buttons and ABXY; then the
 * D-pad and the right stick, as on a Pro Controller. Touches on it never scroll the page.
 */
@Composable
private fun PadPanel(pad: PadController, haptics: Haptics) {
    val shape = Cards.CardShape
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .background(Cards.Panel, shape)
            .border(1.dp, Cards.Line, shape)
            .swallowTouches()
            .padding(horizontal = 10.dp, vertical = 14.dp),
    ) {
        // Fits 300 dp (a 360 dp phone) to 400 dp and up: two clusters, the middle column and gaps.
        val cluster = min((maxWidth - 96.dp) / 2, 150.dp)
        val sizes = PadSizes(
            key = min((cluster - 8.dp) / 3, 46.dp),
            stick = min(cluster * 0.9f, 124.dp),
            mid = 40.dp,
            shoulder = 40.dp,
        )
        val lit by pad.pressed.collectAsStateWithLifecycle()
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Shoulder(PadButton.ZL, pad, haptics, lit, sizes, Modifier.weight(1f))
                Shoulder(PadButton.L, pad, haptics, lit, sizes, Modifier.weight(1f))
                Spacer(Modifier.weight(0.5f))
                Shoulder(PadButton.R, pad, haptics, lit, sizes, Modifier.weight(1f))
                Shoulder(PadButton.ZR, pad, haptics, lit, sizes, Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Stick(true, pad, haptics, sizes.stick) }
                MidKeys(pad, haptics, lit, sizes)
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { FaceKeys(pad, haptics, lit, sizes) }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { DPad(pad, haptics, lit, sizes) }
                Spacer(Modifier.width(sizes.mid * 2 + 8.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Stick(false, pad, haptics, sizes.stick) }
            }
        }
    }
}

/** Takes every touch that lands on it (after its buttons and sticks had theirs), so a parent never scrolls from it. */
private fun Modifier.swallowTouches(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false).consume()
        do {
            val event = awaitPointerEvent()
            event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
    }
}

/**
 * One controller button: held while a finger is on it (wherever that finger then moves), lit in the
 * accent while held, a light tick on press. Each finger is its own, so buttons and sticks combine.
 */
@Composable
private fun PadKey(
    button: PadButton,
    pad: PadController,
    haptics: Haptics,
    lit: Boolean,
    shape: Shape,
    modifier: Modifier,
    label: String,
    description: String = label,
    fontSize: Int = 15,
    icon: ImageVector? = null,
) {
    val scale by animateFloatAsState(if (lit) 0.9f else 1f, spring(dampingRatio = 0.55f, stiffness = 1200f), label = "key")
    val tap = rememberCoroutineScope()
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            // A held key wears the Halo ring, HOME always does (it's the way back, as on the Switch).
            .halo(shape, on = lit || button == PadButton.Home, glow = if (lit) 12.dp else 6.dp)
            .then(
                if (lit) Modifier.background(Cards.Accent, shape) else Modifier.background(Cards.Panel2, shape).border(1.dp, Cards.Line, shape),
            )
            .testTag(RemoteTags.key(button))
            .semantics {
                contentDescription = description
                role = Role.Button
                // TalkBack's double-tap (no touches reach pointerInput then): a short press, as a tap.
                onClick {
                    haptics.tick()
                    pad.press(button)
                    tap.launch {
                        try {
                            delay(ACCESSIBLE_PRESS_MS)
                        } finally {
                            pad.release(button)
                        }
                    }
                    true
                }
            }
            .pointerInput(button, pad) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false).consume()
                    haptics.tick()
                    pad.press(button)
                    try {
                        do {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                    } finally {
                        pad.release(button)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val color = if (lit) Cards.OnAccent else Cards.Ink
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size((fontSize + 5).dp))
        } else {
            Text(label, color = color, style = MaterialTheme.typography.labelLarge.copy(fontSize = fontSize.sp, fontWeight = FontWeight.Bold))
        }
    }
}

@Composable
private fun Shoulder(b: PadButton, pad: PadController, haptics: Haptics, lit: Set<PadButton>, sizes: PadSizes, modifier: Modifier) {
    PadKey(b, pad, haptics, b in lit, RoundedCornerShape(12.dp), modifier.height(sizes.shoulder), b.name, fontSize = 13)
}

@Composable
private fun MidKeys(pad: PadController, haptics: Haptics, lit: Set<PadButton>, sizes: PadSizes) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PadKey(PadButton.Minus, pad, haptics, PadButton.Minus in lit, CircleShape, Modifier.size(sizes.mid), "−", "Minus")
            PadKey(PadButton.Plus, pad, haptics, PadButton.Plus in lit, CircleShape, Modifier.size(sizes.mid), "+", "Plus")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PadKey(PadButton.Capture, pad, haptics, PadButton.Capture in lit, RoundedCornerShape(10.dp), Modifier.size(sizes.mid), "◼", "Capture", fontSize = 13)
            PadKey(PadButton.Home, pad, haptics, PadButton.Home in lit, CircleShape, Modifier.size(sizes.mid), "HOME", "HOME", icon = Icons.Rounded.Home)
        }
    }
}

/** Three by three, the way ABXY and the D-pad sit (top, left, right, bottom). */
@Composable
private fun Diamond(gap: Dp, key: Dp, top: @Composable () -> Unit, left: @Composable () -> Unit, right: @Composable () -> Unit, bottom: @Composable () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(gap)) {
        top()
        Row(horizontalArrangement = Arrangement.spacedBy(key + gap * 2)) {
            left()
            right()
        }
        bottom()
    }
}

@Composable
private fun FaceKeys(pad: PadController, haptics: Haptics, lit: Set<PadButton>, sizes: PadSizes) {
    val k = Modifier.size(sizes.key)
    val f = (sizes.key.value * 0.38f).toInt().coerceIn(13, 18)
    Diamond(
        4.dp, sizes.key,
        top = { PadKey(PadButton.X, pad, haptics, PadButton.X in lit, CircleShape, k, "X", fontSize = f) },
        left = { PadKey(PadButton.Y, pad, haptics, PadButton.Y in lit, CircleShape, k, "Y", fontSize = f) },
        right = { PadKey(PadButton.A, pad, haptics, PadButton.A in lit, CircleShape, k, "A", fontSize = f) },
        bottom = { PadKey(PadButton.B, pad, haptics, PadButton.B in lit, CircleShape, k, "B", fontSize = f) },
    )
}

@Composable
private fun DPad(pad: PadController, haptics: Haptics, lit: Set<PadButton>, sizes: PadSizes) {
    val k = Modifier.size(sizes.key)
    val shape = RoundedCornerShape(10.dp)
    val f = (sizes.key.value * 0.32f).toInt().coerceIn(12, 16)
    Diamond(
        4.dp, sizes.key,
        top = { PadKey(PadButton.Up, pad, haptics, PadButton.Up in lit, shape, k, "▲", "Up", fontSize = f) },
        left = { PadKey(PadButton.Left, pad, haptics, PadButton.Left in lit, shape, k, "◀", "Left", fontSize = f) },
        right = { PadKey(PadButton.Right, pad, haptics, PadButton.Right in lit, shape, k, "▶", "Right", fontSize = f) },
        bottom = { PadKey(PadButton.Down, pad, haptics, PadButton.Down in lit, shape, k, "▼", "Down", fontSize = f) },
    )
}

/**
 * The page's full-screen controller: the whole screen, sideways like a Pro Controller (turned a
 * quarter when the phone is upright), system bars hidden. The same [pad] as the tab's.
 */
@Composable
private fun FullPad(pad: PadController, haptics: Haptics, onClose: () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        FullScreenDialogWindow(onDispose = pad::releaseAll)
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(Cards.Night)
                .testTag(RemoteTags.FULL_PAD),
        ) {
            val upright = maxHeight > maxWidth
            Box(Modifier.fillMaxSize().quarterTurn(upright).windowInsetsPadding(WindowInsets.displayCutout)) {
                FullPadLayout(pad, haptics, onClose)
            }
        }
    }
}

/** Lays the content out in the swapped size and turns it a quarter clockwise (the page's `.fpad.rot`). */
private fun Modifier.quarterTurn(on: Boolean): Modifier = if (!on) this else layout { measurable, constraints ->
    val w = constraints.maxWidth
    val h = constraints.maxHeight
    val placeable = measurable.measure(Constraints.fixed(h, w))
    layout(w, h) {
        placeable.placeWithLayer((w - h) / 2, (h - w) / 2) { rotationZ = 90f }
    }
}

@Composable
private fun FullPadLayout(pad: PadController, haptics: Haptics, onClose: () -> Unit) {
    val lit by pad.pressed.collectAsStateWithLifecycle()
    BoxWithConstraints(Modifier.fillMaxSize().swallowTouches().padding(horizontal = 30.dp, vertical = 12.dp)) {
        val side = min(maxHeight - 60.dp, maxWidth * 0.36f)
        val sizes = PadSizes(
            key = min(side * 0.17f, 52.dp),
            stick = min(side * 0.5f, 140.dp),
            mid = 46.dp,
            shoulder = 46.dp,
        )
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Shoulder(PadButton.ZL, pad, haptics, lit, sizes, Modifier.width(86.dp))
                    Shoulder(PadButton.L, pad, haptics, lit, sizes, Modifier.width(86.dp))
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    val source = remember { MutableInteractionSource() }
                    Box(
                        Modifier
                            .size(44.dp)
                            .border(1.dp, Cards.Line, CircleShape)
                            .clickable(source, ripple(bounded = false), role = Role.Button, onClickLabel = "Close", onClick = onClose)
                            .semantics { contentDescription = "Close" },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Rounded.Close, contentDescription = null, tint = Cards.Muted) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Shoulder(PadButton.R, pad, haptics, lit, sizes, Modifier.width(86.dp))
                    Shoulder(PadButton.ZR, pad, haptics, lit, sizes, Modifier.width(86.dp))
                }
            }
            Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).fillMaxSize(), verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
                    Stick(true, pad, haptics, sizes.stick)
                    DPad(pad, haptics, lit, sizes)
                }
                MidKeys(pad, haptics, lit, sizes)
                Column(Modifier.weight(1f).fillMaxSize(), verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
                    FaceKeys(pad, haptics, lit, sizes)
                    Stick(false, pad, haptics, sizes.stick)
                }
            }
        }
    }
}

// ---- Typing

@Composable
private fun Typer(online: Boolean, send: (Command) -> Boolean, haptics: Haptics) {
    var text by rememberSaveable { mutableStateOf("") }
    val submit = {
        if (text.isNotEmpty() && send(Type(text))) {
            text = ""
            haptics.confirm()
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.weight(1f).testTag(RemoteTags.TYPE_FIELD),
            placeholder = { Text("Text to type", color = Cards.Muted) },
            singleLine = true,
            shape = Cards.FieldShape,
            textStyle = MaterialTheme.typography.bodyLarge,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { submit() }),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Cards.Panel,
                unfocusedContainerColor = Cards.Panel,
                disabledContainerColor = Cards.Panel,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
                cursorColor = Cards.Teal,
            ),
        )
        AccentButton("Send", onClick = submit, enabled = online && text.isNotEmpty())
    }
    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SoftButton(
            "Delete",
            onClick = { if (send(Key(42))) haptics.tick() },
            modifier = Modifier.weight(1f),
            enabled = online,
            leading = { Icon(Icons.AutoMirrored.Rounded.Backspace, contentDescription = null, modifier = Modifier.size(20.dp)) },
        )
        SoftButton(
            "Enter",
            onClick = { if (send(Key(40))) haptics.tick() },
            modifier = Modifier.weight(1f),
            enabled = online,
            leading = { Icon(Icons.AutoMirrored.Rounded.KeyboardReturn, contentDescription = null, modifier = Modifier.size(20.dp)) },
        )
    }
}

// ---- The Switch

@Composable
private fun SwitchPanel(online: Boolean, brightness: Int?, send: (Command) -> Boolean, onPower: (Int) -> Unit, onFind: () -> Unit) {
    var moving by remember { mutableStateOf<Int?>(null) }
    // What was set shows until the Switch answers with its brightness.
    var setTo by remember(brightness) { mutableStateOf<Int?>(null) }
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Brightness", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text((moving ?: setTo ?: brightness)?.let { "$it%" } ?: "–", style = MaterialTheme.typography.bodyMedium, color = Cards.Muted)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.BrightnessLow, contentDescription = null, tint = Cards.Muted, modifier = Modifier.size(20.dp))
            CardsSlider(
                // What was set until the Switch answers (no snap back); unknown (the Switch could not
                // read it): start in the middle, setting it still works.
                value = setTo ?: brightness ?: UnknownBrightness,
                range = BrightnessRange,
                onSet = {
                    moving = null
                    if (send(SysCmd(it))) setTo = it
                },
                onMove = { moving = it },
                modifier = Modifier.weight(1f).padding(horizontal = 6.dp).testTag(RemoteTags.BRIGHTNESS)
                    .semantics { contentDescription = "Brightness" },
                enabled = online,
            )
            Icon(Icons.Rounded.BrightnessHigh, contentDescription = null, tint = Cards.Muted, modifier = Modifier.size(20.dp))
        }
    }
    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // The page's order: Sleep, Restart, Power off; each asks first.
        for (p in listOf(1, 3, 2)) {
            SoftButton(powerLabel(p), onClick = { onPower(p) }, modifier = Modifier.weight(1f), enabled = online)
        }
    }
    AccentButton(
        "Find my Switch",
        onClick = onFind,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        enabled = online,
        leading = { Icon(Icons.Rounded.Vibration, contentDescription = null, modifier = Modifier.size(20.dp)) },
    )
}
