package dev.reixaforge.cardsnx.ui

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsSelected
import org.robolectric.RuntimeEnvironment
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.ui.components.sliderInt
import dev.reixaforge.cardsnx.ui.settings.ChoiceKnob
import dev.reixaforge.cardsnx.ui.settings.KnobGroups
import dev.reixaforge.cardsnx.ui.settings.RangeKnob
import dev.reixaforge.cardsnx.ui.settings.SettingsScreen
import dev.reixaforge.cardsnx.ui.settings.SettingsTags
import dev.reixaforge.cardsnx.ui.settings.ToggleKnob
import dev.reixaforge.cardsnx.ui.theme.AppTheme
import dev.reixaforge.cardsnx.ui.theme.Cards
import dev.reixaforge.cardsnx.ui.theme.CardsTheme
import dev.reixaforge.cardsnx.ui.theme.HaloPalette
import dev.reixaforge.cardsnx.ui.theme.PaperPalette
import dev.reixaforge.cardsnx.ui.theme.ThemePrefs
import dev.reixaforge.cardsnx.update.UpdateResult
import dev.reixaforge.cardsnx.update.UpdateUi
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class SettingsScreenTest {
    @get:Rule val compose = createComposeRule()

    private val sent = mutableListOf<Pair<String, JsonPrimitive>>()
    private var repairs = 0
    private var forgets = 0
    private var checks = 0
    private var updates = 0

    /** The daemon's defaults (`kKnobs`), as its `settings` message sends them. */
    private val defaults: Map<String, JsonPrimitive> = mapOf(
        "style" to JsonPrimitive(0), "layout" to JsonPrimitive(0), "accent" to JsonPrimitive(0), "glass" to JsonPrimitive(1),
        "launchStyle" to JsonPrimitive(0), "haze" to JsonPrimitive(45), "musicVolume" to JsonPrimitive(60),
        "soundVolume" to JsonPrimitive(80), "motion" to JsonPrimitive(true), "bgMotion" to JsonPrimitive(true),
        "clock24" to JsonPrimitive(true), "showFree" to JsonPrimitive(true), "showTemp" to JsonPrimitive(true),
        "music" to JsonPrimitive(true), "shuffle" to JsonPrimitive(false), "sounds" to JsonPrimitive(true),
        "notificationCards" to JsonPrimitive(true),
    )

    private val update = mutableStateOf<UpdateUi>(UpdateUi.Idle)

    private fun show(link: LinkState = LinkState.Online("192.168.1.37"), values: Map<String, JsonPrimitive> = defaults) {
        compose.setContent {
            CardsTheme {
                SettingsScreen(
                    link,
                    values,
                    onSet = { k, v -> sent += k to v; link is LinkState.Online },
                    onRepair = { repairs++ },
                    onForget = { forgets++ },
                    version = "1.0.42",
                    update = update.value,
                    onCheckUpdate = { checks++ },
                    onUpdate = { updates++ },
                )
            }
        }
    }

    private fun scrollTo(tag: String) {
        compose.onNodeWithTag(SettingsTags.LIST).performScrollToNode(hasTestTag(tag))
    }

    @Test
    fun knobs_match_the_daemon() {
        val knobs = KnobGroups.flatMap { it.knobs }
        // Every kKnobs key once, in the page's groups.
        assertEquals(defaults.keys, knobs.map { it.key }.toSet())
        assertEquals(knobs.size, knobs.map { it.key }.toSet().size)
        assertEquals(listOf("Look", "Status bar", "Sound", "Notifications"), KnobGroups.map { it.title })
        val ranges = knobs.associate { k ->
            k.key to when (k) {
                is ChoiceKnob -> k.range
                is RangeKnob -> k.range
                is ToggleKnob -> null
            }
        }
        assertEquals(0..3, ranges["style"])
        assertEquals(0..1, ranges["layout"])
        assertEquals(0..6, ranges["accent"])
        assertEquals(0..2, ranges["glass"])
        assertEquals(0..5, ranges["launchStyle"])
        assertEquals(0..80, ranges["haze"])
        assertEquals(0..100, ranges["musicVolume"])
        assertEquals(0..100, ranges["soundVolume"])
        for (b in listOf("motion", "bgMotion", "clock24", "showFree", "showTemp", "music", "shuffle", "sounds", "notificationCards")) {
            assertEquals(b, null, ranges[b])
        }
    }

    @Test
    fun settings_slider_sends_clamped_int() {
        assertEquals(80, sliderInt(0..80, 95.3f))
        assertEquals(0, sliderInt(0..80, -2f))
        assertEquals(0, sliderInt(0..80, Float.NaN))
        assertEquals(43, sliderInt(0..80, 42.6f))
        assertEquals(5, sliderInt(5..100, 0f))

        show()
        val haze = SettingsTags.knob("haze")
        scrollTo(haze)
        compose.onNodeWithText("45").assertIsDisplayed()
        compose.onNodeWithTag(haze).performSemanticsAction(SemanticsActions.SetProgress) { it(42.6f) }
        compose.waitForIdle()
        assertEquals(listOf("haze" to JsonPrimitive(43)), sent)
        // A whole number, not 42.6 (the daemon only takes integers).
        assertEquals(true, sent.single().second.content == "43")
        compose.onNodeWithText("43").assertIsDisplayed()

        scrollTo(SettingsTags.knob("soundVolume"))
        compose.onNodeWithTag(SettingsTags.knob("soundVolume")).performSemanticsAction(SemanticsActions.SetProgress) { it(250f) }
        assertEquals("soundVolume" to JsonPrimitive(100), sent.last())
    }

    @Test
    fun settings_switch_sends_bool() {
        show()
        val motion = SettingsTags.knob("motion")
        scrollTo(motion)
        compose.onNodeWithTag(motion).assertIsOn().performClick()
        assertEquals(listOf("motion" to JsonPrimitive(false)), sent)
        compose.onNodeWithTag(motion).assertIsOff().performClick()
        assertEquals("motion" to JsonPrimitive(true), sent.last())

        val shuffle = SettingsTags.knob("shuffle")
        scrollTo(shuffle)
        compose.onNodeWithTag(shuffle).assertIsOff().performClick()
        assertEquals("shuffle" to JsonPrimitive(true), sent.last())
    }

    @Test
    fun choice_sends_the_option_number() {
        show()
        compose.onNodeWithText("Highlight colour").assertIsDisplayed()
        compose.onNodeWithText("White").assertIsDisplayed()
        compose.onNodeWithTag(SettingsTags.knob("accent")).performClick()
        compose.onNodeWithText("Pink").performClick()
        compose.waitForIdle()
        assertEquals(listOf("accent" to JsonPrimitive(3)), sent)
        compose.onNodeWithText("Pink").assertIsDisplayed()
    }

    @Test
    fun offline_settings_show_but_do_not_send() {
        show(LinkState.Offline)
        val motion = SettingsTags.knob("motion")
        scrollTo(motion)
        compose.onNodeWithTag(motion).assertIsNotEnabled().performClick()
        compose.onNodeWithTag(SettingsTags.knob("accent")).assertIsNotEnabled()
        assertEquals(emptyList<Pair<String, JsonPrimitive>>(), sent)
    }

    @Test
    fun app_section_pairs_forgets_and_shows_the_version() {
        show()
        compose.onNodeWithTag(SettingsTags.LIST).performScrollToNode(hasText("Licences"))
        compose.onNodeWithText("1.0.42").assertIsDisplayed()

        compose.onNodeWithText("Pair another Switch").performClick()
        assertEquals(1, repairs)

        // Forgetting asks first.
        compose.onNodeWithText("Forget this Switch").performClick()
        compose.onNodeWithText("Forget this Switch?").assertIsDisplayed()
        assertEquals(0, forgets)
        compose.onNodeWithText("Forget").performClick()
        assertEquals(1, forgets)

        compose.onNodeWithText("Licences").performClick()
        compose.onNodeWithText("ZXing").assertIsDisplayed()
        compose.onNodeWithText("Lexend").assertIsDisplayed()
    }

    @After
    fun backToHalo() {
        Cards.theme = AppTheme.Halo
    }

    @Test
    fun app_theme_switches_and_is_kept_on_the_phone() {
        val context: Context = RuntimeEnvironment.getApplication()
        assertEquals(AppTheme.Halo, ThemePrefs.load(context))
        show()
        scrollTo(SettingsTags.theme(AppTheme.Paper))
        compose.onNodeWithTag(SettingsTags.theme(AppTheme.Halo)).assertIsSelected()
        compose.onNodeWithTag(SettingsTags.theme(AppTheme.Paper)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(AppTheme.Paper, Cards.theme)
        assertEquals(AppTheme.Paper, ThemePrefs.load(context))
        assertEquals(PaperPalette.night, Cards.Night)
        compose.onNodeWithTag(SettingsTags.theme(AppTheme.Paper)).assertIsSelected()

        compose.onNodeWithTag(SettingsTags.theme(AppTheme.Halo)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(AppTheme.Halo, ThemePrefs.load(context))
        assertEquals(HaloPalette.night, Cards.Night)
    }

    @Test
    fun app_section_checks_for_updates() {
        show(LinkState.Offline, emptyMap())
        val list = compose.onNodeWithTag(SettingsTags.LIST)
        // Works without the Switch: GitHub, not the Switch, answers.
        list.performScrollToNode(hasTestTag(SettingsTags.UPDATE))
        compose.onNodeWithText("Check for updates").performClick()
        assertEquals(1, checks)

        update.value = UpdateUi.Checking
        compose.onNodeWithText("Checking…").assertIsDisplayed()
        compose.onNodeWithTag(SettingsTags.UPDATE).performClick()
        assertEquals(1, checks)

        update.value = UpdateUi.UpToDate
        compose.onNodeWithText("Up to date").assertIsDisplayed()

        val offer = UpdateResult.Available("1.50", 1050, "0".repeat(64))
        update.value = UpdateUi.Available(offer)
        compose.onNodeWithText("Update to 1.50").performClick()
        assertEquals(1, updates)

        update.value = UpdateUi.Downloading(offer, 0.4f)
        compose.onNodeWithText("Downloading 1.50…").assertIsDisplayed()
        compose.onNodeWithTag(SettingsTags.UPDATE).performClick()
        assertEquals(1, updates)

        update.value = UpdateUi.Ready(offer, java.io.File("CardsNX-1.50.apk"))
        compose.onNodeWithText("Install 1.50").performClick()
        assertEquals(2, updates)
        assertEquals(1, checks)
    }
}
