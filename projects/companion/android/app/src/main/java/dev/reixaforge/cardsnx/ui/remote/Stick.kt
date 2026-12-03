package dev.reixaforge.cardsnx.ui.remote

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.reixaforge.cardsnx.ui.components.Haptics
import dev.reixaforge.cardsnx.ui.theme.Cards
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** How far the knob travels, as a share of the stick's radius (the page's 0.55). */
private const val KNOB_TRAVEL = 0.55f

/** Where a touch at [p] in a stick of [sizePx] points: −1..1 each way, kept in the circle, y down. */
internal fun stickPoint(p: Offset, sizePx: Float): Offset {
    val r = sizePx / 2f
    if (r <= 0f) return Offset.Zero
    var dx = (p.x - r) / r
    var dy = (p.y - r) / r
    val d = hypot(dx, dy)
    if (d > 1f) {
        dx /= d
        dy /= d
    }
    return Offset(dx, dy)
}

/**
 * A thumbstick (the page's `.stick`): touch anywhere in it and drag; the knob follows the finger
 * (springing back when let go) and the [pad] gets the position with y up. A light tick on touch.
 * Each stick follows its own finger, so both can be held at once and with the buttons.
 */
@Composable
fun Stick(
    left: Boolean,
    pad: PadController,
    haptics: Haptics,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val knob = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val scope = rememberCoroutineScope()
    val knobSize = size * 0.46f
    Box(
        modifier
            .size(size)
            .testTag(if (left) RemoteTags.STICK_LEFT else RemoteTags.STICK_RIGHT)
            .semantics { contentDescription = if (left) "Left stick" else "Right stick" }
            .drawBehind {
                val r = this.size.minDimension / 2f
                drawCircle(Cards.Panel2, r)
                drawCircle(Cards.Line, r - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
                // The knob's reach, faintly.
                drawCircle(Color.White.copy(alpha = 0.04f), r * KNOB_TRAVEL, style = Stroke(1.dp.toPx()))
            }
            .pointerInput(left, pad) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    haptics.tick()
                    fun move(at: Offset) {
                        val p = stickPoint(at, this.size.width.toFloat())
                        scope.launch { knob.snapTo(p) }
                        pad.stick(left, p.x, -p.y)
                    }
                    move(down.position)
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            event.changes.forEach { it.consume() }
                            if (!change.pressed) break
                            move(change.position)
                        }
                    } finally {
                        pad.stick(left, 0f, 0f)
                        scope.launch { knob.animateTo(Offset.Zero, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium)) }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .offset {
                    val travel = size.toPx() / 2f * KNOB_TRAVEL
                    IntOffset((knob.value.x * travel).roundToInt(), (knob.value.y * travel).roundToInt())
                }
                .size(knobSize)
                .graphicsLayer { shadowElevation = 6.dp.toPx(); shape = CircleShape; clip = false }
                .background(Cards.Glow, CircleShape),
        )
    }
}
