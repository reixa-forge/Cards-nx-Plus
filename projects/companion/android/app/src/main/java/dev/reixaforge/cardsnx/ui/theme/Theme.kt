package dev.reixaforge.cardsnx.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The app's two looks, picked in Settings › Look. */
enum class AppTheme(val label: String) {
    /** Night blue panels with a teal ring on the card in focus. */
    Halo("Halo"),

    /** Warm paper, ink outlines, a vermilion accent and cobalt for anything live. */
    Paper("Paper"),
}

/** Everything that differs between the looks. */
class Palette(
    val dark: Boolean,
    val night: Color,
    val panel: Color,
    val panel2: Color,
    val line: Color,
    val ink: Color,
    val muted: Color,
    val teal: Color,
    val violet: Color,
    val green: Color,
    val red: Color,
    val amber: Color,
    val pill: Color,
    val onPill: Color,
    val accentStart: Color,
    val accentEnd: Color,
    val onAccent: Color,
    val onRed: Color,
    /** The bottom bar's fill. */
    val bar: Color,
    /** A switch's off outline and a pressed control's flash. */
    val outline: Color,
    val shimmer: Color,
    /** A panel's edge: Halo's hairline, Paper's ink rule. */
    val edge: Color,
    val edgeWidth: Dp,
    /** Whether the card in focus glows (Halo) or only gets a heavier rule (Paper). */
    val glow: Boolean,
    /** The ring on the card in focus. */
    val ring: Color,
    card: Dp,
    tile: Dp,
    field: Dp,
) {
    val cardShape = RoundedCornerShape(card)
    val tileShape = RoundedCornerShape(tile)
    val fieldShape = RoundedCornerShape(field)
    val accent: Brush = Brush.horizontalGradient(listOf(accentStart, accentEnd))
    val glowBrush: Brush = Brush.horizontalGradient(listOf(violet, teal))
    val cardFill: Brush = Brush.verticalGradient(listOf(panel2, panel).let { if (dark) it else listOf(panel, panel) })
}

private val HaloLine = Color(0x14FFFFFF)

val HaloPalette = Palette(
    dark = true,
    night = Color(0xFF070B1D),
    panel = Color(0xFF10162F),
    panel2 = Color(0xFF161E3D),
    line = HaloLine,
    ink = Color(0xFFEEF0FB),
    muted = Color(0xFF9EA4C4),
    teal = Color(0xFF5CC8FF),
    violet = Color(0xFF7B8CFF),
    green = Color(0xFF4ADE80),
    red = Color(0xFFFF6B7A),
    amber = Color(0xFFFFD25C),
    pill = Color(0xFF1F2A55),
    onPill = Color(0xFFEEF0FB),
    accentStart = Color(0xFF4F46E5),
    accentEnd = Color(0xFF2563EB),
    onAccent = Color(0xFFFFFFFF),
    onRed = Color(0xFF070B1D),
    bar = Color(0xF00A0E22),
    outline = Color(0x33FFFFFF),
    shimmer = Color(0x0FFFFFFF),
    edge = HaloLine,
    edgeWidth = 1.dp,
    glow = true,
    ring = Color(0xFF5CC8FF),
    card = 26.dp,
    tile = 20.dp,
    field = 16.dp,
)

private val PaperInk = Color(0xFF16161A)

val PaperPalette = Palette(
    dark = false,
    night = Color(0xFFF4F1EA),
    panel = Color(0xFFFFFFFF),
    panel2 = Color(0xFFECE8DF),
    line = Color(0x1F16161A),
    ink = PaperInk,
    muted = Color(0xFF5E5B55),
    teal = Color(0xFF1F4FD8),
    violet = Color(0xFFB8391A),
    green = Color(0xFF1A6E36),
    red = Color(0xFFB8391A),
    amber = Color(0xFF8C5300),
    pill = PaperInk,
    onPill = Color(0xFFF4F1EA),
    accentStart = Color(0xFFB8391A),
    accentEnd = Color(0xFFB8391A),
    onAccent = Color(0xFFFFFFFF),
    onRed = Color(0xFFFFFFFF),
    bar = PaperInk,
    outline = Color(0x5916161A),
    shimmer = Color(0x0F16161A),
    edge = PaperInk,
    edgeWidth = 1.5.dp,
    glow = false,
    ring = PaperInk,
    card = 14.dp,
    tile = 10.dp,
    field = 12.dp,
)

fun AppTheme.palette(): Palette = when (this) {
    AppTheme.Halo -> HaloPalette
    AppTheme.Paper -> PaperPalette
}

/**
 * The current look's colours and shapes. [theme] is snapshot state, so every composable that
 * reads a colour here redraws when the look changes.
 */
object Cards {
    var theme by mutableStateOf(AppTheme.Halo)

    val p: Palette get() = theme.palette()

    val Night get() = p.night
    val Panel get() = p.panel
    val Panel2 get() = p.panel2
    val Line get() = p.line
    val Ink get() = p.ink
    val Muted get() = p.muted
    /** "Live" and links: Halo's teal, Paper's cobalt. */
    val Teal get() = p.teal
    val Violet get() = p.violet
    val Green get() = p.green
    val Red get() = p.red
    val Amber get() = p.amber
    /** A selected pill (the bottom bar's indicator, a picked segment). */
    val Pill get() = p.pill
    /** Text on [Pill]. */
    val OnPill get() = p.onPill
    val Bar get() = p.bar
    val Outline get() = p.outline
    val Shimmer get() = p.shimmer
    val Edge get() = p.edge
    val EdgeWidth get() = p.edgeWidth
    val Ring get() = p.ring
    val Glows get() = p.glow
    val Dark get() = p.dark
    /** The colour of a faint wash or rule over any fill: white on Halo, ink on Paper. */
    val Wash get() = if (p.dark) Color.White else p.ink

