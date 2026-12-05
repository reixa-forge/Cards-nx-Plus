package dev.reixaforge.cardsnx.ui

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.connection.SwitchLink
import dev.reixaforge.cardsnx.data.AlbumStore
import dev.reixaforge.cardsnx.data.DiskCache
import dev.reixaforge.cardsnx.data.SwitchRepository
import dev.reixaforge.cardsnx.protocol.Command
import dev.reixaforge.cardsnx.protocol.Find
import dev.reixaforge.cardsnx.protocol.Key
import dev.reixaforge.cardsnx.protocol.Music
import dev.reixaforge.cardsnx.protocol.MusicCmd
import dev.reixaforge.cardsnx.protocol.PadButton
import dev.reixaforge.cardsnx.protocol.PadCmd
import dev.reixaforge.cardsnx.protocol.Power
import dev.reixaforge.cardsnx.protocol.SwitchMessage
import dev.reixaforge.cardsnx.protocol.SysCmd
import dev.reixaforge.cardsnx.protocol.Type
import dev.reixaforge.cardsnx.ui.remote.PadController
import dev.reixaforge.cardsnx.ui.remote.RemoteRoute
import dev.reixaforge.cardsnx.ui.remote.RemoteScreen
import dev.reixaforge.cardsnx.ui.remote.RemoteTags
import dev.reixaforge.cardsnx.ui.remote.stickPoint
import dev.reixaforge.cardsnx.ui.theme.CardsTheme
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A link that never reaches a Switch, recording what the UI sends. */
private class RemoteFakeLink(initial: LinkState) : SwitchLink {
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
class RemoteScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val online = LinkState.Online("192.168.1.37")
    private val playing = Music(on = true, playing = true, title = "Song", artist = "Band", volume = 40, id = "abc")

    @After fun tearDown() = scope.cancel()

    private fun show(link: RemoteFakeLink, music: Music? = playing, brightness: Int? = 50) {
        val state = link.state.value
        compose.setContent {
            CardsTheme {
                val padScope = rememberCoroutineScope()
                val pad = remember { PadController(link::send, padScope) }
                RemoteScreen(state, music, brightness, pad, link::send)
            }
        }
    }

    private fun pad(b: Long = 0, x: Float = 0f, y: Float = 0f, rx: Float = 0f, ry: Float = 0f) = PadCmd(b, x, y, rx, ry)

    @Test
    fun pad_button_held_while_touched() {
        val link = RemoteFakeLink(online)
        show(link)
        val a = compose.onNodeWithTag(RemoteTags.key(PadButton.A))
        a.performTouchInput { down(center) }
        assertEquals(listOf<Command>(pad(1)), link.sent)
        // The finger wanders off the button: still held, as on the page (pointer capture).
        a.performTouchInput { moveBy(Offset(width * 2f, 0f)) }
        assertEquals(1, link.sent.size)
        a.performTouchInput { up() }
        assertEquals(listOf<Command>(pad(1), pad(0)), link.sent)

        compose.onNodeWithTag(RemoteTags.key(PadButton.Home)).performTouchInput { down(center); up() }
        assertEquals(listOf<Command>(pad(262144), pad(0)), link.sent.takeLast(2))
    }

    @Test
    fun stick_and_button_with_two_fingers() {
        val link = RemoteFakeLink(online)
        show(link)
        val stick = compose.onNodeWithTag(RemoteTags.STICK_LEFT).fetchSemanticsNode().boundsInRoot
        val a = compose.onNodeWithTag(RemoteTags.key(PadButton.A)).fetchSemanticsNode().boundsInRoot
        compose.onRoot().performTouchInput {
            down(0, stick.center)
            moveTo(0, Offset(stick.center.x, stick.top + 1f)) // straight up: y = +1
        }
        assertEquals(pad(y = 0.99f), link.sent.last())
        compose.onRoot().performTouchInput { down(1, a.center) }
        assertEquals(pad(1, y = 0.99f), link.sent.last())
        compose.onRoot().performTouchInput { up(1) }
        assertEquals(pad(0, y = 0.99f), link.sent.last())
        compose.onRoot().performTouchInput { up(0) }
        assertEquals(pad(0), link.sent.last())
    }

    @Test
    fun stick_point_is_kept_in_the_circle() {
        assertEquals(Offset(0f, 0f), stickPoint(Offset(50f, 50f), 100f))
        assertEquals(Offset(1f, 0f), stickPoint(Offset(100f, 50f), 100f))
        // A corner is outside the circle: back on its edge.
        val corner = stickPoint(Offset(100f, 100f), 100f)
        assertEquals(0.7071f, corner.x, 0.001f)
        assertEquals(0.7071f, corner.y, 0.001f)
    }

