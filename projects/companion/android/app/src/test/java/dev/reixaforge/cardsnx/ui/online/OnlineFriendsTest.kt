package dev.reixaforge.cardsnx.ui.online

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import dev.reixaforge.cardsnx.data.NextendoGame
import dev.reixaforge.cardsnx.data.NextendoStatus
import dev.reixaforge.cardsnx.data.OnlineState
import dev.reixaforge.cardsnx.protocol.Command
import dev.reixaforge.cardsnx.protocol.Friend
import dev.reixaforge.cardsnx.protocol.Game
import dev.reixaforge.cardsnx.protocol.Launch
import dev.reixaforge.cardsnx.ui.friends.sortFriends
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
class OnlineFriendsTest {
    @get:Rule val compose = createComposeRule()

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

        compose.setContent { CardsTheme { OnlineScreen(OnlineState(), emptyList(), friends, null, { "" }) } }
        val tops = listOf("Cat", "Amy", "dan", "Zed", "Bob", "Eve").map { name ->
            compose.onNodeWithText(name, substring = true).assertIsDisplayed().getBoundsInRoot().top
        }
        assertTrue("rows in order: $tops", tops.zipWithNext().all { (a, b) -> a < b })
        compose.onNodeWithText("3 online").assertIsDisplayed()
        // The favourite's star is its own text, beside the (ellipsized) name.
        assertEquals(2, compose.onAllNodesWithText(" ★").fetchSemanticsNodes().size)
    }

    @Test
    fun your_game_card_and_sheet_play() {
        val tid = "0100F2C0115B6000"
        val friends = listOf(Friend("1", "Mika", 2, 0, false, app = tid, game = "Zelda", desc = "Exploring"))
        val status = NextendoStatus(listOf(NextendoGame("Zelda", 19, listOf(tid))), mapOf(tid to 19), emptyMap())
        val sent = mutableListOf<Command>()
        compose.setContent {
            CardsTheme {
                OnlineScreen(
                    OnlineState(status, updatedMs = 1),
                    listOf(Game(tid, "Zelda")),
                    friends,
                    null,
                    { "" },
                    playingTid = "0100000000010000",
                    canLaunch = true,
                    send = { sent += it; true },
                )
            }
        }
        // Not in Mika's game: no "In your game" card.
        compose.onNodeWithTag(OnlineTags.IN_YOUR_GAME).assertDoesNotExist()

        compose.onNodeWithTag(OnlineTags.VIEW + "games").performClick()
        compose.onNodeWithTag(OnlineTags.ROW + tid).performClick()
        compose.onNodeWithText("19 players online on Nextendo").assertIsDisplayed()
        // The sheet slides in: act on the button itself, not on where it is mid-animation.
        compose.onNodeWithTag(OnlineSheetTags.PLAY).assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(listOf<Command>(Launch(tid)), sent)
    }

    @Test
    fun in_your_game_card_shows_when_friends_share_it() {
        val tid = "0100F2C0115B6000"
        val friends = listOf(Friend("1", "Mika", 2, 0, false, app = tid, game = "Zelda"))
        compose.setContent {
            CardsTheme { OnlineScreen(OnlineState(), listOf(Game(tid, "Zelda")), friends, null, { "" }, playingTid = tid) }
        }
        compose.onNodeWithTag(OnlineTags.IN_YOUR_GAME).assertIsDisplayed()
        compose.onNodeWithText("Mika is playing right now.").assertIsDisplayed()
    }
}
