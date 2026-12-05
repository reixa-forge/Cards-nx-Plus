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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.connection.SwitchLink
import dev.reixaforge.cardsnx.data.Face
import dev.reixaforge.cardsnx.data.NextendoParser
import dev.reixaforge.cardsnx.data.OnlineModel
import dev.reixaforge.cardsnx.data.OnlineState
import dev.reixaforge.cardsnx.data.SwitchRepository
import dev.reixaforge.cardsnx.protocol.Command
import dev.reixaforge.cardsnx.protocol.Friend
import dev.reixaforge.cardsnx.protocol.Game
import dev.reixaforge.cardsnx.ui.components.GameIcon
import dev.reixaforge.cardsnx.ui.components.GroupRow
import dev.reixaforge.cardsnx.ui.components.GroupRowSkeleton
import dev.reixaforge.cardsnx.ui.components.MutedText
import dev.reixaforge.cardsnx.ui.components.Panel
import dev.reixaforge.cardsnx.ui.components.SectionTitle
import dev.reixaforge.cardsnx.ui.components.Segmented
import dev.reixaforge.cardsnx.ui.components.StatTile
import dev.reixaforge.cardsnx.ui.components.groupShape
import dev.reixaforge.cardsnx.ui.components.halo
import dev.reixaforge.cardsnx.ui.components.rememberHaptics
import dev.reixaforge.cardsnx.ui.friends.FriendRow
import dev.reixaforge.cardsnx.ui.friends.PlayingGroup
import dev.reixaforge.cardsnx.ui.friends.PlayingRow
import dev.reixaforge.cardsnx.ui.friends.playingNow
import dev.reixaforge.cardsnx.ui.friends.sortFriends
import dev.reixaforge.cardsnx.ui.rememberLocalDate
import dev.reixaforge.cardsnx.ui.theme.Cards
import kotlinx.coroutines.delay

/** What the Online tab needs from the app: the Nextendo model, an image loader on the internet, Nextendo's icon URLs. */
class OnlineFeed(val model: OnlineModel, val webIcons: ImageLoader, val iconUrl: (String) -> String)

object OnlineTags {
    const val LIST = "onlineList"
    const val ROW = "onlineRow-"
    const val FILTER = "onlineFilter-"
    const val VIEW = "onlineView-"
    const val IN_YOUR_GAME = "onlineInYourGame"
}

/** Online's two views: friends and what they play, or Nextendo's games with live counts. */
enum class OnlineView(val label: String) { Friends("Friends"), Games("Games") }

/** How often the open screen asks Nextendo again. */
private const val REFRESH_MS = 60_000L

/** The Online tab bound to its model and the repository (library, friends and what's playing come from the Switch). */
@Composable
fun OnlineRoute(
    model: OnlineModel,
    repository: SwitchRepository,
    webIcons: ImageLoader?,
    iconUrl: (String) -> String,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    link: SwitchLink? = null,
    onToast: (String) -> Unit = {},
) {
    val state by model.state.collectAsStateWithLifecycle()
    val games by repository.games.collectAsStateWithLifecycle()
    val friends by repository.friends.collectAsStateWithLifecycle()
    val avatars by repository.avatars.collectAsStateWithLifecycle()
    val switchState by repository.state.collectAsStateWithLifecycle()
    val linkState = link?.state?.collectAsStateWithLifecycle()?.value ?: LinkState.Offline
    // While the tab is open: now, then every minute.
    LaunchedEffect(model) {
        while (true) {
            model.refresh()
            delay(REFRESH_MS)
        }
    }
    OnlineScreen(
        state,
        games,
        friends,
        webIcons,
        iconUrl,
        modifier,
        contentPadding,
        onRefresh = { model.refresh(minAgeMs = 0) },
        avatars = avatars,
        playingTid = switchState?.playing?.tid,
        canLaunch = linkState is LinkState.Online,
        send = { cmd -> link?.send(cmd) ?: false },
        onToast = onToast,
    )
}

