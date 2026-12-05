package dev.reixaforge.cardsnx.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.reixaforge.cardsnx.ui.theme.Cards

/** The page's `.card`: a soft vertical gradient, a hairline border, 26 dp corners. */
@Composable
fun Panel(modifier: Modifier = Modifier, padding: Int = 18, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .clip(Cards.CardShape)
            .background(Cards.CardFill)
            .border(Cards.EdgeWidth, Cards.Edge, Cards.CardShape)
            .padding(padding.dp),
        content = content,
    )
}

/** Shrinks a little while pressed, springing back: the feel of a physical button. */
@Composable
fun Modifier.pressScale(source: MutableInteractionSource, pressed: Float = 0.96f): Modifier {
    val isPressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (isPressed) pressed else 1f, spring(dampingRatio = 0.6f, stiffness = 900f), label = "press")
    return graphicsLayer { scaleX = s; scaleY = s }
}

/** Main action (the page's `.btn.main`): white text on the deep-blue accent. */
@Composable
fun AccentButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier
            .pressScale(source)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(Cards.FieldShape)
            .background(Cards.Accent)
            .clickable(source, ripple(), enabled = enabled, role = Role.Button, onClick = onClick)
            .defaultMinSize(minHeight = 52.dp)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides Cards.OnAccent) {
            leading?.invoke()
            Text(text, style = MaterialTheme.typography.labelLarge, color = Cards.OnAccent, textAlign = TextAlign.Center)
        }
    }
}

/** Secondary action: panel-2 with a hairline (the page's `.btn`). */
@Composable
fun SoftButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leading: (@Composable RowScope.() -> Unit)? = null,
) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier
            .pressScale(source)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(Cards.FieldShape)
            .background(Cards.Panel2)
            .border(1.dp, Cards.Line, Cards.FieldShape)
            .clickable(source, ripple(), enabled = enabled, role = Role.Button, onClick = onClick)
            .defaultMinSize(minHeight = 52.dp)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides Cards.Ink) {
            leading?.invoke(this)
            Text(text, style = MaterialTheme.typography.labelLarge, color = Cards.Ink, textAlign = TextAlign.Center)
        }
    }
}

/** A section heading with an optional muted count after it (the page's `h2 small`). */
@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier, count: String = "") {
    Row(modifier.padding(start = 2.dp, top = 22.dp, bottom = 12.dp), verticalAlignment = Alignment.Bottom) {
        Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = MaterialTheme.typography.titleLarge.fontWeight))
        if (count.isNotEmpty()) {
            Text(
                count,
                Modifier.padding(start = 8.dp, bottom = 1.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = Cards.Muted,
            )
        }
    }
}

/** The page's `.label`: small teal caps. */
@Composable
fun Eyebrow(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        modifier,
        style = MaterialTheme.typography.labelMedium,
        color = Cards.Teal,
    )
}

/** A thin rounded progress bar in the violet→teal glow (no text on it); it eases to new values. */
@Composable
fun Meter(fraction: Float, modifier: Modifier = Modifier) {
    val f by animateFloatAsState(fraction.coerceIn(0f, 1f), spring(stiffness = 120f), label = "meter")
    val shape = RoundedCornerShape(3.dp)
    Box(modifier.clip(shape).background(Cards.Panel2)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(f).clip(shape).background(Cards.Glow))
    }
}
