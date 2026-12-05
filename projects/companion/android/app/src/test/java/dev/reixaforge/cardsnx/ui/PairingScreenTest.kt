package dev.reixaforge.cardsnx.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.reixaforge.cardsnx.pairing.PairedSwitch
import dev.reixaforge.cardsnx.pairing.PairingStore
import dev.reixaforge.cardsnx.ui.pairing.PairingScreen
import dev.reixaforge.cardsnx.ui.pairing.PairingTags
import dev.reixaforge.cardsnx.ui.theme.CardsTheme
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class PairingScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After fun tearDown() = io.cancel()

    @Test
    fun pairing_paste_link_saves_switch() {
        val store = PairingStore(PreferenceDataStoreFactory.create(scope = io) { File(tmp.root, "pairing.preferences_pb") })
        compose.setContent {
            CardsTheme { PairingScreen(onPaired = { runBlocking { store.save(it) } }, canScan = false) }
        }
        compose.onNodeWithTag(PairingTags.FIELD).performTextInput("  http://192.168.1.37:8765/#k=0123456789ABCDEF0123456789abcdef ")
        compose.onNodeWithTag(PairingTags.PAIR).performClick()
        compose.waitForIdle()
        assertEquals(
            PairedSwitch("0123456789abcdef0123456789abcdef", "192.168.1.37"),
            runBlocking { store.paired.first() },
        )
    }

    @Test
    fun pairing_rejects_bad_input_with_message() {
        val paired = mutableListOf<PairedSwitch>()
        compose.setContent { CardsTheme { PairingScreen(onPaired = { paired += it }, canScan = false) } }
        compose.onNodeWithTag(PairingTags.FIELD).performTextInput("http://example.invalid/#k=123")
        compose.onNodeWithTag(PairingTags.PAIR).performClick()
        compose.onNodeWithText("That's not a pairing link or key. Use Pair a phone on your Switch.").assertIsDisplayed()
        assertTrue(paired.isEmpty())
    }
}