/**
 * Online: Friends (the game you're in with friends, who plays what, every friend) or Games (what's
 * being played on Nextendo now, which of it is on this Switch, and which friends are in it). A game
 * opens its sheet: the live count, Play on Switch, and the friends in it.
 */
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
    avatars: Map<String, Face> = emptyMap(),
    playingTid: String? = null,
    canLaunch: Boolean = false,
    send: (Command) -> Boolean = { false },
    onToast: (String) -> Unit = {},
) {
    var view by rememberSaveable { mutableStateOf(OnlineView.Friends) }
    var filter by rememberSaveable { mutableStateOf(OnlineFilter.Busy) }
    var sheetTid by rememberSaveable { mutableStateOf<String?>(null) }
    val rows = remember(state.status, library, friends, filter) { onlineRows(state.status, library, friends, filter) }
    val allRows = remember(state.status, library, friends) { onlineRows(state.status, library, friends, OnlineFilter.All) }
    val names = remember(state.status, library) { titleNames(state.status, library) }
    val sorted = remember(friends) { sortFriends(friends.distinctBy { it.id }) }
    val playing = remember(sorted, names) { playingNow(sorted, names) }
    val mine = playingTid?.let(NextendoParser::normalize)
    val yourGame = remember(playing, mine) { mine?.let { id -> playing.firstOrNull { NextendoParser.normalize(it.app) == id } } }
    val onlineFriends = sorted.count { it.status != 0 }
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(15_000)
            value = System.currentTimeMillis()
        }
    }
    val date = rememberLocalDate()
    val haptics = rememberHaptics()
    val openGame: (String) -> Unit = { tid ->
        haptics.tick()
        sheetTid = tid
    }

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
                StatTile("Friends online", if (friends.isEmpty()) "–" else onlineFriends.toString(), false, Modifier.weight(1f))
            }
        }
        item(key = "view", contentType = "filters") {
            Segmented(
                OnlineView.entries,
                view,
                label = { it.label },
                modifier = Modifier.padding(top = 14.dp),
                tag = { OnlineTags.VIEW + it.name.lowercase() },
            ) {
                if (it != view) haptics.tick()
                view = it
            }
        }
        when (view) {
            OnlineView.Friends -> {
                if (yourGame != null) {
                    item(key = "yourGame", contentType = "yourGame") {
                        InYourGame(yourGame, state.status?.gameOf(yourGame.app)?.players, avatars, Modifier.padding(top = 16.dp)) { openGame(yourGame.app) }
                    }
                }
                val others = playing.filter { it !== yourGame }
                if (others.isNotEmpty()) {
                    item(key = "playingTitle", contentType = "title") {
                        SectionTitle("Playing now", count = "${others.sumOf { it.friends.size }} in ${others.size} " + if (others.size == 1) "game" else "games")
                    }
                    itemsIndexed(others, key = { _, g -> "playing-" + g.app }, contentType = { _, _ -> "playing" }) { i, g ->
                        PlayingRow(
                            g,
                            avatars,
                            first = i == 0,
                            last = i == others.lastIndex,
                            modifier = Modifier
                                .animateItem()
                                .clip(groupShape(i == 0, i == others.lastIndex))
                                .clickable(role = Role.Button, onClickLabel = "Who's on") { openGame(g.app) },
                        )
                    }
                }
                item(key = "friendsTitle", contentType = "title") {
                    SectionTitle("Friends", count = if (sorted.isEmpty()) "" else "$onlineFriends online")
                }
                if (sorted.isEmpty()) {
                    item(key = "friendsEmpty") { MutedText("Your friends show up here once your Switch is online.") }
                } else {
                    itemsIndexed(sorted, key = { _, f -> "friend-" + f.id }, contentType = { _, _ -> "friend" }) { i, f ->
                        FriendRow(f, avatars[f.id], first = i == 0, last = i == sorted.lastIndex, nowMs = now, date = date, names = names, modifier = Modifier.animateItem())
                    }
                }
            }
            OnlineView.Games -> {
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
                    Segmented(
                        OnlineFilter.entries,
                        filter,
                        label = { it.label },
                        modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
                        tag = { OnlineTags.FILTER + it.name.lowercase() },
                    ) {
                        if (it != filter) haptics.tick()
                        filter = it
                    }
                }
                when {
                    rows.isNotEmpty() -> itemsIndexed(rows, key = { _, r -> "game-" + r.tid }, contentType = { _, _ -> "game" }) { i, r ->
                        OnlineGameRow(r, webIcons, iconUrl, first = i == 0, last = i == rows.lastIndex, modifier = Modifier.animateItem()) { openGame(r.tid) }
                    }
                    state.status == null && state.loading -> items(5, key = { "skeleton-$it" }, contentType = { "skeleton" }) { i ->
                        GroupRowSkeleton(first = i == 0, last = i == 4)
                    }
                    else -> item(key = "empty") { MutedText(emptyText(filter, state)) }
                }
            }
        }
    }

    val sheetRow = sheetTid?.let { tid ->
        val id = NextendoParser.normalize(tid)
        allRows.firstOrNull { id != null && id in it.titles } ?: playing.firstOrNull { NextendoParser.normalize(it.app) == id }?.let { g ->
            OnlineRow(id ?: tid, g.name, listOf(id ?: tid), null, library.any { NextendoParser.normalize(it.tid) == id }, g.friends)
        }
    }
    OnlineGameSheet(
        row = sheetRow,
        library = library,
        webIcons = webIcons,
        iconUrl = iconUrl,
        avatars = avatars,
        names = names,
        playingTid = mine,
        canLaunch = canLaunch,
        onPlay = { tid, name ->
            if (send(dev.reixaforge.cardsnx.protocol.Launch(tid))) {
                haptics.confirm()
                onToast("Starting $name")
            } else {
                haptics.reject()
                onToast("Your Switch is offline")
            }
            sheetTid = null
        },
        onDismiss = { sheetTid = null },
    )
}

