package dev.reixaforge.cardsnx.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

class PicAssemblerTest {
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0x10, 'J'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte())

    private fun parts(n: Int, kind: String = "photo", key: String = "k1", game: String? = null, video: Boolean = false): List<PicPart> {
        val text = Base64.getEncoder().encodeToString(jpeg)
        // chunk sizes are multiples of 4 like the daemon's
        val size = ((text.length + n - 1) / n + 3) / 4 * 4
        val chunks = text.chunked(size)
        assertEquals(n, chunks.size)
        return chunks.mapIndexed { i, d -> PicPart(kind, key, i, n, d, game, video) }
    }

    @Test
    fun pic_reassembles_out_of_order() {
        val asm = PicAssembler()
        val p = parts(3, game = "Super Mario Odyssey", video = true)
        assertNull(asm.add(p[2]))
        assertNull(asm.add(p[0]))
        val pic = asm.add(p[1])
        assertNotNull(pic)
        assertEquals("photo", pic!!.kind)
        assertEquals("k1", pic.key)
        assertEquals("Super Mario Odyssey", pic.game)
        assertEquals(true, pic.video)
        assertArrayEquals(jpeg, pic.jpeg)
    }

    @Test
    fun single_part_picture_completes_at_once() {
        val pic = PicAssembler().add(parts(1, kind = "avatar", key = "me")[0])
        assertArrayEquals(jpeg, pic!!.jpeg)
        assertNull(pic.game)
    }

    @Test
    fun pic_duplicate_and_bad_base64() {
        val asm = PicAssembler()
        val p = parts(2)
        assertNull(asm.add(p[0]))
        assertNull(asm.add(p[0])) // duplicate: ignored, still waiting
        assertNull(asm.add(p[0]))
        assertArrayEquals(jpeg, asm.add(p[1])!!.jpeg)

        // bad base64: dropped, no throw, and a later good copy works from scratch
        val bad = PicAssembler()
        assertNull(bad.add(PicPart("photo", "b", 0, 2, "@@@@", null, false)))
        assertNull(bad.add(PicPart("photo", "b", 1, 2, "!!!!", null, false)))
        val q = parts(2, key = "b")
        assertNull(bad.add(q[0]))
        assertArrayEquals(jpeg, bad.add(q[1])!!.jpeg)

        // out-of-range part numbers never throw
        assertNull(PicAssembler().add(PicPart("photo", "r", 5, 2, "AAAA", null, false)))
        assertNull(PicAssembler().add(PicPart("photo", "r", 0, 0, "AAAA", null, false)))
    }

    @Test
    fun entry_restarts_when_parts_changes() {
        val asm = PicAssembler()
        val old = parts(2)
        assertNull(asm.add(old[0]))
        val fresh = parts(3)
        assertNull(asm.add(fresh[0]))
        assertNull(asm.add(fresh[1]))
        assertArrayEquals(jpeg, asm.add(fresh[2])!!.jpeg)
    }

    @Test
    fun keeps_at_most_16_incomplete_entries() {
        val asm = PicAssembler()
        for (i in 0 until 17) assertNull(asm.add(parts(2, key = "e$i")[0]))
        // e0 was evicted: its second part alone cannot finish it
        assertNull(asm.add(parts(2, key = "e0")[1]))
        // e1 .. e16 are still there
        assertNotNull(asm.add(parts(2, key = "e16")[1]))
    }
}
