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
    fun clear_deletes_photos_and_index_and_lets_the_keys_come_again() = runTest {
        val dir = tmp.newFolder()
        val store = AlbumStore(dir, Dispatchers.Unconfined)
        store.add(photo("20240101000000"))
        store.add(photo("20240201000000"))
        store.flush()
        assertEquals(2, store.photos.value.size)
        assertTrue(java.io.File(dir, "album/20240101000000.json").exists())

        store.clear()
        assertTrue(store.photos.value.isEmpty())
        assertTrue(store.fresh.value.isEmpty())
        assertTrue(java.io.File(dir, "album").walkTopDown().none { it.isFile })
        assertTrue(AlbumStore(dir, Dispatchers.Unconfined).photos.value.isEmpty())

        store.add(photo("20240101000000"))
        store.flush()
        assertEquals(listOf("20240101000000"), store.photos.value.map { it.key })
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

    @Test
    fun new_photos_are_fresh_until_seen_or_saved_and_older_ones_are_not() = runTest {
        val dir = tmp.newFolder()
        val store = AlbumStore(dir, Dispatchers.Unconfined)
        val told = mutableListOf<String>()
        store.onNew = { told += it.key }
        store.add(photo("20240201000000"))
        store.add(photo("20240301000000"))
        // Older than the oldest held: it came from "Load older", so it is not new (as on the page).
        store.add(photo("20240101000000"))
        store.flush()
        assertEquals(setOf("20240201000000", "20240301000000"), store.fresh.value)
        assertEquals(listOf("20240201000000", "20240301000000"), told)

        store.markSeen("20240301000000")
        assertEquals(setOf("20240201000000"), store.fresh.value)
        store.markSaved(listOf("20240201000000"))
        store.flush()
        assertTrue(store.fresh.value.isEmpty())

        // Fresh is about this run only; a restart starts with none.
        assertTrue(AlbumStore(dir, Dispatchers.Unconfined).fresh.value.isEmpty())
    }

    @Test
    fun saved_flag_is_kept_on_disk() = runTest {
        val dir = tmp.newFolder()
        val store = AlbumStore(dir, Dispatchers.Unconfined)
        store.add(photo("20240101000000", video = true))
        store.add(photo("20240201000000"))
        store.markSaved(listOf("20240101000000"))
        store.flush()
        assertEquals(listOf(false, true), store.photos.value.map { it.saved })

        val again = AlbumStore(dir, Dispatchers.Unconfined)
        again.flush()
        assertEquals(listOf(false, true), again.photos.value.map { it.saved })
        // The rest of the metadata survived the rewrite.
        assertEquals(listOf(false, true), again.photos.value.map { it.video })
        assertEquals(listOf("Zelda", "Zelda"), again.photos.value.map { it.game })
    }

    @Test
    fun remove_deletes_files_and_lets_the_photo_come_again() = runTest {
        val dir = tmp.newFolder()
        val store = AlbumStore(dir, Dispatchers.Unconfined)
        store.add(photo("20240101000000"))
        store.add(photo("20240201000000"))
        store.flush()

        store.remove("20240201000000")
        store.flush()
        assertEquals(listOf("20240101000000"), store.photos.value.map { it.key })
        assertFalse(java.io.File(dir, "album/20240201000000.jpg").exists())
        assertFalse(java.io.File(dir, "album/20240201000000.json").exists())
        assertFalse("20240201000000" in store.fresh.value)

        // Sent again by the Switch: it is taken in again.
        store.add(photo("20240201000000", bytes = byteArrayOf(7)))
        store.flush()
        assertEquals(listOf("20240201000000", "20240101000000"), store.photos.value.map { it.key })
        assertArrayEquals(byteArrayOf(7), java.io.File(dir, "album/20240201000000.jpg").readBytes())
    }
}
