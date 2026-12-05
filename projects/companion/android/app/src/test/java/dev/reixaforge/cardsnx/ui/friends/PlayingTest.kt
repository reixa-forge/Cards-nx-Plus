package dev.reixaforge.cardsnx.ui.friends

import dev.reixaforge.cardsnx.protocol.Friend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayingTest {
    private val splat = "0100C2500FC20000"
    private val mk = "0100152000022000"

    @Test
    fun groups_online_friends_by_game_busiest_first() {
        val friends = listOf(
            Friend("1", "Amy", 1, 0, false, mk, "Mario Kart 8 Deluxe"),
            Friend("2", "Bob", 2, 0, false, splat, "Splatoon 3"),
            Friend("3", "Cat", 2, 0, false, splat.lowercase(), ""),
            Friend("4", "Dan", 0, 0, false, mk, "Mario Kart 8 Deluxe"), // offline: left out
            Friend("5", "Eve", 1, 0, false), // online, no game
            Friend("2", "Bob", 2, 0, false, splat, "Splatoon 3"), // duplicate
        )
        val groups = playingNow(friends)
        assertEquals(listOf(splat, mk), groups.map { it.app })
        assertEquals(listOf("Bob", "Cat"), groups[0].friends.map { it.name })
        assertEquals("Splatoon 3", groups[0].name)
        assertEquals(listOf("Amy"), groups[1].friends.map { it.name })
    }

    @Test
    fun unknown_game_uses_names_then_sorts_last() {
        val unknown = "01000000000AA000"
        val friends = listOf(
            Friend("1", "Amy", 1, 0, false, unknown),
            Friend("2", "Bob", 1, 0, false, mk, "Mario Kart 8 Deluxe"),
        )
        assertEquals(listOf(mk, unknown), playingNow(friends).map { it.app })
        assertEquals("", playingNow(friends)[1].name)
        val named = playingNow(friends, mapOf(unknown to "Tetris 99"))
        assertEquals(listOf(mk, unknown), named.map { it.app })
        assertEquals("Tetris 99", named.first { it.app == unknown }.name)
    }

    @Test
    fun activity_line() {
        assertEquals("Playing Splatoon 3", friendActivity(Friend("1", "a", 2, 0, false, splat, "Splatoon 3")))
        assertEquals("Playing Tetris 99", friendActivity(Friend("1", "a", 1, 0, false, "0100ABC", ""), mapOf("0100ABC" to "Tetris 99")))
        assertEquals("Playing a game", friendActivity(Friend("1", "a", 1, 0, false, "0100ABC")))
        assertEquals("Playing online", friendActivity(Friend("1", "a", 2, 0, false)))
        assertEquals("Online", friendActivity(Friend("1", "a", 1, 0, false)))
        assertNull(friendActivity(Friend("1", "a", 0, 0, false, splat, "Splatoon 3")))
    }
}
