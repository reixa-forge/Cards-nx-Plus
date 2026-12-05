package dev.reixaforge.cardsnx.ui.online

import dev.reixaforge.cardsnx.data.NextendoGame
import dev.reixaforge.cardsnx.data.NextendoStatus
import dev.reixaforge.cardsnx.protocol.Friend
import dev.reixaforge.cardsnx.protocol.Game
import org.junit.Assert.assertEquals
import org.junit.Test

class OnlineRowsTest {
    private val mk = "0100152000022000"
    private val smash = "01006A800016E000"
    private val scarlet = "0100A3D008C5C000"
    private val violet = "01008F6008C5E000"
    private val tetris = "0100E8E00E0EE000"

    private val status = NextendoStatus(
        listOf(
            NextendoGame("Super Smash Bros. Ultimate", 58, listOf(smash)),
            NextendoGame("Mario Kart 8 Deluxe", 19, listOf(mk)),
            NextendoGame("Pokémon Scarlet / Violet", 17, listOf(scarlet, violet)),
            NextendoGame("", 0, listOf("0100000000AAA000")),
        ),
        emptyMap(),
        emptyMap(),
    )
    private val library = listOf(Game(mk.lowercase(), "MK8 (mine)"), Game(violet, "Pokémon Violet"))
    private val friends = listOf(
        Friend("1", "Amy", 2, 0, false, violet),
        Friend("2", "Bob", 1, 0, false, tetris, "Tetris 99"),
        Friend("3", "Cat", 0, 0, false, mk), // offline
    )

    @Test
    fun busy_lists_counted_games_and_friends_games() {
        val rows = onlineRows(status, library, friends, OnlineFilter.Busy)
        assertEquals(listOf(smash, mk, violet, tetris), rows.map { it.tid })
        val poke = rows[2]
        assertEquals("Pokémon Violet", poke.name) // this Switch's copy and name
        assertEquals(true, poke.owned)
        assertEquals(listOf("Amy"), poke.friends.map { it.name })
        assertEquals(null, rows[3].players)
        assertEquals("Tetris 99", rows[3].name)
        assertEquals("Amy is playing", onlineSubtitle(poke))
        assertEquals("Not on your Switch", onlineSubtitle(rows[0]))
        assertEquals("On your Switch", onlineSubtitle(rows[1]))
    }

    @Test
    fun mine_and_all() {
        assertEquals(listOf(mk, violet), onlineRows(status, library, friends, OnlineFilter.Mine).map { it.tid })
        val all = onlineRows(status, library, friends, OnlineFilter.All)
        assertEquals(5, all.size)
        assertEquals("0100000000AAA000", all.last().tid) // no count, no name: last
    }

    @Test
    fun without_nextendo_friends_still_show() {
        val rows = onlineRows(null, library, friends, OnlineFilter.Busy)
        assertEquals(setOf(violet, tetris), rows.map { it.tid }.toSet())
    }

    @Test
    fun subtitle_many() {
        val f = (1..4).map { Friend("$it", "F$it", 1, 0, false, mk) }
        assertEquals("F1 and F2 are playing", onlineSubtitle(OnlineRow(mk, "", listOf(mk), 1, false, f.take(2))))
        assertEquals("F1 and 3 other friends are playing", onlineSubtitle(OnlineRow(mk, "", listOf(mk), 1, false, f)))
    }
}