/** The game you're in, when friends are in it too: Halo-ringed, with their faces and the live count. */
@Composable
private fun InYourGame(g: PlayingGroup, players: Int?, avatars: Map<String, Face>, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Panel(
        modifier
            .fillMaxWidth()
            .clip(dev.reixaforge.cardsnx.ui.theme.Cards.CardShape)
            .clickable(role = Role.Button, onClickLabel = "Who's on", onClick = onClick)
            .testTag(OnlineTags.IN_YOUR_GAME),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            val shape = RoundedCornerShape(14.dp)
            GameIcon(g.app, g.name.ifEmpty { "?" }, Modifier.size(52.dp).halo(shape), shape = shape, letterSize = 20.sp)
            Column(Modifier.weight(1f)) {
                Text("In your game", style = MaterialTheme.typography.labelMedium, color = Cards.Teal)
                Text(g.name.ifEmpty { "This game" }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(horizontalArrangement = Arrangement.spacedBy((-10).dp)) {
                for (f in g.friends.take(3)) dev.reixaforge.cardsnx.ui.components.FaceImage(avatars[f.id], f.name, Modifier.size(32.dp), letterSize = 13.sp)
            }
        }
        val who = when (g.friends.size) {
            1 -> "${g.friends[0].name} is playing right now"
            2 -> "${g.friends[0].name} and ${g.friends[1].name} are playing right now"
            else -> "${g.friends[0].name} and ${g.friends.size - 1} other friends are playing right now"
        }
        val others = players?.let { (it - g.friends.size - 1).coerceAtLeast(0) } ?: 0
        Text(
            if (others > 0) "$who, with $others others on Nextendo." else "$who.",
            style = MaterialTheme.typography.bodyMedium,
            color = Cards.Muted,
            modifier = Modifier.padding(top = 12.dp),
        )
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
private fun OnlineGameRow(
    r: OnlineRow,
    webIcons: ImageLoader?,
    iconUrl: (String) -> String,
    first: Boolean,
    last: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
) {
    GroupRow(
        first,
        last,
        modifier
            .clip(groupShape(first, last))
            .clickable(role = Role.Button, onClickLabel = "Who's on", onClick = onClick)
            .testTag(OnlineTags.ROW + r.tid),
    ) {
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
internal fun WebIcon(url: String, name: String, loader: ImageLoader, modifier: Modifier) {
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
