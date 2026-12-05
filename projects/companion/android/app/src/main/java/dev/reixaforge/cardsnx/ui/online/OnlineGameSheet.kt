package dev.reixaforge.cardsnx.ui.online

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import dev.reixaforge.cardsnx.data.Face
import dev.reixaforge.cardsnx.data.NextendoParser
import dev.reixaforge.cardsnx.protocol.Game
import dev.reixaforge.cardsnx.ui.components.AccentButton
import dev.reixaforge.cardsnx.ui.components.FaceImage
import dev.reixaforge.cardsnx.ui.components.GameIcon
import dev.reixaforge.cardsnx.ui.components.GroupRow
import dev.reixaforge.cardsnx.ui.components.SectionTitle
import dev.reixaforge.cardsnx.ui.components.halo
import dev.reixaforge.cardsnx.ui.friends.friendActivity
import dev.reixaforge.cardsnx.ui.theme.Cards

object OnlineSheetTags {
    const val SHEET = "onlineSheet"
    const val PLAY = "onlineSheetPlay"
}

/** A game's sheet from Online: the live count, Play on Switch when it's here, and the friends in it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OnlineGameSheet(
    row: OnlineRow?,
    library: List<Game>,
    webIcons: ImageLoader?,
    iconUrl: (String) -> String,
    avatars: Map<String, Face>,
    names: Map<String, String>,
    /** The game the Switch is in now (normalized title id), if any. */
    playingTid: String?,
    canLaunch: Boolean,
    onPlay: (tid: String, name: String) -> Unit,
    onDismiss: () -> Unit,
) {
    if (row == null) return
    val own = library.firstOrNull { g -> NextendoParser.normalize(g.tid)?.let { it in row.titles } == true }
    val name = row.name.ifEmpty { own?.name ?: "Unknown game" }
    val inIt = playingTid != null && playingTid in row.titles
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Cards.Panel2) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp)
                .navigationBarsPadding()
                .testTag(OnlineSheetTags.SHEET),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                val shape = RoundedCornerShape(18.dp)
                val icon = Modifier.size(76.dp).halo(shape)
                if (own != null || webIcons == null) {
                    GameIcon(own?.tid ?: row.tid, name, icon, shape = shape, letterSize = 28.sp)
                } else {
                    WebIcon(iconUrl(row.tid), name, webIcons, icon)
                }
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val n = row.players
                    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        val live = n != null && n > 0
                        Box(Modifier.padding(end = 6.dp).size(8.dp).background(if (live) Cards.Green else Cards.Muted, CircleShape))
                        Text(
                            when {
                                n == null -> "Nextendo doesn't count this game"
                                n == 1 -> "1 player online on Nextendo"
                                else -> "$n players online on Nextendo"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (live) Cards.Green else Cards.Muted,
                        )
                    }
                }
            }

            if (own != null) {
                AccentButton(
                    when {
                        inIt -> "Playing now"
                        else -> "Play on Switch"
                    },
                    onClick = { onPlay(own.tid, own.name) },
                    enabled = canLaunch && !inIt,
                    modifier = Modifier.fillMaxWidth().padding(top = 20.dp).testTag(OnlineSheetTags.PLAY),
                    leading = { Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp)) },
                )
                if (!canLaunch) {
                    Text("Your Switch is offline", style = MaterialTheme.typography.bodySmall, color = Cards.Muted, modifier = Modifier.padding(top = 8.dp))
                }
            } else {
                Text("Not on this Switch", style = MaterialTheme.typography.bodyMedium, color = Cards.Muted, modifier = Modifier.padding(top = 16.dp))
            }

            SectionTitle("Friends in it", count = if (row.friends.isEmpty()) "" else row.friends.size.toString())
            if (row.friends.isEmpty()) {
                Text("None of your friends are in it right now.", style = MaterialTheme.typography.bodyMedium, color = Cards.Muted)
            } else {
                row.friends.forEachIndexed { i, f ->
                    GroupRow(first = i == 0, last = i == row.friends.lastIndex, dividerStart = 64.dp) {
                        FaceImage(avatars[f.id], f.name, Modifier.size(38.dp))
                        Column(Modifier.weight(1f)) {
                            Text(f.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val line = f.desc.ifBlank { friendActivity(f, names).orEmpty() }
                            if (line.isNotEmpty()) {
                                Text(line, style = MaterialTheme.typography.bodySmall, color = Cards.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            Text(
                "Nextendo shares how many people play, not who, so only your friends have names here.",
                style = MaterialTheme.typography.bodySmall,
                color = Cards.Muted,
                modifier = Modifier.padding(top = 14.dp),
            )
        }
    }
}
