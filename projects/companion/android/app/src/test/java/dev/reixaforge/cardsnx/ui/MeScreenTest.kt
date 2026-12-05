package dev.reixaforge.cardsnx.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.performSemanticsAction
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.protocol.PlayedGame
import dev.reixaforge.cardsnx.protocol.Profile
import dev.reixaforge.cardsnx.ui.me.MeScreen
import dev.reixaforge.cardsnx.ui.me.MeRowTags
import dev.reixaforge.cardsnx.ui.theme.CardsTheme
import org.junit.Assert.assertEquals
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
    fun me_opens_awards_settings_and_files() {
        val opened = mutableListOf<String>()
        compose.setContent {
            CardsTheme {
                MeScreen(
                    LinkState.Offline, null, emptyList(), emptyMap(),
                    onAwards = { opened += "awards" },
                    onSettings = { opened += "settings" },
                    onFiles = { opened += "files" },
                )
            }
        }
        for (tag in listOf(MeRowTags.AWARDS, MeRowTags.SETTINGS, MeRowTags.FILES)) {
            compose.onNodeWithTag(tag).assertIsDisplayed().assertHasClickAction().performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
        }
        assertEquals(listOf("awards", "settings", "files"), opened)
    }

    @Test
    fun me_hides_files_when_the_app_cannot_open_them() {
        compose.setContent { CardsTheme { MeScreen(LinkState.Offline, null, emptyList(), emptyMap()) } }
        compose.onNodeWithTag(MeRowTags.AWARDS).assertIsDisplayed()
        compose.onNodeWithTag(MeRowTags.FILES).assertDoesNotExist()
    }
}
