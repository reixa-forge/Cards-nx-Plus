package dev.reixaforge.cardsnx.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** The page's palette (`projects/companion/web/index.html`). */
object Cards {
    val Night = Color(0xFF070B1D)
    val Panel = Color(0xFF10162F)
    val Panel2 = Color(0xFF161E3D)
    val Line = Color(0x14FFFFFF)
    val Ink = Color(0xFFEEF0FB)
    val Muted = Color(0xFF9EA4C4)
    val Teal = Color(0xFF5CC8FF)
    val Violet = Color(0xFF7B8CFF)
    val Green = Color(0xFF4ADE80)
    val Red = Color(0xFFFF6B7A)
    val Amber = Color(0xFFFFD25C)
    /** Text on the teal/violet gradient. */
    val OnAccent = Color(0xFF050816)

    val Accent = Brush.horizontalGradient(listOf(Violet, Teal))
    val CardFill = Brush.verticalGradient(listOf(Panel2, Panel))

    val CardShape = RoundedCornerShape(26.dp)
    val TileShape = RoundedCornerShape(20.dp)
    val FieldShape = RoundedCornerShape(16.dp)
}

private val Scheme = darkColorScheme(
    primary = Cards.Teal,
    onPrimary = Cards.OnAccent,
    primaryContainer = Cards.Panel2,
    onPrimaryContainer = Cards.Ink,
    secondary = Cards.Violet,
    onSecondary = Cards.OnAccent,
    secondaryContainer = Color(0xFF1F2A55),
    onSecondaryContainer = Cards.Ink,
    tertiary = Cards.Green,
    background = Cards.Night,
    onBackground = Cards.Ink,
    surface = Cards.Night,
    onSurface = Cards.Ink,
    surfaceVariant = Cards.Panel2,
    onSurfaceVariant = Cards.Muted,
    surfaceContainerLowest = Cards.Night,
    surfaceContainerLow = Cards.Panel,
    surfaceContainer = Cards.Panel,
    surfaceContainerHigh = Cards.Panel2,
    surfaceContainerHighest = Color(0xFF1C2548),
    surfaceBright = Color(0xFF222B52),
    outline = Color(0x33FFFFFF),
    outlineVariant = Cards.Line,
    error = Cards.Red,
    onError = Cards.OnAccent,
    scrim = Color(0xFF04060F),
)

private val CardsShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp),
)

/** Material 3, dark only, in the page's colours with Lexend. */
@Composable
fun CardsTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, typography = CardsTypography, shapes = CardsShapes, content = content)
}
