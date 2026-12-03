package dev.reixaforge.cardsnx.ui

import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.ui.test.junit4.createComposeRule
import dev.reixaforge.cardsnx.ui.theme.Cards
import dev.reixaforge.cardsnx.ui.theme.CardsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CardsThemeTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun text_selection_is_teal() {
        // primary is the deep indigo, too dark for handles and highlight on the dark panels.
        var seen: TextSelectionColors? = null
        compose.setContent { CardsTheme { seen = LocalTextSelectionColors.current } }
        compose.waitForIdle()
        assertNotNull(seen)
        assertEquals(Cards.Teal, seen!!.handleColor)
        assertEquals(Cards.Teal.copy(alpha = 0.4f), seen!!.backgroundColor)
    }
}
