package dev.reixaforge.cardsnx.ui.awards

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.connection.SwitchLink
import dev.reixaforge.cardsnx.data.SwitchRepository
import dev.reixaforge.cardsnx.protocol.Achievements
import dev.reixaforge.cardsnx.protocol.Earned
import dev.reixaforge.cardsnx.protocol.Game
import dev.reixaforge.cardsnx.protocol.Left
import dev.reixaforge.cardsnx.ui.components.GameIcon
import dev.reixaforge.cardsnx.ui.components.GroupRow
import dev.reixaforge.cardsnx.ui.components.GroupRowSkeleton
import dev.reixaforge.cardsnx.ui.components.MutedText
import dev.reixaforge.cardsnx.ui.components.SectionTitle
import dev.reixaforge.cardsnx.ui.components.StatTile
import dev.reixaforge.cardsnx.ui.components.rememberArriving
import dev.reixaforge.cardsnx.ui.rememberLocalDate
import dev.reixaforge.cardsnx.ui.theme.Cards

object AwardsTags {
    const val LIST = "awardsList"
}

/** Points per tier, as the page counts them: bronze, silver, gold. */
private val TierPoints = intArrayOf(10, 25, 50)
private val TierLetters = arrayOf("B", "S", "G")
private val TierColors = arrayOf(Color(0xFFD08A52), Color(0xFFC9D2E3), Color(0xFFFFD25C))
private val MedalInk = Color(0xFF1A1306)

private fun tierOf(t: Int) = t.coerceIn(0, 2)

/** The earned awards of one game, newest first. */
data class AwardGroup(val game: String, val awards: List<Earned>)

/** Earned awards by game: games in the order of their latest award, each game's newest first. */
internal fun groupEarned(earned: List<Earned>): List<AwardGroup> =
    earned.sortedByDescending { it.`when` }
        .groupBy { it.game.trim() } // LinkedHashMap: the order of each game's first (newest) award
        .map { (game, awards) -> AwardGroup(game, awards) }

/** Awards bound to the repository: the last ones at once, the Switch's when they come. */
@Composable
fun AwardsRoute(
    repository: SwitchRepository,
    link: SwitchLink,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val linkState by link.state.collectAsStateWithLifecycle()
    val achievements by repository.achievements.collectAsStateWithLifecycle()
    val games by repository.games.collectAsStateWithLifecycle()
    AwardsScreen(linkState, achievements, games, modifier, contentPadding)
}

/**
 * Awards: earned and points, the earned ones grouped by game (with its icon when the game is on the
 * Switch) with tier and date, then the ones still to earn.
 */
@Composable
fun AwardsScreen(
    linkState: LinkState,
    achievements: Achievements?,
    games: List<Game>,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val a = achievements
    val arriving = rememberArriving(linkState)
    val loading = a == null && arriving
    val groups = remember(a) { groupEarned(a?.earned.orEmpty()) }
    val tids = remember(games) { games.associate { it.name.trim().lowercase() to it.tid } }
    val points = remember(a) { a?.earned?.sumOf { TierPoints[tierOf(it.tier)] } }
    val date = rememberLocalDate()

    LazyColumn(
        modifier.fillMaxSize().testTag(AwardsTags.LIST),
        contentPadding = PaddingValues(
            start = 18.dp,
            end = 18.dp,
            top = contentPadding.calculateTopPadding() + 4.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
        ),
    ) {
        if (a != null && !a.watching) {
            item(key = "off") { OffNote() }
        }
        item(key = "stats", contentType = "stats") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile("Earned", a?.earned?.size?.toString(), loading, Modifier.weight(1f))
                StatTile("Points", points?.toString(), loading, Modifier.weight(1f))
            }
        }

        if (a == null) {
            if (loading) {
                item(key = "earnedTitle", contentType = "title") { SectionTitle("Earned") }
                skeletonRows("earnedSkeleton", 4)
            } else {
                item(key = "none") { MutedText("Your awards show up here once your Switch is online.", Modifier.padding(top = 22.dp)) }
            }
            return@LazyColumn
        }

        item(key = "earnedTitle", contentType = "title") {
            SectionTitle("Earned", count = if (a.earned.isEmpty()) "" else a.earned.size.toString())
        }
        if (groups.isEmpty()) item(key = "earnedEmpty") { MutedText("None yet.") }
        groups.forEachIndexed { gi, g ->
            item(key = "game-${g.game}", contentType = "gameTitle") {
                GameHeader(g, tids[g.game.lowercase()], Modifier.padding(top = if (gi == 0) 0.dp else 18.dp).animateItem())
            }
            itemsIndexed(g.awards, key = { i, e -> "earned-${g.game}-$i-${e.name}" }, contentType = { _, _ -> "award" }) { i, e ->
                AwardRow(e.name, e.about, e.tier, earnedAt = e.`when`, date = date, first = i == 0, last = i == g.awards.lastIndex)
            }
        }

        if (a.left.isNotEmpty()) {
            item(key = "leftTitle", contentType = "title") { SectionTitle("Still to earn", count = a.left.size.toString()) }
            itemsIndexed(a.left, key = { i, l -> "left-$i-${l.name}" }, contentType = { _, _ -> "award" }) { i, l: Left ->
                AwardRow(l.name, l.about, l.tier, earnedAt = null, date = date, first = i == 0, last = i == a.left.lastIndex)
            }
        }
    }
}

