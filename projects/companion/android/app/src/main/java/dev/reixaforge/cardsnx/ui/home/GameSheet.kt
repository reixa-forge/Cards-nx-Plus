package dev.reixaforge.cardsnx.ui.home

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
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
) {
    // The game stays on screen while the sheet leaves.
    var last by remember { mutableStateOf(game) }
    if (game != null) last = game
    val open = game != null

    val density = LocalDensity.current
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
        AnimatedVisibility(open, enter = fadeIn(tween(220)), exit = fadeOut(tween(200))) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0x99040610))
                    .pointerInput(Unit) { detectTapGestures { onDismiss() } }
                    .semantics { contentDescription = "Close"; onClick { onDismiss(); true } },
            )
        }
        AnimatedVisibility(
            open,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(spring(dampingRatio = 0.85f, stiffness = 500f)) { it } + fadeIn(tween(120)),
            exit = slideOutVertically(tween(220)) { it } + fadeOut(tween(220, delayMillis = 60)),
        ) {
            val g = last ?: return@AnimatedVisibility
            val dismissPx = with(density) { 120.dp.toPx() }
            Column(
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        translationY = drag + back * 48.dp.toPx()
                        val s = 1f - back * 0.06f
                        scaleX = s
                        scaleY = s
                        transformOrigin = TransformOrigin(0.5f, 1f)
                    }
                    .clip(SheetShape)
                    .background(Cards.Panel)
                    .border(1.dp, Cards.Line, SheetShape)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .draggable(
                        rememberDraggableState { d -> drag = (drag + d).coerceAtLeast(0f) },
                        Orientation.Vertical,
                        onDragStopped = { v ->
                            if (drag > dismissPx || v > 2000f) {
                                onDismiss()
                            } else {
                                animate(drag, 0f, animationSpec = spring(stiffness = 600f)) { value, _ -> drag = value }
                            }
                        },
                    )
                    .padding(start = 18.dp, end = 18.dp, top = 10.dp)
                    .padding(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 18.dp)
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
                            .sharedElement(rememberSharedContentState(iconKey(g.tid)), this@AnimatedVisibility)
                            .size(72.dp),
                        letterSize = 26.sp,
                    )
                    Column(Modifier.weight(1f)) {
                        Text(g.name, style = MaterialTheme.typography.titleLarge, maxLines = 3)
                        Text(note(g), style = MaterialTheme.typography.bodyMedium, color = Cards.Muted, modifier = Modifier.padding(top = 2.dp))
                    }
                }
                AccentButton(
                    "Play on Switch",
                    onClick = { onPlay(g) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = canPlay(g),
                    leading = { Icon(Icons.Rounded.PlayArrow, contentDescription = null) },
                )
                SoftButton("Cancel", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}
