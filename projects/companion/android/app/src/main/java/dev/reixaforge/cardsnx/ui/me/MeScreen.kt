package dev.reixaforge.cardsnx.ui.me

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.connection.SwitchLink
import dev.reixaforge.cardsnx.data.Face
import dev.reixaforge.cardsnx.data.OnlineModel
import dev.reixaforge.cardsnx.data.SwitchRepository
import dev.reixaforge.cardsnx.protocol.Friend
import dev.reixaforge.cardsnx.protocol.PlayedGame
import dev.reixaforge.cardsnx.protocol.Profile
import dev.reixaforge.cardsnx.ui.ago
import dev.reixaforge.cardsnx.ui.localDate
import dev.reixaforge.cardsnx.ui.rememberLocalDate
import dev.reixaforge.cardsnx.ui.components.FaceImage
import dev.reixaforge.cardsnx.ui.components.GameIcon
import dev.reixaforge.cardsnx.ui.components.GroupRow
import dev.reixaforge.cardsnx.ui.components.GroupRowSkeleton
import dev.reixaforge.cardsnx.ui.components.MutedText
import dev.reixaforge.cardsnx.ui.components.Panel
import dev.reixaforge.cardsnx.ui.components.SectionTitle
import dev.reixaforge.cardsnx.ui.components.Skeleton
import dev.reixaforge.cardsnx.ui.components.StatTile
import dev.reixaforge.cardsnx.ui.components.rememberArriving
import dev.reixaforge.cardsnx.ui.components.rememberHaptics
import dev.reixaforge.cardsnx.ui.friendCode
import dev.reixaforge.cardsnx.ui.friends.PlayingGroup
import dev.reixaforge.cardsnx.ui.friends.friendActivity
import dev.reixaforge.cardsnx.ui.friends.gameNameOf
import dev.reixaforge.cardsnx.ui.friends.playingNow
import dev.reixaforge.cardsnx.ui.online.titleNames
import dev.reixaforge.cardsnx.ui.home.hours
import dev.reixaforge.cardsnx.ui.theme.Cards
import java.text.Collator
import kotlinx.coroutines.delay

object MeTags {
    const val LIST = "meList"
    const val CODE = "meFriendCode"
}

/**
 * As the page: who is online first (playing counts), then favourites, then by name as the phone's
 * language sorts it.
 */
internal fun sortFriends(friends: List<Friend>): List<Friend> {
    val collator = Collator.getInstance()
    return friends.sortedWith(
        compareByDescending<Friend> { it.status != 0 }
            .thenByDescending { it.fav }
            .thenComparator { a, b -> collator.compare(a.name, b.name) },
    )
}

/** A friend's line under the name, as the page writes it. */
internal fun friendStatus(
    f: Friend,
    nowMs: Long,
    date: (Long) -> String = { localDate(it) },
    names: Map<String, String> = emptyMap(),
): String = friendActivity(f, names) ?: if (f.last != 0L) "Online ${ago(f.last, nowMs, date)}" else "Offline"

/** Minutes as the page writes them (Home's `hours`), for the profile's longer totals. */
private fun hoursLong(min: Long): String = hours(min.coerceIn(0, Int.MAX_VALUE.toLong()).toInt())

/** Me bound to the repository: the last profile and friends at once, the Switch's when they come. */
@Composable
fun MeRoute(
    repository: SwitchRepository,
    link: SwitchLink,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    onToast: (String) -> Unit = {},
    /** Nextendo's game names, for friends in games this Switch doesn't have. */
    online: OnlineModel? = null,
) {
    val linkState by link.state.collectAsStateWithLifecycle()
    val games by repository.games.collectAsStateWithLifecycle()
    val nextendo = online?.state?.collectAsStateWithLifecycle()?.value?.status
    val names = remember(nextendo, games) { titleNames(nextendo, games) }
    val profile by repository.profile.collectAsStateWithLifecycle()
    val friends by repository.friends.collectAsStateWithLifecycle()
    val avatars by repository.avatars.collectAsStateWithLifecycle()
    MeScreen(linkState, profile, friends, avatars, modifier, contentPadding, onToast, names)
}

object MePlayingTags {
    const val ROW = "mePlaying-"
}

