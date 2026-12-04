package dev.reixaforge.cardsnx.data

import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FilesModelTest {
    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope
    private lateinit var model: FilesModel
    private val target = MemoryTarget()
    private var paired = true

    /** Files kept in memory; what was committed and aborted. */
    class MemoryTarget : DownloadTarget {
        val committed = mutableMapOf<String, ByteArray>()
        val aborted = mutableListOf<String>()
        var fail = false
        override fun open(name: String, size: Long): DownloadSink? {
            if (fail) return null
            val out = ByteArrayOutputStream()
            return DownloadSink(out, commit = { committed[name] = out.toByteArray(); "Download/CardsNX" }, abort = { aborted += name })
        }
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val client = OkHttpClient.Builder().readTimeout(2, TimeUnit.SECONDS).build()
        val files = SwitchFiles({ client }, Dispatchers.IO, port = server.port, retryDelayMs = 1)
        model = FilesModel(files, { if (paired) server.hostName to "k" else null }, scope, target, Dispatchers.IO)
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

    private fun page(vararg entries: String) =
        MockResponse().setBody("""{"path":"/","entries":[${entries.joinToString(",")}],"next":null}""")

    /** The next notice, listened for from now on (they are not replayed). */
    private fun CoroutineScope.nextNotice() = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { model.notices.first() } }

    private suspend fun settled(path: String): FolderState = withTimeout(5_000) {
        model.folder.first { it.path == path && it.state != FolderState.Loading }.state
    }

    @Test
    fun opensFoldersAndGoesUp() = runBlocking {
        server.enqueue(page("""{"name":"switch","dir":true,"size":0,"mtime":0}"""))
        model.open("/")
        val root = settled("/") as FolderState.Ready
        assertEquals(listOf("switch"), root.entries.map { it.name })

        server.enqueue(page("""{"name":"a.nro","dir":false,"size":3,"mtime":0}"""))
        model.open("/switch")
        assertEquals("a.nro", (settled("/switch") as FolderState.Ready).entries.single().name)
        assertEquals("/switch", server.takeRequest().let { server.takeRequest() }.requestUrl!!.queryParameter("path"))

        server.enqueue(page())
        assertTrue(model.up())
        assertTrue(settled("/") is FolderState.Ready)
        assertFalse(model.up()) // the top: the screen closes
    }

    @Test
    fun folderErrors() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(403))
        model.open("/")
        assertEquals(FolderState.Failed(SdError.WrongKey), settled("/"))
        paired = false
        model.reload()
        assertEquals(FolderState.Failed(SdError.Network), settled("/"))
    }

    @Test
    fun downloadsToTheTarget() = runBlocking {
        server.enqueue(page("""{"name":"x.bin","dir":false,"size":5,"mtime":0}"""))
        model.open("/")
        val entry = (settled("/") as FolderState.Ready).entries.single()
        server.enqueue(MockResponse().setBody("hello"))
        val notice = nextNotice()
        assertTrue(model.startDownload(entry))
        assertEquals("Saved x.bin to Download/CardsNX", notice.await())
        assertArrayEquals("hello".toByteArray(), target.committed["x.bin"])
        withTimeout(5_000) { model.download.first { it == null } }
        server.takeRequest()
        assertEquals("/x.bin", server.takeRequest().requestUrl!!.queryParameter("path"))
        assertFalse(model.startDownload(entry.copy(dir = true)))
    }

    @Test
    fun oneAtATimeAndCancelRemovesThePart() = runBlocking {
        val big = ByteArray(4_000_000) { 1 }
        server.enqueue(page("""{"name":"big.nsp","dir":false,"size":4000000,"mtime":0}"""))
        model.open("/")
        val entry = (settled("/") as FolderState.Ready).entries.single()
        // Sent slowly, so the download is still under way when it is cancelled.
        server.enqueue(MockResponse().setBody(Buffer().write(big)).throttleBody(64 * 1024, 50, TimeUnit.MILLISECONDS))
        assertTrue(model.startDownload(entry))
        withTimeout(5_000) { model.download.filterIsInstanceNotNull().first { it.done > 0 } }
        assertFalse(model.startDownload(entry)) // one at a time
        val notice = nextNotice()
        model.cancelDownload()
        assertEquals("Download stopped", notice.await())
        withTimeout(5_000) { model.download.first { it == null } }
        assertEquals(listOf("big.nsp"), target.aborted)
        assertTrue(target.committed.isEmpty())
    }

    @Test
    fun failedDownloadSaysWhy() = runBlocking {
        server.enqueue(page("""{"name":"gone.bin","dir":false,"size":5,"mtime":0}"""))
        model.open("/")
        val entry = (settled("/") as FolderState.Ready).entries.single()
        server.enqueue(MockResponse().setResponseCode(404))
        val notice = nextNotice()
        assertTrue(model.startDownload(entry))
        assertEquals("gone.bin isn't on the SD card any more", notice.await())
        assertEquals(listOf("gone.bin"), target.aborted)
        assertNull(withTimeout(5_000) { model.download.first { it == null } })
    }

    @Test
    fun noPlaceOnThePhone() = runBlocking {
        server.enqueue(page("""{"name":"x","dir":false,"size":1,"mtime":0}"""))
        model.open("/")
        val entry = (settled("/") as FolderState.Ready).entries.single()
        target.fail = true
        val notice = nextNotice()
        assertTrue(model.startDownload(entry))
        assertEquals("Couldn't save x on this phone", notice.await())
        assertEquals(1, server.requestCount) // nothing asked of the Switch
    }

    @Test
    fun uploadsIntoTheFolderAndShowsIt() = runBlocking {
        server.enqueue(page())
        model.open("/")
        settled("/")
        server.enqueue(MockResponse().setResponseCode(201))
        server.enqueue(page("""{"name":"new.txt","dir":false,"size":3,"mtime":0}"""))
        val notice = nextNotice()
        assertTrue(model.startUpload("new.txt", 3) { "abc".byteInputStream() })
        assertEquals("Sent new.txt to your Switch", notice.await())
        server.takeRequest()
        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/new.txt", put.requestUrl!!.queryParameter("path"))
        assertEquals("abc", put.body.readUtf8())
        assertEquals(listOf("new.txt"), (settled("/") as FolderState.Ready).entries.map { it.name })
        assertFalse(model.startUpload("a/b", 1) { "x".byteInputStream() })
    }

    @Test
    fun uploadThatExistsSaysSo() = runBlocking {
        server.enqueue(page())
        model.open("/")
        settled("/")
        server.enqueue(MockResponse().setResponseCode(409))
        val notice = nextNotice()
        assertTrue(model.startUpload("x", 1) { "x".byteInputStream() })
        assertEquals("There's already a x there", notice.await())
    }

    @Test
    fun changesReloadAndSay() = runBlocking {
        server.enqueue(page("""{"name":"old","dir":true,"size":0,"mtime":0}"""))
        model.open("/")
        val entry = (settled("/") as FolderState.Ready).entries.single()
        server.enqueue(MockResponse().setResponseCode(200))
        server.enqueue(page("""{"name":"new","dir":true,"size":0,"mtime":0}"""))
        var notice = nextNotice()
        model.rename(entry, "new")
        assertEquals("Renamed to new", notice.await())
        assertEquals("new", (settled("/") as FolderState.Ready).entries.single().name)

        server.enqueue(MockResponse().setResponseCode(403).setStatus("HTTP/1.1 403 Protected Folder"))
        server.enqueue(page())
        notice = nextNotice()
        model.delete(entry)
        assertEquals("That's protected: it can't be changed from the phone", notice.await())
    }

    private fun <T : Any> kotlinx.coroutines.flow.Flow<T?>.filterIsInstanceNotNull() =
        kotlinx.coroutines.flow.flow { collect { if (it != null) emit(it) } }
}
