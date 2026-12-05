package dev.reixaforge.cardsnx.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.protocol.Achievements
import dev.reixaforge.cardsnx.protocol.Earned
import dev.reixaforge.cardsnx.protocol.Left
import dev.reixaforge.cardsnx.ui.awards.AwardsScreen
import dev.reixaforge.cardsnx.ui.awards.AwardsTags
import dev.reixaforge.cardsnx.ui.awards.groupEarned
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
class AwardsScreenTest {
    @get:Rule val compose = createComposeRule()

    private val earned = listOf(
        Earned("Zelda", "First steps", "Play for an hour", 0, 1_764_000_000),
        Earned("Mario Kart", "Podium", "Finish in the top 3", 1, 1_764_500_000),
        Earned("Zelda", "Explorer", "Play for 10 hours", 2, 1_764_900_000),
        Earned("Mario Kart", "Grand Prix", "Win a cup", 2, 1_764_100_000),
    )

    @Test
    fun awards_grouped_by_game() {
        // Games in the order of their latest award; inside a game, newest first.
        val groups = groupEarned(earned)
        assertEquals(listOf("Zelda", "Mario Kart"), groups.map { it.game })
        assertEquals(listOf("Explorer", "First steps"), groups[0].awards.map { it.name })
        assertEquals(listOf("Podium", "Grand Prix"), groups[1].awards.map { it.name })

        val a = Achievements(true, 30, 4, earned, listOf(Left("Collector", "Play 20 games", 1)))
        compose.setContent { CardsTheme { AwardsScreen(LinkState.Online("192.168.1.37"), a, emptyList()) } }

        // Points as the page counts them: bronze 10, silver 25, gold 50.
        compose.onNodeWithText("135").assertIsDisplayed()
        // All on screen at this size: compared without scrolling in between.
        val order = listOf("Zelda", "Explorer", "First steps", "Mario Kart", "Podium", "Grand Prix").map {
            compose.onNodeWithText(it).assertIsDisplayed().getBoundsInRoot().top
        }
        assertTrue("grouped rows in order: $order", order.zipWithNext().all { (x, y) -> x < y })

        compose.onNodeWithTag(AwardsTags.LIST).performScrollToNode(hasText("Collector"))
        compose.onNodeWithText("Still to earn").assertIsDisplayed()
        compose.onNodeWithText("Collector").assertIsDisplayed()
    }
}
