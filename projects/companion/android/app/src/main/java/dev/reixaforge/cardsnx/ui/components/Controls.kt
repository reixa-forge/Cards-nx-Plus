package dev.reixaforge.cardsnx.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.reixaforge.cardsnx.ui.theme.Cards
import kotlinx.coroutines.delay

/**
 * A slider in the app's look (teal track, white thumb: no text on it) for a whole-number setting.
 * While the finger is on it, it shows where the finger is; [onSet] gets the value once, when the
 * finger lifts (as the page's `onchange`), rounded and kept in [range]. Then it keeps showing what
 * was set until [value] changes (the Switch's answer) or for 5 s; otherwise it shows [value].
 */
@Composable
fun CardsSlider(
    value: Int?,
    range: IntRange,
    onSet: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onMove: (Int) -> Unit = {},
) {
    var drag by remember { mutableStateOf<Float?>(null) }
    var held by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(value) { held = null }
    LaunchedEffect(held) {
        if (held != null) {
            delay(5_000)
            held = null
        }
    }
    val shown = drag ?: (held ?: value ?: range.first).toFloat()
    Slider(
        value = shown.coerceIn(range.first.toFloat(), range.last.toFloat()),
        onValueChange = {
            drag = it
            onMove(sliderInt(range, it))
        },
        onValueChangeFinished = {
            drag?.let {
                val v = sliderInt(range, it)
                held = v
                onSet(v)
            }
            drag = null
        },
        modifier = modifier,
        enabled = enabled,
        valueRange = range.first.toFloat()..range.last.toFloat(),
        colors = SliderDefaults.colors(
            thumbColor = if (Cards.Dark) Color.White else Cards.Ink,
            activeTrackColor = Cards.Teal,
            inactiveTrackColor = Cards.Panel2,
            disabledThumbColor = Cards.Muted,
            disabledActiveTrackColor = Cards.Muted.copy(alpha = 0.4f),
            disabledInactiveTrackColor = Cards.Panel2,
        ),
    )
}

/** A slider position as the whole number the Switch takes: rounded, kept in [range] (NaN: its start). */
fun sliderInt(range: IntRange, v: Float): Int =
    if (v.isNaN()) range.first else Math.round(v).coerceIn(range.first, range.last)

/** Switches: a teal track and a white thumb when on (no text on either). */
@Composable
fun cardsSwitchColors(): SwitchColors = SwitchDefaults.colors(
    checkedThumbColor = Color.White,
    checkedTrackColor = Cards.Teal,
    checkedBorderColor = Cards.Teal,
    uncheckedThumbColor = Cards.Muted,
    uncheckedTrackColor = Cards.Panel2,
    uncheckedBorderColor = Cards.Outline,
)

/**
 * A soft white wash over the whole of [shape] while [source] is pressed, drawn over the content, so a
 * row drawn (not clipped) in a rounded shape lights up in that shape (use it with `indication = null`).
 */
@Composable
fun Modifier.pressedOverlay(source: MutableInteractionSource, shape: Shape): Modifier {
    val pressed by source.collectIsPressedAsState()
    val a by animateFloatAsState(if (pressed) 0.06f else 0f, tween(if (pressed) 60 else 220), label = "pressed")
    val wash = Cards.Wash
    return drawWithContent {
        drawContent()
        if (a > 0f) drawOutline(shape.createOutline(size, layoutDirection, this), wash.copy(alpha = a))
    }
}

/** [GroupRow]'s look for content that stacks (a label over a slider). */
@Composable
fun GroupBox(
    first: Boolean,
    last: Boolean,
    modifier: Modifier = Modifier,
    dividerStart: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .background(Cards.Panel, groupShape(first, last))
            .drawBehind {
                if (!first) drawLine(Cards.Line, Offset(dividerStart.toPx(), 0f), Offset(size.width, 0f), 1.dp.toPx())
            }
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
        content = content,
    )
}
