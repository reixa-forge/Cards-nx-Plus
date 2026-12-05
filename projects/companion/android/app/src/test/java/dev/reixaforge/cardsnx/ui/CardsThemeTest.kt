package dev.reixaforge.cardsnx.ui

import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.window.Dialog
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

    @Test
    fun plain_text_is_light_ink_not_black() {
        // (user report: page titles, homebrew names, play time, charging, the game playing were dark)
        var seen: Color? = null
        var inDialog: Color? = null
        compose.setContent {
            CardsTheme {
                seen = LocalContentColor.current
                Text("label")
                Dialog(onDismissRequest = {}) { inDialog = LocalContentColor.current }
            }
        }
        compose.waitForIdle()
        assertEquals(Cards.Ink, seen)
        assertEquals(Cards.Ink, inDialog)
    }
}
