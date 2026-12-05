package dev.reixaforge.cardsnx.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NextendoTest {
    private val mk = "0100152000022000"
    private val smash = "01006A800016E000"
    private val scarlet = "0100A3D008C5C000"
    private val violet = "01008F6008C5E000"

    private val site = """
        {"counts":{"$mk":19,"01006a800016e000":58,"$scarlet":17,"$violet":17,"0":5,"zz":3,"0100000000001000":"x"},
         "noms":{"$mk":"Mario Kart 8 Deluxe","$smash":"Super Smash Bros. Ultimate"},
         "jeux":[{"nom":"Pokémon Scarlet / Violet","joueurs":1,"titres":["$scarlet","$violet"]},
                 {"nom":"","joueurs":2,"titres":["$mk"]},
                 {"nom":"No titles","joueurs":2,"titres":[]}]}
    """.trimIndent()

    @Test
    fun parses_like_home() {
        val s = NextendoParser.parse(site, """{"counts":{"$mk":99,"0100F2C0115B6000":4}}""", emptyMap())!!
        // A shared game takes the larger of its titles' counts, not the sum (or the row's own).
        val poke = s.games.first { it.name.startsWith("Pokémon") }
        assertEquals(17, poke.players)
        assertEquals(listOf(scarlet, violet), poke.titles)
        // The catalogue only adds titles the site didn't count.
        assertEquals(19, s.counts[mk])
        assertEquals(4, s.counts["0100F2C0115B6000"])
        // Counted titles outside the list become their own game, named from `noms` when it can.
        assertEquals("Mario Kart 8 Deluxe", s.games.first { mk in it.titles }.name)
        assertEquals(58, s.games.first { smash in it.titles }.players)
        assertEquals("", s.games.first { "0100F2C0115B6000" in it.titles }.name)
        assertEquals(17 + 19 + 58 + 4, s.players)
        assertEquals(s.games.first { violet in it.titles }, s.gameOf(violet.lowercase()))
    }

    @Test
    fun own_pages() {
        val own = mapOf(
            "/game-stats/jamboree" to """{"online":true,"connected":3}""",
            "/game-stats/stardew" to """{"online":false,"connected":9}""", // needs online: left out
            "/game-stats/uno-count" to """{"connected":7}""",
            "/game-stats/kirby" to "not json",
        )
        val s = NextendoParser.parse(null, null, own)!!
        assertEquals(3, s.counts["0100965017338000"])
        assertEquals(7, s.counts["0100B6E012EBE000"])
        assertNull(s.counts["0100E65002BB8000"])
        assertEquals("Super Mario Party Jamboree", s.gameOf("0100965017338000")!!.name)
    }

    @Test
    fun nothing_readable_is_null() {
        assertNull(NextendoParser.parse(null, "<html>", mapOf("/game-stats/sm3dw" to null)))
        assertEquals(0, NextendoParser.parse("{}", null, emptyMap())!!.games.size)
    }

    @Test
    fun normalize() {
        assertEquals("0100152000022000", NextendoParser.normalize(" 100152000022000 "))
        assertNull(NextendoParser.normalize("0"))
        assertNull(NextendoParser.normalize("hello"))
        assertNull(NextendoParser.normalize("1" + "0".repeat(16)))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun model_keeps_old_status_on_failure_and_throttles() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        var clock = 1_000L
        var calls = 0
        var answer: NextendoStatus? = NextendoStatus(emptyList(), mapOf(mk to 1), emptyMap())
        val m = OnlineModel({ calls++; answer }, scope, now = { clock })
        m.refresh()
        assertTrue(m.state.value.loading)
        scope.advanceUntilIdle()
        assertEquals(1, calls)
        assertEquals(1_000L, m.state.value.updatedMs)
        clock += 5_000
        m.refresh() // too soon
        scope.advanceUntilIdle()
        assertEquals(1, calls)
        clock += 30_000
        answer = null
        m.refresh()
        scope.advanceUntilIdle()
        assertEquals(2, calls)
        assertTrue(m.state.value.failed)
        assertEquals(mapOf(mk to 1), m.state.value.status!!.counts)
        m.refresh() // after a failure: tries again at once
        scope.advanceUntilIdle()
        assertEquals(3, calls)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun model_one_fetch_at_a_time() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val gate = CompletableDeferred<NextendoStatus?>()
        var calls = 0
        val m = OnlineModel({ calls++; gate.await() }, scope)
        m.refresh(); scope.testScheduler.runCurrent(); m.refresh(); scope.testScheduler.runCurrent()
        assertEquals(1, calls)
        gate.complete(null)
        scope.advanceUntilIdle()
        assertFalse(m.state.value.loading)
    }
}
