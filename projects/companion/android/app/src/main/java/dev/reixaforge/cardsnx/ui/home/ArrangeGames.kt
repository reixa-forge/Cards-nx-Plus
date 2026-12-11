package dev.reixaforge.cardsnx.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.reixaforge.cardsnx.protocol.Game
import dev.reixaforge.cardsnx.ui.components.AccentButton
import dev.reixaforge.cardsnx.ui.components.GameIcon
import dev.reixaforge.cardsnx.ui.components.GroupRow
import dev.reixaforge.cardsnx.ui.components.SoftButton
import dev.reixaforge.cardsnx.ui.theme.Cards

object ArrangeTags {
    const val LIST = "arrangeList"
    const val SAVE = "arrangeSave"
    const val NAME = "renameField"
    const val RENAME = "renameConfirm"
    fun up(tid: String) = "up-$tid"
    fun down(tid: String) = "down-$tid"
}

/**
 * The games in the Switch's My order: saved ids first in their order, the rest after by name (as
 * CardsNX lists them). Games the order holds that the phone doesn't know are left out.
 */
internal fun inMyOrder(games: List<Game>, order: List<String>): List<Game> {
    val at = order.withIndex().associate { (i, tid) -> tid to i }
    return games.distinctBy { it.tid }.sortedWith(
        compareBy<Game> { at[it.tid] ?: Int.MAX_VALUE }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
    )
}

/**
 * Arrange: the games in the Switch's My order, each moved with ↑ ↓ (or to the top), then Save sends
 * the new order (CardsNX shows the Games page in My order from then on).
 */
@Composable
internal fun ArrangeGames(games: List<Game>, order: List<String>, onSave: (List<String>) -> Unit, onCancel: () -> Unit) {
    val list = remember(games, order) { mutableStateListOf<Game>().apply { addAll(inMyOrder(games, order)) } }
    var changed by remember(games, order) { mutableStateOf(false) }
    fun move(from: Int, to: Int) {
        if (from == to || to !in list.indices) return
        list.add(to, list.removeAt(from))
        changed = true
    }
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxSize()
                .background(Cards.Night)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Arrange your games", style = MaterialTheme.typography.titleLarge)
            Text(
                "The order your Switch's Games page shows them in (My order).",
                style = MaterialTheme.typography.bodyMedium,
                color = Cards.Muted,
            )
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().testTag(ArrangeTags.LIST),
                contentPadding = PaddingValues(vertical = 4.dp),
            ) {
                itemsIndexed(list, key = { _, g -> g.tid }) { i, g ->
                    GroupRow(first = i == 0, last = i == list.lastIndex, modifier = Modifier.animateItem(), dividerStart = 62.dp) {
                        Text("${i + 1}", style = MaterialTheme.typography.labelMedium, color = Cards.Muted, modifier = Modifier.size(width = 22.dp, height = 18.dp))
                        GameIcon(g.tid, g.name, Modifier.size(36.dp), letterSize = 14.sp)
                        Text(g.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        IconButton(onClick = { move(i, 0) }, enabled = i > 0) {
                            Icon(Icons.Rounded.VerticalAlignTop, contentDescription = "Move ${g.name} to the top", tint = if (i > 0) Cards.Muted else Cards.Line)
                        }
                        IconButton(onClick = { move(i, i - 1) }, enabled = i > 0, modifier = Modifier.testTag(ArrangeTags.up(g.tid))) {
                            Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Move ${g.name} up", tint = if (i > 0) Cards.Ink else Cards.Line)
                        }
                        IconButton(onClick = { move(i, i + 1) }, enabled = i < list.lastIndex, modifier = Modifier.testTag(ArrangeTags.down(g.tid))) {
                            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Move ${g.name} down", tint = if (i < list.lastIndex) Cards.Ink else Cards.Line)
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                SoftButton("Cancel", onClick = onCancel, modifier = Modifier.weight(1f))
                AccentButton(
                    "Save on Switch",
                    onClick = { onSave(list.map { it.tid }) },
                    modifier = Modifier.weight(1f).testTag(ArrangeTags.SAVE),
                    enabled = changed,
                )
            }
        }
    }
}

/** Rename a game on the Switch; empty (or its own name) gives it its own name back. */
@Composable
internal fun RenameGame(game: Game, onDone: (String) -> Unit, onCancel: () -> Unit) {
    val own = game.own.ifEmpty { game.name }
    var text by remember(game.tid) { mutableStateOf(game.name) }
    val name = text.trim()
    val ok = name != game.name
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = Cards.Panel2,
        shape = Cards.CardShape,
        title = { Text("Rename $own", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(64) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag(ArrangeTags.NAME),
                )
                Text("Leave it empty for its own name.", style = MaterialTheme.typography.bodyMedium, color = Cards.Muted)
            }
        },
        confirmButton = {
            TextButton(onClick = { onDone(if (name == own) "" else name) }, enabled = ok, modifier = Modifier.testTag(ArrangeTags.RENAME)) {
                Text("Rename", color = if (ok) Cards.Teal else Cards.Muted, style = MaterialTheme.typography.labelLarge)
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text("Cancel", color = Cards.Muted, style = MaterialTheme.typography.labelLarge) }
        },
    )
}
