package dev.reixaforge.cardsnx.ui.friends

import dev.reixaforge.cardsnx.protocol.Friend
import java.text.Collator

/** One game and the friends in it now. [name] may be empty when nobody knows the game's name. */
data class PlayingGroup(val app: String, val name: String, val friends: List<Friend>)

/** The game's name: the Switch's, else [names] (title id, upper case, to name), else empty. */
fun gameNameOf(f: Friend, names: Map<String, String> = emptyMap()): String =
    f.game.ifBlank { f.app?.let { names[it.uppercase()] }.orEmpty() }

/**
 * Online friends by game: the busiest first, then by name (unnamed last). Friends keep the order
 * they come in. Offline friends and those with no game are left out.
 */
fun playingNow(friends: List<Friend>, names: Map<String, String> = emptyMap()): List<PlayingGroup> {
    val collator = Collator.getInstance()
    return friends
        .filter { it.status != 0 && !it.app.isNullOrBlank() }
        .distinctBy { it.id }
        .groupBy { it.app!!.uppercase() }
        .map { (app, list) -> PlayingGroup(app, list.firstNotNullOfOrNull { gameNameOf(it, names).ifBlank { null } }.orEmpty(), list) }
        .sortedWith(
            compareByDescending<PlayingGroup> { it.friends.size }
                .thenBy { it.name.isEmpty() }
                .thenComparator { a, b -> collator.compare(a.name, b.name) },
        )
}

/** A friend's status line: their game when they're in one. */
fun friendActivity(f: Friend, names: Map<String, String> = emptyMap()): String? {
    if (f.status == 0) return null
    val game = gameNameOf(f, names)
    return when {
        game.isNotEmpty() -> "Playing $game"
        !f.app.isNullOrBlank() -> "Playing a game"
        f.status == 2 -> "Playing online"
        else -> "Online"
    }
}