    /** Award medals (bronze, silver, gold) and their letter: the same in both looks. */
    val Bronze = Color(0xFFD08A52)
    val Silver = Color(0xFFC9D2E3)
    val Gold = Color(0xFFFFD25C)
    val OnMedal = Color(0xFF1A1306)

    /** The fills behind main buttons and a pressed pad button. */
    val AccentStart get() = p.accentStart
    val AccentEnd get() = p.accentEnd
    /** Text on [Accent], [AccentStart] and [AccentEnd]. */
    val OnAccent get() = p.onAccent
    /** Text on [Red] (as Material's onError). */
    val OnRed get() = p.onRed

    /** Fills that carry text. */
    val Accent get() = p.accent
    /** Only for fills without text: meters, the stick's knob. */
    val Glow get() = p.glowBrush
    val CardFill get() = p.cardFill

    val CardShape get() = p.cardShape
    val TileShape get() = p.tileShape
    val FieldShape get() = p.fieldShape
}

/**
 * Every text colour the UI draws on a coloured fill, as (text, fill), for [p]; each pair must
 * reach a WCAG AA contrast of at least 4.5:1 (checked by ThemeContrastTest for both looks). The
 * accent gradient runs between its two ends, so both ends are listed.
 */
internal fun textOnFills(p: Palette): List<Pair<Color, Color>> = listOf(
    // AccentButton and a held pad button.
    p.onAccent to p.accentStart,
    p.onAccent to p.accentEnd,
    // The Album tab's count badge.
    p.onRed to p.red,
    // Snackbars and dialogs.
    p.ink to p.panel2,
    // An earned award's medal letter (on the medal's darker end; the top is lighter still),
    // and a medal still to earn.
    Cards.OnMedal to Cards.Bronze,
    Cards.OnMedal to Cards.Silver,
    Cards.OnMedal to Cards.Gold,
    p.muted to p.panel2,
    // A selected segment or tab.
    p.onPill to p.pill,
)

internal val TextOnFills: List<Pair<Color, Color>> get() = textOnFills(Cards.p)

/** Text selection in fields: live-colour handles and highlight. */
internal fun selection(p: Palette) = TextSelectionColors(handleColor = p.teal, backgroundColor = p.teal.copy(alpha = 0.4f))

internal fun scheme(p: Palette): ColorScheme = if (p.dark) {
    darkColorScheme(
        primary = p.accentStart,
        onPrimary = p.onAccent,
        primaryContainer = p.panel2,
        onPrimaryContainer = p.ink,
        secondary = p.accentEnd,
        onSecondary = p.onAccent,
        secondaryContainer = p.pill,
        onSecondaryContainer = p.onPill,
        tertiary = p.green,
        background = p.night,
        onBackground = p.ink,
        surface = p.night,
        onSurface = p.ink,
        surfaceVariant = p.panel2,
        onSurfaceVariant = p.muted,
        surfaceContainerLowest = p.night,
        surfaceContainerLow = p.panel,
        surfaceContainer = p.panel,
        surfaceContainerHigh = p.panel2,
        surfaceContainerHighest = Color(0xFF1C2548),
        surfaceBright = Color(0xFF222B52),
        outline = p.outline,
        outlineVariant = p.line,
        error = p.red,
        onError = p.onRed,
        scrim = Color(0xFF04060F),
    )
} else {
    lightColorScheme(
        primary = p.accentStart,
        onPrimary = p.onAccent,
        primaryContainer = p.panel2,
        onPrimaryContainer = p.ink,
        secondary = p.teal,
        onSecondary = Color.White,
        secondaryContainer = p.pill,
        onSecondaryContainer = p.onPill,
        tertiary = p.green,
        background = p.night,
        onBackground = p.ink,
        surface = p.night,
        onSurface = p.ink,
        surfaceVariant = p.panel2,
        onSurfaceVariant = p.muted,
        surfaceContainerLowest = p.panel,
        surfaceContainerLow = p.panel,
        surfaceContainer = p.panel,
        surfaceContainerHigh = p.panel2,
        surfaceContainerHighest = Color(0xFFE3DED3),
        surfaceBright = p.panel,
        outline = p.outline,
        outlineVariant = p.line,
        error = p.red,
        onError = p.onRed,
        scrim = p.ink,
    )
}

private val HaloShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp),
)

private val PaperShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(12.dp),
    extraLarge = RoundedCornerShape(14.dp),
)

private val HaloScheme = scheme(HaloPalette)
private val PaperScheme = scheme(PaperPalette)
private val HaloSelection = selection(HaloPalette)
private val PaperSelection = selection(PaperPalette)

fun AppTheme.typography(): Typography = when (this) {
    AppTheme.Halo -> CardsTypography
    AppTheme.Paper -> PaperTypography
}

/** Material 3 in the current look's colours and type ([Cards.theme]). */
@Composable
fun CardsTheme(content: @Composable () -> Unit) {
    val theme = Cards.theme
    val paper = theme == AppTheme.Paper
    MaterialTheme(
        colorScheme = if (paper) PaperScheme else HaloScheme,
        typography = theme.typography(),
        shapes = if (paper) PaperShapes else HaloShapes,
    ) {
        // Text without its own colour uses LocalContentColor, which is black unless something
        // provides it (only Surface/Scaffold do, and the app draws its own backgrounds): the
        // look's ink here, so no plain label ever disappears into the background.
        CompositionLocalProvider(
            LocalContentColor provides Cards.Ink,
            LocalTextSelectionColors provides if (paper) PaperSelection else HaloSelection,
            content = content,
        )
    }
}
