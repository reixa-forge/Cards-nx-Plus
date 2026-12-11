package dev.reixaforge.cardsnx.ui.home

import dev.reixaforge.cardsnx.protocol.Game
import dev.reixaforge.cardsnx.ui.settings.isSettingsBackup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArrangeLogicTest {
    @Test
    fun my_order_first_then_by_name() {
        val games = listOf(Game("C", "zelda"), Game("A", "Animal"), Game("B", "Mario"), Game("A", "dup"))
        assertEquals(listOf("B", "A", "C"), inMyOrder(games, listOf("B", "X")).map { it.tid })
        assertEquals(listOf("A", "B", "C"), inMyOrder(games, emptyList()).map { it.tid })
    }

    @Test
    fun only_cardsnx_settings_restore() {
        assertTrue(isSettingsBackup("""{"style":4,"names":{}}""".toByteArray()))
        assertFalse(isSettingsBackup("""{"a":1}""".toByteArray()))
        assertFalse(isSettingsBackup("[1,2]".toByteArray()))
        assertFalse(isSettingsBackup("not json".toByteArray()))
        assertFalse(isSettingsBackup(ByteArray(0)))
    }
}