/** Me: picture, name and friend code; time played; most played games; friends. */
@Composable
fun MeScreen(
    linkState: LinkState,
    profile: Profile?,
    friends: List<Friend>,
    avatars: Map<String, Face>,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    onToast: (String) -> Unit = {},
    names: Map<String, String> = emptyMap(),
) {
    val arriving = rememberArriving(linkState)
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(60_000)
            value = System.currentTimeMillis()
        }
    }
    val sorted = remember(friends) { sortFriends(friends.distinctBy { it.id }) }
    val playing = remember(sorted, names) { playingNow(sorted, names) }
    val loading = profile == null && arriving
    val date = rememberLocalDate()

    LazyColumn(
        modifier.fillMaxSize().testTag(MeTags.LIST),
        contentPadding = PaddingValues(
            start = 18.dp,
            end = 18.dp,
            top = contentPadding.calculateTopPadding() + 4.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
        ),
    ) {
        item(key = "card", contentType = "card") { ProfileCard(profile, avatars["me"], loading, onToast) }
        item(key = "stats", contentType = "stats") {
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile("Played", profile?.let { hoursLong(it.minutes) }, loading, Modifier.weight(1f))
                StatTile("Games", profile?.games?.toString(), loading, Modifier.weight(1f))
            }
        }

        val top = profile?.top.orEmpty().distinctBy { it.tid }
        if (top.isNotEmpty() || loading) {
            item(key = "topTitle", contentType = "title") { SectionTitle("Most played") }
            if (top.isEmpty()) {
                skeletonRows("topSkeleton", 3, RoundedCornerShape(12.dp))
            } else {
                itemsIndexed(top, key = { _, g -> "top-" + g.tid }, contentType = { _, _ -> "game" }) { i, g ->
                    TopGameRow(g, first = i == 0, last = i == top.lastIndex, nowMs = now, date = date, modifier = Modifier.animateItem())
                }
            }
        }

        if (playing.isNotEmpty()) {
            item(key = "playingTitle", contentType = "title") {
                SectionTitle("Playing now", count = "${playing.sumOf { it.friends.size }} in ${playing.size} " + if (playing.size == 1) "game" else "games")
            }
            itemsIndexed(playing, key = { _, g -> "playing-" + g.app }, contentType = { _, _ -> "playing" }) { i, g ->
                PlayingRow(g, avatars, first = i == 0, last = i == playing.lastIndex, modifier = Modifier.animateItem())
            }
        }

        item(key = "friendsTitle", contentType = "title") {
            SectionTitle("Friends", count = if (friends.isEmpty()) "" else "${friends.count { it.status != 0 }} online")
        }
        when {
            sorted.isNotEmpty() -> itemsIndexed(sorted, key = { _, f -> "friend-" + f.id }, contentType = { _, _ -> "friend" }) { i, f ->
                FriendRow(f, avatars[f.id], first = i == 0, last = i == sorted.lastIndex, nowMs = now, date = date, names = names, modifier = Modifier.animateItem())
            }
            loading -> skeletonRows("friendSkeleton", 4, CircleShape)
            profile == null && linkState !is LinkState.Online ->
                item(key = "friendsOffline") { MutedText("Your friends show up here once your Switch is online.") }
            else -> item(key = "friendsEmpty") { MutedText("No friends on this Switch yet.") }
        }
    }
}

private fun LazyListScope.skeletonRows(prefix: String, count: Int, shape: androidx.compose.ui.graphics.Shape) {
    items(count, key = { "$prefix-$it" }, contentType = { "skeleton" }) { i ->
        GroupRowSkeleton(first = i == 0, last = i == count - 1, leadingShape = shape)
    }
}

