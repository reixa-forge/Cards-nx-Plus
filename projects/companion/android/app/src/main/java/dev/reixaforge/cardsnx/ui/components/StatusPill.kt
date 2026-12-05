package dev.reixaforge.cardsnx.ui.components

import dev.reixaforge.cardsnx.connection.usb.UsbLink
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.ui.theme.Cards

/**
 * What the status pill says for each link state. [usb]: the cable link's step, shown instead
 * while a cable is in but the Switch isn't online (to see where it stops).
 */
fun pillText(state: LinkState, usb: String? = null): String = if (usb != null && state !is LinkState.Online &&
    state != LinkState.NotPaired
) {
    "USB: $usb"
} else when (state) {
    LinkState.NotPaired -> "Not paired"
    LinkState.Connecting -> "Connecting…"
    is LinkState.Online -> if (state.ip == UsbLink.HOST) "Switch online by USB cable" else "Switch online"
    LinkState.Busy -> "Two phones are already connected"
    LinkState.WrongKey -> "This Switch was paired again — scan its QR code"
    LinkState.Offline -> "Can't find your Switch on this network"
}

private fun dotColor(state: LinkState): Color = when (state) {
    is LinkState.Online -> Cards.Green
    LinkState.Connecting -> Cards.Teal
    LinkState.Busy -> Cards.Amber
    LinkState.NotPaired -> Cards.Muted
    LinkState.WrongKey, LinkState.Offline -> Cards.Red
}

/** The pill text's style. */
@Composable
@ReadOnlyComposable
fun pillTextStyle(): TextStyle =
    MaterialTheme.typography.labelLarge.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize)

/** The most lines the pill's text takes. */
const val PILL_MAX_LINES = 2

/** The width the pill adds around its text: 12 dp padding each side, the 8 dp dot and an 8 dp gap. */
val PillChrome = 40.dp

/**
 * The connection pill: a coloured dot (glowing when online, breathing while connecting) and the text.
 * Text changes slide in place; the width eases to the new text. [onClick] makes it a button.
 */
@Composable
fun StatusPill(state: LinkState, modifier: Modifier = Modifier, usb: String? = null, onClick: (() -> Unit)? = null) {
    val dot by animateColorAsState(dotColor(state), tween(300), label = "dot")
    val online = state is LinkState.Online
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(Cards.Panel2)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .animateContentSize(tween(250))
            .padding(horizontal = 12.dp, vertical = 7.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("statusPill"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Dot(dot, glow = online, breathing = state == LinkState.Connecting)
        AnimatedContent(
            targetState = pillText(state, usb),
            transitionSpec = {
                (fadeIn(tween(220, delayMillis = 60)) + slideInVertically(tween(220)) { it / 2 }) togetherWith
                    (fadeOut(tween(120)) + slideOutVertically(tween(180)) { -it / 2 })
            },
            label = "pillText",
        ) { text ->
            Text(
                text,
                style = pillTextStyle(),
                color = if (online) Cards.Ink else Cards.Muted,
                maxLines = PILL_MAX_LINES,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}


/**
 * The pill's dot. Only while [breathing] does an infinite animation run (and redraw every frame);
 * otherwise the dot is static and the pill costs nothing between changes.
 */
@Composable
private fun Dot(color: Color, glow: Boolean, breathing: Boolean) {
    val breath: State<Float>? = if (breathing) {
        rememberInfiniteTransition(label = "pulse")
            .animateFloat(0.35f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "breath")
    } else {
        null
    }
    Box(
        Modifier
            .size(8.dp)
            .graphicsLayer { alpha = breath?.value ?: 1f }
            .drawBehind {
                if (glow) drawCircle(color.copy(alpha = 0.35f), radius = size.minDimension)
                drawCircle(color)
            },
    )
}
