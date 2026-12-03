package dev.reixaforge.cardsnx.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.protocol.Friend
import dev.reixaforge.cardsnx.protocol.PlayedGame
import dev.reixaforge.cardsnx.protocol.Profile
import dev.reixaforge.cardsnx.ui.me.MeScreen
import dev.reixaforge.cardsnx.ui.me.sortFriends
import dev.reixaforge.cardsnx.ui.theme.CardsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class MeScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun friend_code_format_matches_page() {
        // The page: 12 digits (anything else in between dropped) → SW-xxxx-xxxx-xxxx; otherwise as it came.
        assertEquals("SW-1234-5678-9012", friendCode("123456789012"))
        assertEquals("SW-1234-5678-9012", friendCode("SW-1234-5678-9012"))
        assertEquals("SW-0123-4567-8901", friendCode(" 0123 4567 8901 "))
        assertEquals("12345", friendCode("12345"))
        assertEquals("SW-1234", friendCode("SW-1234"))
        assertEquals("", friendCode(""))
        assertEquals("", friendCode(null))

        val profile = Profile("Ana", "012345678901", 754, 12, listOf(PlayedGame("0100F2C0115B6000", "Zelda", 600, 0)))
        compose.setContent { CardsTheme { MeScreen(LinkState.Online("192.168.1.37"), profile, emptyList(), emptyMap()) } }
        compose.onNodeWithText("SW-0123-4567-8901").assertIsDisplayed()
        // Total time as the page writes it: 754 min → "12 h" (minutes only under 10 h).
        compose.onNodeWithText("12 h").assertIsDisplayed()
        compose.onNodeWithText("Zelda").assertIsDisplayed()
    }

    @Test
    fun friends_sorted_online_favourites_name() {
        val friends = listOf(
            Friend("1", "Bob", 0, 0, false),
            Friend("2", "Zed", 0, 0, true),
            Friend("3", "dan", 2, 0, false),
            Friend("4", "Amy", 1, 0, false),
            Friend("5", "Cat", 1, 0, true),
            Friend("6", "Eve", 0, 0, false),
        )
        // As the page: online first (playing counts), then favourites, then by name.
        assertEquals(listOf("Cat", "Amy", "dan", "Zed", "Bob", "Eve"), sortFriends(friends).map { it.name })

        compose.setContent { CardsTheme { MeScreen(LinkState.Offline, null, friends, emptyMap()) } }
        val tops = listOf("Cat", "Amy", "dan", "Zed", "Bob", "Eve").map { name ->
            compose.onNodeWithText(name, substring = true).assertIsDisplayed().getBoundsInRoot().top
        }
        assertTrue("rows in order: $tops", tops.zipWithNext().all { (a, b) -> a < b })
        compose.onNodeWithText("3 online").assertIsDisplayed()
        // The favourite's star is its own text, beside the (ellipsized) name.
        compose.onNodeWithText("Cat").assertIsDisplayed()
        assertEquals(2, compose.onAllNodesWithText(" ★").fetchSemanticsNodes().size)
    }
}
