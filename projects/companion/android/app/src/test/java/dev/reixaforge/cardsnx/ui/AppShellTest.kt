package dev.reixaforge.cardsnx.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import dev.reixaforge.cardsnx.connection.LinkState
import org.junit.Assert.assertEquals
import dev.reixaforge.cardsnx.ui.components.pillText
import dev.reixaforge.cardsnx.ui.pairing.PairingTags
import dev.reixaforge.cardsnx.ui.theme.CardsTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class AppShellTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun repair_overlay_closes_when_the_link_comes_online() {
        var open by mutableStateOf(true)
        var link by mutableStateOf<LinkState>(LinkState.WrongKey)
        compose.setContent {
            CardsTheme {
                RepairOverlay(open = open, link = link, onClose = { open = false }, onPaired = {}, canScan = false)
            }
        }
        compose.onNodeWithTag(PairingTags.FIELD).assertIsDisplayed()

        // Still not online: the overlay stays.
        link = LinkState.Connecting
        compose.waitForIdle()
        assertTrue(open)
        compose.onNodeWithTag(PairingTags.FIELD).assertIsDisplayed()

        link = LinkState.Online("192.168.1.37")
        compose.waitForIdle()
        assertFalse(open)
        compose.onNodeWithTag(PairingTags.FIELD).assertDoesNotExist()
    }

    @Test
    fun header_is_one_row_on_a_360dp_phone() {
        compose.setContent { CardsTheme { Header(title = "Home", link = LinkState.Connecting, onRepair = {}) } }
        val title = compose.onNodeWithText("Home").getUnclippedBoundsInRoot()
        val pill = compose.onNodeWithText(pillText(LinkState.Connecting)).getUnclippedBoundsInRoot()
        // Side by side: the pill starts right of the title and the two share their rows.
        assertTrue("pill $pill vs title $title", pill.left >= title.right)
        assertTrue("pill $pill vs title $title", pill.top < title.bottom && title.top < pill.bottom)
    }

    /** Native graphics: real font metrics (the legacy mode measures every character as 1 px). */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun header_keeps_the_longest_pill_text_whole_on_a_360dp_phone() {
        val longest = listOf(LinkState.NotPaired, LinkState.Connecting, LinkState.Online("1.2.3.4"), LinkState.Busy, LinkState.WrongKey, LinkState.Offline)
            .maxBy { pillText(it).length }
        val text = pillText(longest)
        compose.setContent { CardsTheme { Header(title = "Settings", link = longest, onRepair = {}) } }
        compose.waitForIdle()

        val layouts = mutableListOf<TextLayoutResult>()
        val node = compose.onNodeWithText(text).fetchSemanticsNode()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        val layout = layouts.single()
        // Two lines at most, nothing cut off or ellipsized.
        assertTrue("${layout.lineCount} lines", layout.lineCount <= 2)
        val why = "lines=${layout.lineCount} size=${layout.size} " +
            "constraints=${layout.layoutInput.constraints} oW=${layout.didOverflowWidth} oH=${layout.didOverflowHeight} " +
            "pill=${compose.onNodeWithText(text).getUnclippedBoundsInRoot()} " +
            "title=${compose.onNodeWithText("Settings").getUnclippedBoundsInRoot()} " +
            "ends=${(0 until layout.lineCount).map { layout.getLineEnd(it) }} len=${text.length}"
        assertFalse("overflow: $why", layout.hasVisualOverflow)
        for (line in 0 until layout.lineCount) assertFalse("line $line ellipsized", layout.isLineEllipsized(line))
        assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1))
        // Lines break between words, never inside one.
        for (line in 0 until layout.lineCount - 1) {
            val end = layout.getLineEnd(line)
            assertTrue("line $line breaks inside a word at $end: $text", text[end - 1].isWhitespace() || text[end].isWhitespace())
        }

        // The title stays on screen and is not squeezed away; the pill is beside it or under it.
        val title = compose.onNodeWithText("Settings").getUnclippedBoundsInRoot()
        val pill = compose.onNodeWithText(text).getUnclippedBoundsInRoot()
        assertTrue("title $title", title.left >= 0.dp && title.right <= 360.dp)
        assertTrue("title $title", title.right - title.left >= 60.dp)
        assertTrue("pill $pill vs title $title", title.right <= pill.left || title.bottom <= pill.top)
        assertTrue("pill $pill", pill.left >= 0.dp && pill.right <= 360.dp)
    }
}
