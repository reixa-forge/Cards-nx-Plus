package dev.reixaforge.cardsnx.ui.online

import dev.reixaforge.cardsnx.data.NextendoParser
import dev.reixaforge.cardsnx.data.NextendoStatus
import dev.reixaforge.cardsnx.protocol.Friend
import dev.reixaforge.cardsnx.protocol.Game
import java.text.Collator

enum class OnlineFilter(val label: String) { Busy("Playing now"), Mine("My games"), All("All games") }

/**
 * One game on the Online screen. [tid] is the title to show (this Switch's own copy when it has
 * one, so its icon comes from the Switch); [owned] whether the Switch has any of [titles];
 * [players] Nextendo's count (null: Nextendo doesn't list the game); [friends] online in it now.
 */
data class OnlineRow(
    val tid: String,
    val name: String,
    val titles: List<String>,
    val players: Int?,
    val owned: Boolean,
    val friends: List<Friend>,
)

/** Every name a title id is known by: the Switch's library first, then Nextendo's. */
fun titleNames(status: NextendoStatus?, library: List<Game>): Map<String, String> {
    val out = HashMap<String, String>()
    status?.names?.forEach { (k, v) -> out[k] = v }
    status?.games?.forEach { g -> if (g.name.isNotEmpty()) g.titles.forEach { out[it] = g.name } }
    library.forEach { g -> NextendoParser.normalize(g.tid)?.let { if (g.name.isNotBlank()) out[it] = g.name } }
    return out
}

/**
 * Nextendo's games joined with the Switch's library and friends' presence, then filtered and sorted:
 * busiest first, then most friends, then by name. Friends' games Nextendo doesn't list are added
 * (with no count), so "Playing now" also works when the site can't be reached.
 */
fun onlineRows(status: NextendoStatus?, library: List<Game>, friends: List<Friend>, filter: OnlineFilter): List<OnlineRow> {
    val mine = library.mapNotNull { NextendoParser.normalize(it.tid) }.toSet()
    val names = titleNames(status, library)
    val playing = friends.filter { it.status != 0 }.distinctBy { it.id }
        .mapNotNull { f -> f.app?.let(NextendoParser::normalize)?.let { it to f } }
    val rows = ArrayList<OnlineRow>()
    val covered = HashSet<String>()
    status?.games?.forEach { g ->
        val own = g.titles.firstOrNull { it in mine }
        val tid = own ?: g.titles.first()
        val name = (own?.let { names[it] } ?: g.name).ifEmpty { g.titles.firstNotNullOfOrNull { names[it] }.orEmpty() }
        rows += OnlineRow(tid, name, g.titles, g.players, own != null, playing.filter { it.first in g.titles }.map { it.second })
        covered += g.titles
    }
    playing.filter { it.first !in covered }.groupBy { it.first }.forEach { (tid, list) ->
        val name = names[tid] ?: list.firstNotNullOfOrNull { it.second.game.ifBlank { null } }.orEmpty()
        rows += OnlineRow(tid, name, listOf(tid), null, tid in mine, list.map { it.second })
    }
    val collator = Collator.getInstance()
    return rows
        .filter {
            when (filter) {
                OnlineFilter.Busy -> (it.players ?: 0) > 0 || it.friends.isNotEmpty()
                OnlineFilter.Mine -> it.owned
                OnlineFilter.All -> true
            }
        }
        .sortedWith(
            compareByDescending<OnlineRow> { it.players ?: 0 }
                .thenByDescending { it.friends.size }
                .thenBy { it.name.isEmpty() }
                .thenComparator { a, b -> collator.compare(a.name, b.name) },
        )
}

/** The line under a game's name: who of your friends is in it, else whether you have it. */
fun onlineSubtitle(row: OnlineRow): String {
    val who = when (row.friends.size) {
        0 -> null
        1 -> "${row.friends[0].name} is playing"
        2 -> "${row.friends[0].name} and ${row.friends[1].name} are playing"
        else -> "${row.friends[0].name} and ${row.friends.size - 1} other friends are playing"
    }
    return who ?: if (row.owned) "On your Switch" else "Not on your Switch"
}
