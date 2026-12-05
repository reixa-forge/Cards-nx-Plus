package dev.reixaforge.cardsnx.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.reixaforge.cardsnx.ui.theme.Cards

/**
 * The card in focus: Halo gives it a teal ring and a soft teal glow, Paper a flat 2dp ink rule.
 * Reads [Cards.theme], so a modifier built during composition follows the look.
 */
fun Modifier.halo(shape: Shape, on: Boolean = true, glow: Dp = 18.dp): Modifier = when {
    !on -> this
    Cards.Glows -> this
        .shadow(glow, shape, clip = false, ambientColor = Cards.Ring, spotColor = Cards.Ring)
        .border(2.dp, Cards.Ring, shape)
    else -> this.border(2.dp, Cards.Ring, shape)
}

/**
 * A row of pill segments, one picked (Online's Friends / Games, its game filters). Each segment
 * is a tab for accessibility and carries [tag] of its option.
 */
@Composable
fun <T> Segmented(
    options: List<T>,
    current: T,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    tag: (T) -> String = { "" },
    onPick: (T) -> Unit,
) {
    val outer = RoundedCornerShape(22.dp)
    val inner = RoundedCornerShape(18.dp)
    Row(
        modifier
            .fillMaxWidth()
            .clip(outer)
            .background(Cards.Panel)
            .border(1.dp, Cards.Line, outer)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (o in options) {
            val on = o == current
            Box(
                Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(inner)
                    .background(if (on) Cards.Pill else Cards.Panel)
                    .semantics { selected = on }
                    .clickable(role = Role.Tab) { onPick(o) }
                    .testTag(tag(o)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label(o),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = if (on) Cards.OnPill else Cards.Muted,
                    maxLines = 1,
                )
            }
        }
    }
}
