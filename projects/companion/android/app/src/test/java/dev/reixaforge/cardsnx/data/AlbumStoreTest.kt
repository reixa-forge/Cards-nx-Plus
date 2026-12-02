package dev.reixaforge.cardsnx.data

import dev.reixaforge.cardsnx.protocol.Pic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AlbumStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun photo(key: String, game: String? = "Zelda", video: Boolean = false, bytes: ByteArray = byteArrayOf(1, 2, 3)) =
        Pic("photo", key, bytes, game, video)

    @Test
    fun photos_newest_first_and_deduped() = runTest {
        val dir = tmp.newFolder()
        val store = AlbumStore(dir, Dispatchers.Unconfined)
        store.add(photo("20240101000000"))
        store.add(photo("20240301000000", video = true))
        store.add(photo("20240201000000", game = null))
        store.add(photo("20240301000000", game = "Other", bytes = byteArrayOf(9)))
        store.flush()

        val photos = store.photos.value
        assertEquals(listOf("20240301000000", "20240201000000", "20240101000000"), photos.map { it.key })
        assertEquals(listOf(true, false, false), photos.map { it.video })
        assertEquals(listOf("Zelda", "", "Zelda"), photos.map { it.game })
        assertEquals(java.io.File(dir, "album/20240301000000.jpg"), photos[0].file)
        assertArrayEquals(byteArrayOf(1, 2, 3), photos[0].file.readBytes())

        // A new store (app restart) sees the same album, including the game and video flag.
        val again = AlbumStore(dir, Dispatchers.Unconfined)
        assertEquals(photos, again.photos.value)
        again.add(photo("20240101000000"))
        again.flush()
        assertEquals(3, again.photos.value.size)
    }

    @Test
    fun keys_that_are_not_file_names_are_refused() = runTest {
        val dir = tmp.newFolder()
        val store = AlbumStore(dir, Dispatchers.Unconfined)
        store.add(photo("../evil"))
        store.add(photo(""))
        store.add(photo("a/b"))
        store.flush()
        assertTrue(store.photos.value.isEmpty())
        assertFalse(java.io.File(dir, "evil.jpg").exists())
    }

    @Test
    fun album_keeps_only_the_newest_max_photos() = runTest {
        val dir = tmp.newFolder()
        val store = AlbumStore(dir, Dispatchers.Unconfined, max = 2)
        store.add(photo("20240101000000"))
        store.add(photo("20240102000000"))
        store.add(photo("20240103000000"))
        store.flush()
        assertEquals(listOf("20240103000000", "20240102000000"), store.photos.value.map { it.key })
        assertFalse(java.io.File(dir, "album/20240101000000.jpg").exists())
        assertFalse(java.io.File(dir, "album/20240101000000.json").exists())
        assertTrue(java.io.File(dir, "album/20240103000000.jpg").exists())

        // Also when an older album is found on disk.
        val smaller = AlbumStore(dir, Dispatchers.Unconfined, max = 1)
        smaller.flush()
        assertEquals(listOf("20240103000000"), smaller.photos.value.map { it.key })
        assertFalse(java.io.File(dir, "album/20240102000000.jpg").exists())
    }
}
