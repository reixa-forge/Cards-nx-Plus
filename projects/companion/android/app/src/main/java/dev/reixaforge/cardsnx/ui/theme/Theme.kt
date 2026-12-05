package dev.reixaforge.cardsnx.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
    /** A selected pill (the bottom bar's indicator, a picked segment): Halo's deep blue. */
    val Pill = Color(0xFF1F2A55)

    /** Award medals (bronze, silver, gold) and their letter. */
    val Bronze = Color(0xFFD08A52)
    val Silver = Color(0xFFC9D2E3)
    val Gold = Color(0xFFFFD25C)
    val OnMedal = Color(0xFF1A1306)

    /** The deep blues behind text: main buttons, a pressed pad button (white text, WCAG AA on both). */
    val AccentStart = Color(0xFF4F46E5)
    val AccentEnd = Color(0xFF2563EB)
    /** Text on [Accent], [AccentStart] and [AccentEnd]. */
    val OnAccent = Color(0xFFFFFFFF)
    /** Text on [Red] (as Material's onError). */
    val OnRed = Color(0xFF070B1D)

    /** Fills that carry text (indigo → blue). */
    val Accent = Brush.horizontalGradient(listOf(AccentStart, AccentEnd))
    /** The page's violet → teal, only for fills without text: meters, the stick's knob. */
    val Glow = Brush.horizontalGradient(listOf(Violet, Teal))
    val CardFill = Brush.verticalGradient(listOf(Panel2, Panel))

    val CardShape = RoundedCornerShape(26.dp)
    val TileShape = RoundedCornerShape(20.dp)
    val FieldShape = RoundedCornerShape(16.dp)
}

/**
 * Every text colour the UI draws on a coloured fill, as (text, fill); each pair must reach a
 * WCAG AA contrast of at least 4.5:1 (checked by ThemeContrastTest). The [Cards.Accent] gradient
 * runs between its two ends, so both ends are listed (the test also checks the stops in between).
 */
internal val TextOnFills: List<Pair<Color, Color>> = listOf(
    // AccentButton and a held pad button.
    Cards.OnAccent to Cards.AccentStart,
    Cards.OnAccent to Cards.AccentEnd,
    // The Album tab's count badge.
    Cards.OnRed to Cards.Red,
    // Snackbars and dialogs.
    Cards.Ink to Cards.Panel2,
    // An earned award's medal letter (on the medal's darker end; the top is lighter still),
    // and a medal still to earn.
    Cards.OnMedal to Cards.Bronze,
    Cards.OnMedal to Cards.Silver,
    Cards.OnMedal to Cards.Gold,
    Cards.Muted to Cards.Panel2,
    // A selected segment or tab.
    Cards.Ink to Cards.Pill,
)

/** Text selection in fields: teal handles and highlight (primary, the deep indigo, is too dark here). */
internal val CardsSelection = TextSelectionColors(handleColor = Cards.Teal, backgroundColor = Cards.Teal.copy(alpha = 0.4f))

internal val Scheme = darkColorScheme(
    primary = Cards.AccentStart,
    onPrimary = Cards.OnAccent,
    primaryContainer = Cards.Panel2,
    onPrimaryContainer = Cards.Ink,
    secondary = Cards.AccentEnd,
    onSecondary = Cards.OnAccent,
    secondaryContainer = Cards.Pill,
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
    onError = Cards.OnRed,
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
    MaterialTheme(colorScheme = Scheme, typography = CardsTypography, shapes = CardsShapes) {
        // Text without its own colour uses LocalContentColor, which is black unless something
        // provides it (only Surface/Scaffold do, and the app draws its own backgrounds): light ink
        // here, so no plain label is ever dark on the night background.
        CompositionLocalProvider(
            LocalContentColor provides Cards.Ink,
            LocalTextSelectionColors provides CardsSelection,
            content = content,
        )
    }
}
