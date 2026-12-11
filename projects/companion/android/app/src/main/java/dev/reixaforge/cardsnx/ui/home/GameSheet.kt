package dev.reixaforge.cardsnx.ui.home

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.reixaforge.cardsnx.protocol.Game
import dev.reixaforge.cardsnx.ui.components.AccentButton
import dev.reixaforge.cardsnx.ui.components.GameIcon
import dev.reixaforge.cardsnx.ui.components.SoftButton
import dev.reixaforge.cardsnx.ui.theme.Cards
import kotlin.coroutines.cancellation.CancellationException

/** The shared-element key of a game's icon (grid tile ↔ sheet). */
internal fun iconKey(tid: String) = "icon-$tid"

private val SheetShape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)

/**
 * A game's sheet, over the Home grid: its icon flies in from the tile (shared element), then Play on
 * Switch / Cancel. Dismissed by the scrim, Cancel, dragging it down or (predictive) back.
 * [note] says what Play will do; [canPlay] is false while offline or when the game already runs.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun SharedTransitionScope.GameSheet(
    game: Game?,
    note: (Game) -> String,
    canPlay: (Game) -> Boolean,
    onPlay: (Game) -> Unit,
    onDismiss: () -> Unit,
    scope: BoxScope,
    /** Rename on the Switch (the new name, "" for its own); null: no such button. */
    onRename: ((Game, String) -> Unit)? = null,
) {
    // The game stays on screen while the sheet leaves.
    var last by remember { mutableStateOf(game) }
    if (game != null) last = game
    val open = game != null

    var drag by remember { mutableFloatStateOf(0f) }
    var back by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(open) {
        if (open) {
            drag = 0f
            back = 0f
        }
    }

    PredictiveBackHandler(enabled = open) { progress ->
        try {
            progress.collect { back = it.progress }
            onDismiss()
        } catch (e: CancellationException) {
            back = 0f
            throw e
        }
    }

    with(scope) {
        // One layer: the scrim holds the sheet, so a tap reaches the sheet's buttons first and only
        // a tap that nothing on the sheet takes closes it.
        AnimatedVisibility(open, enter = fadeIn(tween(220)), exit = fadeOut(tween(220, delayMillis = 60))) {
            val visibility = this
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0x99040610))
                    .pointerInput(Unit) { detectTapGestures { onDismiss() } }
                    .semantics { onClick(label = "Close") { onDismiss(); true } },
                contentAlignment = Alignment.BottomCenter,
            ) {
                last?.let { g -> SheetBody(g, visibility, note, canPlay, onPlay, onDismiss, drag, back, onRename) { drag = it } }
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun SharedTransitionScope.SheetBody(
    g: Game,
    visibility: AnimatedVisibilityScope,
    note: (Game) -> String,
    canPlay: (Game) -> Boolean,
    onPlay: (Game) -> Unit,
    onDismiss: () -> Unit,
    drag: Float,
    back: Float,
    onRename: ((Game, String) -> Unit)?,
    onDrag: (Float) -> Unit,
) {
    val density = LocalDensity.current
    val dragNow by rememberUpdatedState(drag)
    with(visibility) {
        val dismissPx = with(density) { 120.dp.toPx() }
        Column(
            Modifier
                .animateEnterExit(
                    enter = slideInVertically(spring(dampingRatio = 0.85f, stiffness = 500f)) { it },
                    exit = slideOutVertically(tween(220)) { it },
                )
                .fillMaxWidth()
                .graphicsLayer {
                    translationY = drag + back * 48.dp.toPx()
                    val s = 1f - back * 0.06f
                    scaleX = s
                    scaleY = s
                    transformOrigin = TransformOrigin(0.5f, 1f)
                }
                // Shape drawn, not clipped: nothing on the sheet reaches its corners, and an
                // uneven-corner clip would make hit testing go through a Path for every tap.
                .background(Cards.Panel, SheetShape)
                .border(1.dp, Cards.Line, SheetShape)
                .pointerInput(Unit) { detectTapGestures { } }
                .draggable(
                    rememberDraggableState { d -> onDrag((dragNow + d).coerceAtLeast(0f)) },
                    Orientation.Vertical,
                    onDragStopped = { v ->
                        if (dragNow > dismissPx || v > 2000f) {
                            onDismiss()
                        } else {
                            animate(dragNow, 0f, animationSpec = spring(stiffness = 600f)) { value, _ -> onDrag(value) }
                        }
                    },
                )
                .padding(start = 18.dp, end = 18.dp, top = 10.dp)
                .padding(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 18.dp)
                .imePadding()
                .testTag("gameSheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Cards.Muted.copy(alpha = 0.35f)),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                GameIcon(
                    g.tid,
                    g.name,
                    Modifier
                        .sharedElement(rememberSharedContentState(iconKey(g.tid)), visibility)
                        .size(72.dp),
                    letterSize = 26.sp,
                )
                Column(Modifier.weight(1f)) {
                    Text(g.name, style = MaterialTheme.typography.titleLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    if (g.own.isNotEmpty()) {
                        Text(g.own, style = MaterialTheme.typography.bodyMedium, color = Cards.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(note(g), style = MaterialTheme.typography.bodyMedium, color = Cards.Muted, modifier = Modifier.padding(top = 2.dp))
                }
            }
            // Rename happens here in the sheet (no dialog over it): the name, then Cancel / Rename.
            var editing by remember(g.tid) { mutableStateOf(false) }
            var text by remember(g.tid) { mutableStateOf(g.name) }
            if (editing && onRename != null) {
                val own = g.own.ifEmpty { g.name }
                val name = text.trim()
                val changed = name != g.name
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(64) },
                    singleLine = true,
                    supportingText = { Text("Leave it empty for its own name ($own).") },
                    modifier = Modifier.fillMaxWidth().testTag(ArrangeTags.NAME),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SoftButton("Cancel", onClick = {
                        editing = false
                        text = g.name
                    }, modifier = Modifier.weight(1f))
                    AccentButton(
                        "Rename",
                        onClick = { onRename(g, if (name == own) "" else name) },
                        modifier = Modifier.weight(1f).testTag(ArrangeTags.RENAME),
                        enabled = changed,
                    )
                }
            } else {
                AccentButton(
                    "Play on Switch",
                    onClick = { onPlay(g) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = canPlay(g),
                    leading = { Icon(Icons.Rounded.PlayArrow, contentDescription = null) },
                )
                if (onRename != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SoftButton("Rename", onClick = { editing = true }, modifier = Modifier.weight(1f).testTag("gameRename"))
                        SoftButton("Cancel", onClick = onDismiss, modifier = Modifier.weight(1f))
                    }
                } else {
                    SoftButton("Cancel", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}
