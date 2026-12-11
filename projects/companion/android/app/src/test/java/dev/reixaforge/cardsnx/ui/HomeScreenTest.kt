package dev.reixaforge.cardsnx.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasText
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.connection.SwitchLink
import dev.reixaforge.cardsnx.data.AlbumStore
import dev.reixaforge.cardsnx.data.DiskCache
import dev.reixaforge.cardsnx.data.SwitchRepository
import dev.reixaforge.cardsnx.protocol.Command
import dev.reixaforge.cardsnx.protocol.Game
import dev.reixaforge.cardsnx.protocol.Games
import dev.reixaforge.cardsnx.protocol.Launch
import dev.reixaforge.cardsnx.protocol.SwitchMessage
import dev.reixaforge.cardsnx.protocol.SwitchState
import dev.reixaforge.cardsnx.ui.components.StatusPill
import dev.reixaforge.cardsnx.ui.components.pillText
import dev.reixaforge.cardsnx.ui.home.HomeRoute
import dev.reixaforge.cardsnx.ui.home.HomeScreen
import dev.reixaforge.cardsnx.ui.home.ArrangeTags
import dev.reixaforge.cardsnx.ui.home.HomeTags
import dev.reixaforge.cardsnx.ui.theme.CardsTheme
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A link that never reaches a Switch, recording what the UI sends. */
private class UiFakeLink(initial: LinkState) : SwitchLink {
    override val state = MutableStateFlow(initial)
    override val messages = MutableSharedFlow<SwitchMessage>(extraBufferCapacity = 8)
    val sent = mutableListOf<Command>()

    override fun send(cmd: Command): Boolean {
        if (state.value !is LinkState.Online) return false
        sent += cmd
        return true
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class HomeScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After fun tearDown() = scope.cancel()

    @Test
    fun home_shows_cached_games_without_network() {
        // An earlier run saved the games; this one never reaches the Switch.
        val dir = File(tmp.root, "cache")
        val earlier = DiskCache(dir, Dispatchers.Unconfined)
        earlier.save(Games(listOf(Game("0100F2C0115B6000", "Zelda"), Game("01006A800016E000", "Animal Crossing"))))
        runBlocking { earlier.flush() }

        val link = UiFakeLink(LinkState.Offline)
        val repo = SwitchRepository(
            link, DiskCache(dir, Dispatchers.Unconfined), AlbumStore(File(tmp.root, "files"), Dispatchers.Unconfined),
            scope, Dispatchers.Unconfined, Dispatchers.Unconfined,
        )
        compose.setContent { CardsTheme { HomeRoute(repository = repo, link = link) } }

        compose.waitUntil(5_000) { compose.onAllNodesWithText("Zelda").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Zelda").assertIsDisplayed()
        compose.onNodeWithText("Animal Crossing").assertIsDisplayed()
        assertEquals(emptyList<Command>(), link.sent)
    }

    @Test
    fun home_status_pill_texts() {
        val expected = listOf(
            LinkState.NotPaired to "Not paired",
            LinkState.Connecting to "Connecting…",
            LinkState.Online("192.168.1.37") to "Switch online",
            LinkState.Busy to "Two phones are already connected",
            LinkState.WrongKey to "This Switch was paired again — scan its QR code",
            LinkState.Offline to "Can't find your Switch on this network",
        )
        var state by mutableStateOf<LinkState>(LinkState.NotPaired)
        compose.setContent { CardsTheme { StatusPill(state) } }
        for ((s, text) in expected) {
            assertEquals(text, pillText(s))
            state = s
            compose.waitForIdle()
            compose.onNodeWithText(text).assertIsDisplayed()
        }
    }

    @Test
    fun game_sheet_launch_sends_launch() {
        val sent = mutableListOf<Command>()
        compose.setContent {
            CardsTheme {
                HomeScreen(
                    linkState = LinkState.Online("192.168.1.37"),
                    switchState = SwitchState(null, 80, false, 30),
                    games = listOf(Game("0100F2C0115B6000", "Zelda"), Game("0100000000010000", "Super Mario Odyssey")),
                    homebrew = emptyList(),
                    send = { sent += it; true },
                )
            }
        }
        compose.onNodeWithTag(HomeTags.LIST).performScrollToNode(hasText("Zelda"))
        compose.onNodeWithText("Zelda").performClick()
        compose.onNodeWithText("Play on Switch").assertIsDisplayed().assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(listOf<Command>(Launch("0100F2C0115B6000")), sent)
        // The sheet closed after starting the game.
        compose.onNodeWithText("Play on Switch").assertDoesNotExist()
    }

    @Test
    fun game_sheet_renames_on_the_switch() {
        val renamed = mutableListOf<Pair<String, String>>()
        compose.setContent {
            CardsTheme {
                HomeScreen(
                    linkState = LinkState.Online("192.168.1.37"),
                    switchState = SwitchState(null, 80, false, 30),
                    games = listOf(Game("0100F2C0115B6000", "Zelda"), Game("0100000000010000", "Super Mario Odyssey")),
                    homebrew = emptyList(),
                    send = { true },
                    onRename = { tid, name -> renamed += tid to name; true },
                )
            }
        }
        compose.onNodeWithTag(HomeTags.LIST).performScrollToNode(hasText("Zelda"))
        compose.onNodeWithText("Zelda").performClick()
        compose.onNodeWithTag("gameRename").performClick()
        // (Replaced, not typed: typing focuses the field, and its blinking cursor in the dialog's
        // window never lets the test go idle.)
        compose.onNodeWithTag(ArrangeTags.NAME).performTextReplacement("Breath of the Wild")
        compose.onNodeWithTag(ArrangeTags.RENAME).performClick()
        compose.waitForIdle()
        assertEquals(listOf("0100F2C0115B6000" to "Breath of the Wild"), renamed)
    }

    @Test
    fun arrange_sends_the_new_order() {
        val arranged = mutableListOf<List<String>>()
        compose.setContent {
            CardsTheme {
                HomeScreen(
                    linkState = LinkState.Online("192.168.1.37"),
                    switchState = SwitchState(null, 80, false, 30),
                    games = listOf(Game("0100F2C0115B6000", "Zelda"), Game("0100000000010000", "Super Mario Odyssey")),
                    homebrew = emptyList(),
                    send = { true },
                    onArrange = { arranged += it; true },
                )
            }
        }
        compose.onNodeWithTag(HomeTags.LIST).performScrollToNode(hasText("Your games"))
        compose.onNodeWithTag(HomeTags.ARRANGE).performClick()
        // By name first (no order saved yet): Mario, then Zelda. Mario goes down one.
        compose.onNodeWithTag(ArrangeTags.down("0100000000010000")).performClick()
        compose.onNodeWithTag(ArrangeTags.SAVE).performClick()
        compose.waitForIdle()
        assertEquals(listOf(listOf("0100F2C0115B6000", "0100000000010000")), arranged)
    }
}
