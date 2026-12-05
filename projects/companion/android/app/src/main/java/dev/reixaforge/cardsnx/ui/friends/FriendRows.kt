package dev.reixaforge.cardsnx.ui.friends

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.reixaforge.cardsnx.data.Face
import dev.reixaforge.cardsnx.protocol.Friend
import dev.reixaforge.cardsnx.ui.ago
import dev.reixaforge.cardsnx.ui.localDate
import dev.reixaforge.cardsnx.ui.components.FaceImage
import dev.reixaforge.cardsnx.ui.components.GameIcon
import dev.reixaforge.cardsnx.ui.components.GroupRow
import dev.reixaforge.cardsnx.ui.theme.Cards
import java.text.Collator

/** Friends' rows (Online > Friends): a friend with their game, and a game with the friends in it. */
object PlayingTags {
    const val ROW = "playing-"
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

@Composable
internal fun FriendRow(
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
internal fun PlayingRow(g: PlayingGroup, avatars: Map<String, Face>, first: Boolean, last: Boolean, modifier: Modifier = Modifier) {
    GroupRow(first, last, modifier.testTag(PlayingTags.ROW + g.app)) {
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