@Composable
private fun ProfileCard(profile: Profile?, face: Face?, loading: Boolean, onToast: (String) -> Unit) {
    val clipboard = LocalClipboardManager.current
    val haptics = rememberHaptics()
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val name = profile?.name.orEmpty()
            if (loading && face == null) {
                Skeleton(Modifier.size(76.dp), CircleShape)
            } else {
                FaceImage(face, name, Modifier.size(76.dp), letterSize = 30.sp)
            }
            Column(Modifier.weight(1f)) {
                if (loading) {
                    Skeleton(Modifier.fillMaxWidth(0.6f).height(22.dp), RoundedCornerShape(8.dp))
                    Skeleton(Modifier.padding(top = 10.dp).width(150.dp).height(14.dp), RoundedCornerShape(6.dp))
                } else {
                    AnimatedContent(
                        targetState = name.ifEmpty { "Your profile" } to friendCode(profile?.code),
                        transitionSpec = { fadeIn(tween(220, delayMillis = 60)) togetherWith fadeOut(tween(120)) },
                        label = "profile",
                    ) { (shownName, code) ->
                        Column {
                            Text(shownName, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (code.isNotEmpty()) {
                                Row(
                                    Modifier
                                        .padding(top = 4.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(role = Role.Button, onClickLabel = "Copy friend code") {
                                            clipboard.setText(AnnotatedString(code))
                                            haptics.confirm()
                                            onToast("Friend code copied")
                                        }
                                        .padding(vertical = 2.dp)
                                        .testTag(MeTags.CODE),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        code,
                                        style = MaterialTheme.typography.bodyMedium.copy(letterSpacing = 0.04.em),
                                        color = Cards.Muted,
                                    )
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = Cards.Muted, modifier = Modifier.size(14.dp))
                                }
                            } else if (profile == null) {
                                Text(
                                    "Shows up once your Switch is online",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Cards.Muted,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TopGameRow(g: PlayedGame, first: Boolean, last: Boolean, nowMs: Long, date: (Long) -> String, modifier: Modifier = Modifier) {
    GroupRow(first, last, modifier) {
        GameIcon(g.tid, g.name, Modifier.size(42.dp), shape = RoundedCornerShape(12.dp), letterSize = 17.sp)
        Column(Modifier.weight(1f)) {
            Text(g.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (g.last != 0L) {
                Text("Last played ${ago(g.last, nowMs, date)}", style = MaterialTheme.typography.bodySmall, color = Cards.Muted, maxLines = 1)
            }
        }
        Text(hoursLong(g.minutes), style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), color = Cards.Muted)
    }
}

@Composable
private fun FriendRow(
    f: Friend,
    face: Face?,
    first: Boolean,
    last: Boolean,
    nowMs: Long,
    date: (Long) -> String,
    names: Map<String, String>,
    modifier: Modifier = Modifier,
) {
    GroupRow(first, last, modifier) {
        FaceImage(face, f.name, Modifier.size(42.dp))
        Column(Modifier.weight(1f)) {
            // The star sits outside the name, so a long name ellipsizes and the star stays.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    f.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (f.fav) Text(" ★", style = MaterialTheme.typography.titleSmall, color = Cards.Amber, maxLines = 1)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val dot = when {
                    f.status == 2 -> Cards.Teal
                    f.status != 0 -> Cards.Green
                    else -> Cards.Muted.copy(alpha = 0.6f)
                }
                Box(Modifier.padding(end = 6.dp).size(8.dp).background(dot, CircleShape))
                Text(
                    friendStatus(f, nowMs, date, names),
                    style = MaterialTheme.typography.bodySmall,
                    color = Cards.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (f.status != 0 && f.desc.isNotBlank()) {
                Text(f.desc, style = MaterialTheme.typography.bodySmall, color = Cards.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        val app = f.app
        if (f.status != 0 && !app.isNullOrBlank()) {
            GameIcon(app, gameNameOf(f, names).ifEmpty { "?" }, Modifier.size(36.dp), shape = RoundedCornerShape(8.dp), letterSize = 14.sp)
        }
    }
}

/** A game friends are in now: its icon and name, who, and their faces. */
@Composable
private fun PlayingRow(g: PlayingGroup, avatars: Map<String, Face>, first: Boolean, last: Boolean, modifier: Modifier = Modifier) {
    GroupRow(first, last, modifier.testTag(MePlayingTags.ROW + g.app)) {
        GameIcon(g.app, g.name.ifEmpty { "?" }, Modifier.size(46.dp), shape = RoundedCornerShape(10.dp), letterSize = 18.sp)
        Column(Modifier.weight(1f)) {
            Text(
                g.name.ifEmpty { "A game this Switch doesn't have" },
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                g.friends.joinToString { it.name },
                style = MaterialTheme.typography.bodySmall,
                color = Cards.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy((-10).dp)) {
            for (f in g.friends.take(3)) FaceImage(avatars[f.id], f.name, Modifier.size(28.dp), letterSize = 12.sp)
        }
    }
}
