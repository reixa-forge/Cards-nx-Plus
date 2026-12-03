package dev.reixaforge.cardsnx.ui

import android.content.ContentResolver
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.connection.SwitchLink
import dev.reixaforge.cardsnx.data.AlbumStore
import dev.reixaforge.cardsnx.data.DiskCache
import dev.reixaforge.cardsnx.data.Photo
import dev.reixaforge.cardsnx.data.SwitchRepository
import dev.reixaforge.cardsnx.protocol.AlbumBefore
import dev.reixaforge.cardsnx.protocol.Command
import dev.reixaforge.cardsnx.protocol.Pic
import dev.reixaforge.cardsnx.protocol.SwitchMessage
import dev.reixaforge.cardsnx.ui.album.AlbumRoute
import dev.reixaforge.cardsnx.ui.album.AlbumTags
import dev.reixaforge.cardsnx.ui.album.SaveResult
import dev.reixaforge.cardsnx.ui.album.savePhoto
import dev.reixaforge.cardsnx.ui.theme.CardsTheme
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A link that never reaches a Switch, recording what the UI sends. */
private class AlbumFakeLink(initial: LinkState) : SwitchLink {
    override val state = MutableStateFlow(initial)
    override val messages = MutableSharedFlow<SwitchMessage>(extraBufferCapacity = 8)
    val sent = mutableListOf<Command>()

    override fun send(cmd: Command): Boolean {
        if (state.value !is LinkState.Online) return false
        sent += cmd
        return true
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class AlbumScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After fun tearDown() = scope.cancel()

    private val keys = listOf("20261201093000", "20261202181500", "20261203120000")

    private fun repoWith(link: SwitchLink, max: Int = 600, photoKeys: List<String> = keys): SwitchRepository {
        val album = AlbumStore(File(tmp.root, "files"), Dispatchers.Unconfined, max)
        for (k in photoKeys) album.add(Pic("photo", k, byteArrayOf(1, 2, 3), "Zelda", k == photoKeys.last()))
        return SwitchRepository(link, DiskCache(File(tmp.root, "cache"), Dispatchers.Unconfined), album, scope, Dispatchers.Unconfined)
    }

    private fun waitForTiles(count: Int) {
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(AlbumTags.TILE, useUnmergedTree = true).fetchSemanticsNodes().size >= count }
    }

    @Test
    fun album_load_older_sends_before_oldest() {
        val link = AlbumFakeLink(LinkState.Online("192.168.1.37"))
        val repo = repoWith(link)
        compose.setContent { CardsTheme { AlbumRoute(repository = repo, link = link) } }

        waitForTiles(3)
        compose.onNodeWithTag(AlbumTags.GRID).performScrollToNode(hasTestTag(AlbumTags.LOAD_OLDER))
        compose.onNodeWithTag(AlbumTags.LOAD_OLDER).performClick()
        compose.waitForIdle()
        // Newest first, so the oldest held is the last one: the Switch is asked for what came before it.
        assertEquals(listOf<Command>(AlbumBefore("20261201093000")), link.sent)
    }

    @Test
    fun load_older_is_gone_at_the_cap() {
        // At the cap, older photos would be trimmed right away: no button to ask for them.
        val link = AlbumFakeLink(LinkState.Online("192.168.1.37"))
        val repo = repoWith(link, max = 2)
        compose.setContent { CardsTheme { AlbumRoute(repository = repo, link = link) } }

        waitForTiles(2)
        compose.onNodeWithTag(AlbumTags.GRID).performScrollToNode(hasTestTag(AlbumTags.AT_CAP))
        compose.onNodeWithTag(AlbumTags.LOAD_OLDER).assertDoesNotExist()
        assertEquals(emptyList<Command>(), link.sent)
    }

    @Test
    fun save_writes_to_mediastore() {
        val context = RuntimeEnvironment.getApplication()
        val jpeg = ByteArray(2048) { (it * 31).toByte() }
        val file = File(tmp.root, "20261203120000.jpg").apply { writeBytes(jpeg) }
        val photo = Photo("20261203120000", file, "Zelda", false)

        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val resolver = shadowOf(context.contentResolver as ContentResolver)
        // The shadow answers the first insert with <collection>/1.
        val written = ByteArrayOutputStream()
        resolver.registerOutputStream(Uri.parse("$collection/1"), written)

        assertEquals(SaveResult.Saved, savePhoto(context, photo))

        val insert = resolver.insertStatements.single()
        assertEquals(collection, insert.uri)
        val values = insert.contentValues
        assertEquals("20261203120000.jpg", values.getAsString(MediaStore.Images.Media.DISPLAY_NAME))
        assertEquals("image/jpeg", values.getAsString(MediaStore.Images.Media.MIME_TYPE))
        assertEquals("Pictures/CardsNX", values.getAsString(MediaStore.Images.Media.RELATIVE_PATH))
        assertEquals(1, values.getAsInteger(MediaStore.Images.Media.IS_PENDING))
        assertArrayEquals(jpeg, written.toByteArray())
        // Published once the bytes are in.
        val update = resolver.updateStatements.single()
        assertEquals(Uri.parse("$collection/1"), update.uri)
        assertEquals(0, update.contentValues.getAsInteger(MediaStore.Images.Media.IS_PENDING))
    }
}
