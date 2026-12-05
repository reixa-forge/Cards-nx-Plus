package dev.reixaforge.cardsnx.ui.online

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import dev.reixaforge.cardsnx.data.OnlineModel
import dev.reixaforge.cardsnx.data.OnlineState
import dev.reixaforge.cardsnx.data.SwitchRepository
import dev.reixaforge.cardsnx.protocol.Friend
import dev.reixaforge.cardsnx.protocol.Game
import dev.reixaforge.cardsnx.ui.components.GameIcon
import dev.reixaforge.cardsnx.ui.components.GroupRow
import dev.reixaforge.cardsnx.ui.components.GroupRowSkeleton
import dev.reixaforge.cardsnx.ui.components.MutedText
import dev.reixaforge.cardsnx.ui.components.StatTile
import dev.reixaforge.cardsnx.ui.components.rememberHaptics
import dev.reixaforge.cardsnx.ui.theme.Cards
import kotlinx.coroutines.delay

/** What the Online tab needs from the app: the Nextendo model, an image loader on the internet, Nextendo's icon URLs. */
class OnlineFeed(val model: OnlineModel, val webIcons: ImageLoader, val iconUrl: (String) -> String)

object OnlineTags {
    const val LIST = "onlineList"
    const val ROW = "onlineRow-"
    const val FILTER = "onlineFilter-"
}

/** How often the open screen asks Nextendo again. */
private const val REFRESH_MS = 60_000L

/** The Online tab bound to its model and the repository (library and friends come from the Switch). */
@Composable
fun OnlineRoute(
    model: OnlineModel,
    repository: SwitchRepository,
    webIcons: ImageLoader?,
    iconUrl: (String) -> String,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val state by model.state.collectAsStateWithLifecycle()
    val games by repository.games.collectAsStateWithLifecycle()
    val friends by repository.friends.collectAsStateWithLifecycle()
    // While the tab is open: now, then every minute.
    LaunchedEffect(model) {
        while (true) {
            model.refresh()
            delay(REFRESH_MS)
        }
    }
    OnlineScreen(state, games, friends, webIcons, iconUrl, modifier, contentPadding, onRefresh = { model.refresh(minAgeMs = 0) })
}

/** Online: what's being played on Nextendo now, which of it is on this Switch, and which friends are in it. */
@Composable
fun OnlineScreen(
    state: OnlineState,
    library: List<Game>,
    friends: List<Friend>,
    webIcons: ImageLoader?,
    iconUrl: (String) -> String,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    onRefresh: () -> Unit = {},
) {
    var filter by rememberSaveable { mutableStateOf(OnlineFilter.Busy) }
    val rows = remember(state.status, library, friends, filter) { onlineRows(state.status, library, friends, filter) }
    val busyMine = remember(state.status, library, friends) {
        onlineRows(state.status, library, friends, OnlineFilter.Mine).count { (it.players ?: 0) > 0 }
    }
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(15_000)
            value = System.currentTimeMillis()
        }
    }
    val haptics = rememberHaptics()

    LazyColumn(
        modifier.fillMaxSize().testTag(OnlineTags.LIST),
        contentPadding = PaddingValues(
            start = 18.dp,
            end = 18.dp,
            top = contentPadding.calculateTopPadding() + 4.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
        ),
    ) {
        item(key = "stats", contentType = "stats") {
            val first = state.status == null && state.loading
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile("Players on Nextendo", state.status?.players?.toString() ?: if (first) null else "–", first, Modifier.weight(1f))
                StatTile("Your games in play", if (state.status != null) busyMine.toString() else if (first) null else "–", first, Modifier.weight(1f))
            }
        }
        item(key = "updated", contentType = "note") {
            Text(
                updatedText(state, now),
                style = MaterialTheme.typography.bodySmall,
                color = if (state.failed) Cards.Amber else Cards.Muted,
                modifier = Modifier
                    .padding(top = 10.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClickLabel = "Refresh") {
                        haptics.tick()
                        onRefresh()
                    }
                    .padding(vertical = 4.dp),
            )
        }
        item(key = "filters", contentType = "filters") {
            Filters(filter, Modifier.padding(top = 8.dp, bottom = 12.dp)) {
                if (it != filter) haptics.tick()
                filter = it
            }
        }
        when {
            rows.isNotEmpty() -> itemsIndexed(rows, key = { _, r -> "game-" + r.tid }, contentType = { _, _ -> "game" }) { i, r ->
                OnlineGameRow(r, webIcons, iconUrl, first = i == 0, last = i == rows.lastIndex, modifier = Modifier.animateItem())
            }
            state.status == null && state.loading -> items(5, key = { "skeleton-$it" }, contentType = { "skeleton" }) { i ->
                GroupRowSkeleton(first = i == 0, last = i == 4)
            }
            else -> item(key = "empty") { MutedText(emptyText(filter, state)) }
        }
    }
}