private fun LazyListScope.skeletonRows(prefix: String, count: Int) {
    items(count, key = { "$prefix-$it" }, contentType = { "skeleton" }) { i ->
        GroupRowSkeleton(first = i == 0, last = i == count - 1, leadingShape = CircleShape)
    }
}

@Composable
private fun OffNote() {
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .background(Cards.Amber.copy(alpha = 0.08f), shape)
            .border(1.dp, Cards.Amber.copy(alpha = 0.25f), shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Outlined.Info, contentDescription = null, tint = Cards.Amber, modifier = Modifier.size(20.dp))
        Text(
            "Achievements are turned off in CardsNX right now, so nothing new is earned. These are the ones you already have.",
            style = MaterialTheme.typography.bodySmall,
            color = Cards.Ink,
        )
    }
}

@Composable
private fun GameHeader(g: AwardGroup, tid: String?, modifier: Modifier = Modifier) {
    val name = g.game.ifEmpty { "CardsNX" }
    Row(
        modifier.fillMaxWidth().padding(start = 2.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GameIcon(tid, name, Modifier.size(28.dp), shape = RoundedCornerShape(8.dp), letterSize = 13.sp)
        Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Text(g.awards.size.toString(), style = MaterialTheme.typography.bodySmall, color = Cards.Muted)
    }
}

/** One award: its medal, name and what it takes; the date it was earned, or a dashed medal if still to earn. */
@Composable
private fun AwardRow(name: String, about: String, tier: Int, earnedAt: Long?, date: (Long) -> String, first: Boolean, last: Boolean) {
    GroupRow(first, last) {
        Medal(tier, earned = earnedAt != null)
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (about.isNotEmpty()) Text(about, style = MaterialTheme.typography.bodySmall, color = Cards.Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (earnedAt != null && earnedAt != 0L) {
            Text(date(earnedAt * 1000), style = MaterialTheme.typography.bodySmall, color = Cards.Muted)
        }
    }
}

@Composable
private fun Medal(tier: Int, earned: Boolean) {
    val t = tierOf(tier)
    val modifier = if (earned) {
        val c = TierColors[t]
        Modifier.background(Brush.verticalGradient(listOf(lerp(c, Color.White, 0.3f), c)), CircleShape)
    } else {
        Modifier
            .background(Cards.Panel2, CircleShape)
            .drawBehind {
                val w = 1.dp.toPx()
                drawCircle(
                    Cards.Muted.copy(alpha = 0.45f),
                    radius = size.minDimension / 2 - w / 2,
                    style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))),
                )
            }
    }
    Box(Modifier.size(42.dp).then(modifier), contentAlignment = Alignment.Center) {
        Text(
            TierLetters[t],
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, fontWeight = FontWeight.ExtraBold),
            color = if (earned) MedalInk else Cards.Muted,
        )
    }
}
