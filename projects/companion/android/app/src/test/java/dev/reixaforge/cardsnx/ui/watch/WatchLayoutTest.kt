package dev.reixaforge.cardsnx.ui.watch

import org.junit.Assert.assertEquals
import org.junit.Test

class WatchLayoutTest {
    private val ratio = 1280f / 720

    @Test
    fun fill_covers_a_wide_phone_cutting_top_and_bottom() {
        // 20:9 in landscape: as wide as the screen, taller than it.
        assertEquals(2400 to 1350, coverSize(2400, 1080, ratio))
    }

    @Test
    fun fill_covers_a_narrow_screen_cutting_the_sides() {
        // 4:3 (a tablet): as tall as the screen, wider than it.
        assertEquals(2133 to 1200, coverSize(1600, 1200, ratio))
    }

    @Test
    fun fill_on_a_16_by_9_screen_is_the_screen() {
        assertEquals(1920 to 1080, coverSize(1920, 1080, ratio))
        assertEquals(0 to 0, coverSize(0, 0, ratio))
    }
}
