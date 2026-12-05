package dev.reixaforge.cardsnx.ui

import androidx.compose.ui.graphics.Color
import dev.reixaforge.cardsnx.ui.theme.Cards
import dev.reixaforge.cardsnx.ui.theme.TextOnFills
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** WCAG 2 contrast of every text-on-fill pair in the theme (AA for normal text: at least 4.5:1). */
class ThemeContrastTest {
    private fun channel(c: Float): Double = if (c <= 0.03928f) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    private fun luminance(c: Color): Double = 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)

    private fun contrast(a: Color, b: Color): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private fun hex(c: Color) = "#%02X%02X%02X".format((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt())

    private fun assertAA(text: Color, fill: Color, what: String) {
        val ratio = contrast(text, fill)
        assertTrue("$what: ${hex(text)} on ${hex(fill)} is %.2f:1, needs 4.5:1".format(ratio), ratio >= 4.5)
    }

    @Test
    fun contrast_formula_matches_wcag() {
        assertEquals(21.0, contrast(Color.White, Color.Black), 0.01)
        assertEquals(1.0, contrast(Cards.Teal, Cards.Teal), 0.0001)
        // #767676 is the classic lightest grey that passes on white.
        assertEquals(4.54, contrast(Color(0xFF767676), Color.White), 0.01)
    }

    @Test
    fun text_on_accent_meets_wcag_aa() {
        for ((text, fill) in TextOnFills) assertAA(text, fill, "theme pair")
        // Along the accent gradient (drawn in sRGB), not only at its ends.
        for (i in 0..20) {
            val t = i / 20f
            val a = Cards.AccentStart
            val b = Cards.AccentEnd
            val mid = Color(a.red + (b.red - a.red) * t, a.green + (b.green - a.green) * t, a.blue + (b.blue - a.blue) * t)
            assertAA(Cards.OnAccent, mid, "accent gradient at $t")
        }
        // White text on the accent, as the user asked (not near-black).
        assertEquals(Color.White, Cards.OnAccent)
    }

    @Test
    fun pairs_are_the_ones_the_ui_draws() {
        assertEquals(
            setOf(
                Cards.OnAccent to Cards.AccentStart, // AccentButton, a held pad button (both gradient ends)
                Cards.OnAccent to Cards.AccentEnd,
                Cards.OnRed to Cards.Red, // the Album tab's count badge
                Cards.Ink to Cards.Panel2, // snackbars and dialogs
                Cards.OnMedal to Cards.Bronze, // an earned award's medal letter
                Cards.OnMedal to Cards.Silver,
                Cards.OnMedal to Cards.Gold,
                Cards.Muted to Cards.Panel2, // a medal still to earn
                Cards.Ink to Cards.Pill, // a picked segment or tab
            ),
            TextOnFills.toSet(),
        )
    }
}