private fun updatedText(state: OnlineState, nowMs: Long): String {
    if (state.status == null) {
        return when {
            state.loading -> "Asking Nextendo…"
            state.failed -> "Can't reach nextendo.network. Tap to try again."
            else -> ""
        }
    }
    val sec = ((nowMs - state.updatedMs) / 1000).coerceAtLeast(0)
    val age = when {
        sec < 60 -> "just now"
        sec < 3600 -> "${sec / 60} min ago"
        else -> "${sec / 3600} h ago"
    }
    return if (state.failed) "Couldn't refresh, counts from $age. Tap to try again." else "Live counts from nextendo.network, $age"
}

private fun emptyText(filter: OnlineFilter, state: OnlineState): String = when {
    state.status == null && state.failed -> "Nextendo's counts need the internet. Friends' games show here once your Switch sends them."
    filter == OnlineFilter.Busy -> "Nobody is playing right now."
    filter == OnlineFilter.Mine -> "None of the games on this Switch are on Nextendo's list."
    else -> "Nextendo lists no games right now."
}

@Composable
private fun Filters(current: OnlineFilter, modifier: Modifier = Modifier, onPick: (OnlineFilter) -> Unit) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Cards.Panel)
            .border(1.dp, Cards.Line, RoundedCornerShape(14.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (f in OnlineFilter.entries) {
            val on = f == current
            Box(
                Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (on) Cards.Panel2 else Cards.Panel)
                    .semantics { selected = on }
                    .clickable(role = Role.Tab) { onPick(f) }
                    .testTag(OnlineTags.FILTER + f.name.lowercase()),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    f.label,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = if (on) Cards.Ink else Cards.Muted,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun OnlineGameRow(
    r: OnlineRow,
    webIcons: ImageLoader?,
    iconUrl: (String) -> String,
    first: Boolean,
    last: Boolean,
    modifier: Modifier = Modifier,
) {
    GroupRow(first, last, modifier.testTag(OnlineTags.ROW + r.tid)) {
        val label = r.name.ifEmpty { "?" }
        val iconModifier = Modifier.size(46.dp)
        val iconShape = RoundedCornerShape(12.dp)
        if (r.owned || webIcons == null) {
            GameIcon(r.tid, label, iconModifier, shape = iconShape, letterSize = 18.sp)
        } else {
            WebIcon(iconUrl(r.tid), label, webIcons, iconModifier)
        }
        Column(Modifier.weight(1f)) {
            Text(
                r.name.ifEmpty { "Unknown game" },
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                onlineSubtitle(r),
                style = MaterialTheme.typography.bodySmall,
                color = if (r.friends.isNotEmpty()) Cards.Teal else Cards.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val n = r.players
        if (n != null) {
            val color = if (n > 0) Cards.Green else Cards.Muted.copy(alpha = 0.6f)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.padding(end = 6.dp).size(8.dp).background(color, CircleShape))
                Text(
                    n.toString(),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = if (n > 0) Cards.Ink else Cards.Muted,
                )
            }
        }
    }
}

/** A picture from the internet (Nextendo's), the initial until it loads or when it can't. */
@Composable
private fun WebIcon(url: String, name: String, loader: ImageLoader, modifier: Modifier) {
    val shape = RoundedCornerShape(12.dp)
    Box(modifier.clip(shape).background(Cards.Panel2).border(1.dp, Cards.Line, shape), contentAlignment = Alignment.Center) {
        var loaded by remember(url) { mutableStateOf(false) }
        if (!loaded) {
            Text(
                name.trim().take(1).uppercase(),
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.ExtraBold),
                color = Cards.Muted,
            )
        }
        AsyncImage(
            model = url,
            contentDescription = null,
            imageLoader = loader,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            onState = { loaded = it is AsyncImagePainter.State.Success },
        )
    }
}
