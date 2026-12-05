package dev.reixaforge.cardsnx.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.reixaforge.cardsnx.data.DownloadSink
import dev.reixaforge.cardsnx.data.DownloadTarget
import dev.reixaforge.cardsnx.data.FilesModel
import dev.reixaforge.cardsnx.data.SwitchFiles
import dev.reixaforge.cardsnx.ui.files.FilesScreen
import dev.reixaforge.cardsnx.ui.files.FilesTags
import dev.reixaforge.cardsnx.ui.theme.CardsTheme
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class FilesScreenTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope
    private val saved = mutableMapOf<String, ByteArray>()

    private val target = object : DownloadTarget {
        override fun open(name: String, size: Long): DownloadSink {
            val out = ByteArrayOutputStream()
            return DownloadSink(out, commit = { saved[name] = out.toByteArray(); "Download/CardsNX" }, abort = {})
        }
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        // A small SD: / holds switch/ and hello.txt; /switch holds app.nro.
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                return when (url.encodedPath) {
                    "/fs/list" -> when (url.queryParameter("path")) {
                        "/" -> MockResponse().setBody(
                            """{"path":"/","entries":[{"name":"hello.txt","dir":false,"size":5,"mtime":0},{"name":"switch","dir":true,"size":0,"mtime":0}],"next":null}""",
                        )
                        "/switch" -> MockResponse().setBody("""{"path":"/switch","entries":[{"name":"app.nro","dir":false,"size":2048,"mtime":0}],"next":null}""")
                        else -> MockResponse().setResponseCode(404)
                    }
                    "/fs/file" -> if (url.queryParameter("path") == "/hello.txt") MockResponse().setBody("hello") else MockResponse().setResponseCode(404)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

    private fun model(): FilesModel {
        val client = OkHttpClient()
        val files = SwitchFiles({ client }, Dispatchers.IO, port = server.port, retryDelayMs = 1)
        return FilesModel(files, { server.hostName to "k" }, scope, target, Dispatchers.IO)
    }

    private fun waitFor(text: String) = compose.waitUntil(5_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun browse_folders_and_download_a_file() {
        val m = model()
        var closed = 0
        compose.setContent { CardsTheme { FilesScreen(m, onClose = { closed++ }) } }

        waitFor("switch")
        compose.onNodeWithText("hello.txt").assertIsDisplayed()
        compose.onNodeWithText("SD card").assertIsDisplayed()

        // Into a folder: its contents, and the path above.
        compose.onNodeWithTag(FilesTags.row("switch")).performClick()
        waitFor("app.nro")
        compose.onNodeWithText("2.0 KB", substring = true).assertIsDisplayed()

        // Back up through the crumbs, then a file: asked first, then saved.
        compose.onNodeWithText("SD card").performClick()
        waitFor("hello.txt")
        compose.onNodeWithTag(FilesTags.row("hello.txt")).performClick()
        compose.onNodeWithText("Download 5 B to Download/CardsNX on this phone?").assertIsDisplayed()
        compose.onNodeWithTag(FilesTags.DOWNLOAD).performClick()
        compose.waitUntil(5_000) { saved.containsKey("hello.txt") }
        assertEquals("hello", String(saved.getValue("hello.txt")))

        compose.onNodeWithTag(FilesTags.BACK).performClick()
        assertEquals(1, closed)
    }

    @Test
    fun a_failed_folder_offers_try_again() {
        val m = model()
        m.open("/missing")
        compose.setContent { CardsTheme { FilesScreen(m, onClose = {}) } }
        waitFor("Try again")
        compose.onNodeWithText("This folder isn't on the SD card any more.").assertIsDisplayed()
    }
}