    @Test
    fun typing_sends_text_enter_and_delete() {
        val link = RemoteFakeLink(online)
        show(link)
        compose.onNodeWithTag(RemoteTags.TYPE_FIELD).performTextInput("héllo")
        compose.onNodeWithText("Send").performClick()
        assertEquals(listOf<Command>(Type("héllo")), link.sent)
        // Sent: the field empties (Send has nothing to send now).
        compose.onNodeWithText("héllo").assertDoesNotExist()
        compose.onNodeWithText("Send").assertIsNotEnabled()

        // The screen card sits above the pad now: these may be below the fold.
        compose.onNodeWithText("Enter").performScrollTo().performClick()
        compose.onNodeWithText("Delete").performScrollTo().performClick()
        assertEquals(listOf<Command>(Type("héllo"), Key(40), Key(42)), link.sent)
    }

    @Test
    fun power_asks_first() {
        val link = RemoteFakeLink(online)
        show(link)
        // Below the fold: scroll there first, as a thumb would.
        compose.onNodeWithText("Find my Switch").performScrollTo()
        compose.onNodeWithText("Power off").performClick()
        compose.onNodeWithText("Turn your Switch off?").assertIsDisplayed()
        assertEquals(emptyList<Command>(), link.sent)
        compose.onNode(hasText("Power off") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf<Command>(Power(2)), link.sent)

        compose.onNodeWithText("Sleep").performClick()
        compose.onNodeWithText("Put your Switch to sleep?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Restart").performClick()
        compose.onNodeWithText("Restart your Switch?").assertIsDisplayed()
        compose.onNode(hasText("Restart") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf<Command>(Power(2), Power(3)), link.sent)

        compose.onNodeWithText("Find my Switch").performClick()
        assertEquals(Find, link.sent.last())
    }

    @Test
    fun music_and_brightness() {
        val link = RemoteFakeLink(online)
        show(link)
        compose.onNodeWithText("Song").assertIsDisplayed()
        compose.onNodeWithText("Band").assertIsDisplayed()
        compose.onNodeWithContentDescription("Pause").performClick()
        compose.onNodeWithContentDescription("Next").performClick()
        compose.onNodeWithContentDescription("Previous").performClick()
        assertEquals(listOf<Command>(MusicCmd("toggle"), MusicCmd("next"), MusicCmd("prev")), link.sent)

        compose.onNodeWithTag(RemoteTags.MUSIC_VOLUME).performSemanticsAction(SemanticsActions.SetProgress) { it(72.4f) }
        assertEquals(MusicCmd("volume", 72), link.sent.last())
        compose.onNodeWithTag(RemoteTags.BRIGHTNESS).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(30f) }
        assertEquals(SysCmd(30), link.sent.last())
        compose.onNodeWithText("30%").assertIsDisplayed()
    }

    @Test
    fun music_not_running_says_so() {
        val link = RemoteFakeLink(online)
        show(link, music = Music(on = false, playing = false, title = "", artist = "", volume = 0, id = ""))
        compose.onNodeWithText("Not running").assertIsDisplayed()
        compose.onNodeWithText("Start YouTube Music on your Switch").assertIsDisplayed()
        compose.onNodeWithTag(RemoteTags.MUSIC_VOLUME).assertIsNotEnabled()
    }

    @Test
    fun music_polled_every_4s_while_shown() {
        val link = RemoteFakeLink(online)
        val repo = SwitchRepository(
            link, DiskCache(File(tmp.root, "cache"), Dispatchers.Unconfined), AlbumStore(File(tmp.root, "files"), Dispatchers.Unconfined),
            scope, Dispatchers.Unconfined, Dispatchers.Unconfined,
        )
        compose.mainClock.autoAdvance = false
        compose.setContent { CardsTheme { RemoteRoute(repository = repo, link = link) } }
        compose.mainClock.advanceTimeBy(3_900)
        assertEquals(0, link.sent.count { it == MusicCmd() })
        compose.mainClock.advanceTimeBy(200)
        assertEquals(1, link.sent.count { it == MusicCmd() })
        compose.mainClock.advanceTimeBy(4_000)
        assertEquals(2, link.sent.count { it == MusicCmd() })
        assertTrue(link.sent.all { it is MusicCmd })
    }

    @Test
    fun brightness_unknown_still_settable_from_50() {
        // The Switch could not read its brightness: the slider starts in the middle and still sends.
        val link = RemoteFakeLink(online)
        show(link, brightness = null)
        val slider = compose.onNodeWithTag(RemoteTags.BRIGHTNESS).performScrollTo()
        slider.assertIsEnabled()
        assertEquals(50f, slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, 0.5f)
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(70f) }
        assertEquals(SysCmd(70), link.sent.last())
        compose.onNodeWithText("70%").assertIsDisplayed()
    }

    @Test
    fun pad_keys_have_a_click_action_for_talkback() {
        val link = RemoteFakeLink(online)
        show(link)
        // A short press (long enough for the Switch to see it), then the release.
        compose.onNodeWithTag(RemoteTags.key(PadButton.B)).performSemanticsAction(SemanticsActions.OnClick)
        compose.mainClock.advanceTimeBy(300)
        assertEquals(listOf<Command>(pad(2), pad(0)), link.sent)
        compose.onNodeWithTag(RemoteTags.key(PadButton.Home)).performSemanticsAction(SemanticsActions.OnClick)
        compose.mainClock.advanceTimeBy(300)
        assertEquals(listOf<Command>(pad(262144), pad(0)), link.sent.takeLast(2))
    }
}
