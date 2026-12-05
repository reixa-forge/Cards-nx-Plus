package dev.reixaforge.cardsnx.ui

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import dev.reixaforge.cardsnx.data.AlbumStore
import dev.reixaforge.cardsnx.protocol.Pic
import dev.reixaforge.cardsnx.ui.album.AlbumTags
import dev.reixaforge.cardsnx.ui.album.DELETE_TEXT
import dev.reixaforge.cardsnx.ui.album.PhotoScale
import dev.reixaforge.cardsnx.ui.album.PhotoViewer
import dev.reixaforge.cardsnx.ui.album.ViewerDrag
import dev.reixaforge.cardsnx.ui.album.shareUri
import dev.reixaforge.cardsnx.ui.theme.CardsTheme
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalSharedTransitionApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class PhotoViewerTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val older = "20261202181500"
    private val newest = "20261203120000"
    private var closed = 0
    private val toasts = mutableListOf<String>()
    // The app's scope, which a save runs in (it outlives the viewer).
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun tearDown() = work.cancel()

    private fun album(): AlbumStore {
        val album = AlbumStore(File(tmp.root, "files"), Dispatchers.Unconfined)
        album.add(Pic("photo", older, byteArrayOf(1, 2, 3), "Zelda", false))
        album.add(Pic("photo", newest, byteArrayOf(4, 5, 6), "Zelda", false))
        runBlocking { album.flush() }
        return album
    }

    private fun show(album: AlbumStore, key: String = newest) {
        compose.setContent {
            CardsTheme {
                SharedTransitionLayout {
                    PhotoViewer(album, work, viewing = key, onPage = {}, onClose = { closed++ }, onToast = { toasts += it })
                }
            }
        }
        compose.waitForIdle()
    }

    private fun scaleOf(key: String) = compose.onNodeWithTag(AlbumTags.page(key)).fetchSemanticsNode().config[PhotoScale]
    private fun drag() = compose.onNodeWithTag(AlbumTags.VIEWER).fetchSemanticsNode().config[ViewerDrag]

    @Test
    fun viewing_a_photo_clears_its_new_dot() {
        val album = album()
        assertEquals(setOf(older, newest), album.fresh.value)
        show(album)
        assertEquals(setOf(older), album.fresh.value)
    }

    @Test
    fun pinch_at_scale_1_zooms_and_neither_moves_nor_closes() {
        val album = album()
        show(album)
        assertEquals(1f, scaleOf(newest))

        compose.onNodeWithTag(AlbumTags.VIEWER).performTouchInput {
            // The first finger lands and moves down far enough to start a close...
            down(0, center)
            moveBy(0, Offset(0f, 60f))
            // ...then the second finger comes: it is a pinch, spreading the fingers apart.
            down(1, center + Offset(80f, 60f))
            repeat(10) {
                updatePointerBy(0, Offset(-12f, 0f))
                updatePointerBy(1, Offset(12f, 0f))
                move()
            }
            up(1)
            up(0)
        }
        compose.waitForIdle()

        assertTrue("zoomed: ${scaleOf(newest)}", scaleOf(newest) > 1.5f)
        assertEquals(0f, drag())
        assertEquals(0, closed)
    }

    @Test
    fun fast_fling_down_closes() {
        val album = album()
        show(album)
        // Short (under the distance that closes by itself) but fast.
        compose.onNodeWithTag(AlbumTags.VIEWER).performTouchInput { swipe(center, center + Offset(0f, 150f), durationMillis = 40) }
        compose.waitForIdle()
        assertEquals(1, closed)
    }

    @Test
    fun slow_short_drag_springs_back() {
        val album = album()
        show(album)
        compose.onNodeWithTag(AlbumTags.VIEWER).performTouchInput { swipe(center, center + Offset(0f, 100f), durationMillis = 1_500) }
        compose.waitForIdle()
        assertEquals(0, closed)
        assertEquals(0f, drag())
    }

    @Test
    fun delete_asks_then_removes_from_this_phone() {
        val album = album()
        show(album)
        compose.onNodeWithTag(AlbumTags.DELETE).performClick()
        compose.onNodeWithText(DELETE_TEXT).assertIsDisplayed()
        compose.onNodeWithTag(AlbumTags.DELETE_CONFIRM).performClick()
        compose.waitForIdle()
        runBlocking { album.flush() }

        assertEquals(listOf(older), album.photos.value.map { it.key })
        assertFalse(File(tmp.root, "files/album/$newest.jpg").exists())
        assertEquals(1, closed)
    }

    @Test
    fun viewer_save_marks_the_photo_saved() {
        val album = album()
        show(album)
        compose.onNodeWithTag(AlbumTags.SAVE).performClick()
        compose.waitUntil(5_000) { album.photos.value.first { it.key == newest }.saved }
        compose.waitUntil(5_000) { toasts.isNotEmpty() }
        assertEquals(listOf("Saved to Pictures/CardsNX"), toasts)
        assertFalse(album.photos.value.first { it.key == older }.saved)
    }

    @Test
    fun shared_file_is_named_after_the_key() {
        val album = album()
        val photo = album.photos.value.first { it.key == newest }
        val uri = shareUri(RuntimeEnvironment.getApplication(), photo)
        assertEquals("CardsNX-$newest.jpg", uri.lastPathSegment)
        val copy = File(RuntimeEnvironment.getApplication().cacheDir, "share/CardsNX-$newest.jpg")
        assertArrayEquals(byteArrayOf(4, 5, 6), copy.readBytes())
    }
}
