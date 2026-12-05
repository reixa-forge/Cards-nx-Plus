package dev.reixaforge.cardsnx.update

import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Settings' update states: Idle → Checking → Available → Downloading → Ready, errors as messages. */
class UpdateModelTest {
    @get:Rule val tmp = TemporaryFolder()

    private val github = Tls.server()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val client: OkHttpClient = Tls.client()
    private val apk = ByteArray(10_000) { it.toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }

    @After
    fun tearDown() {
        scope.cancel()
        github.shutdown()
    }

    private fun model(current: Int = 1001) = UpdateModel(
        UpdateChecker(client, github.url("/reixa-forge/homenx/releases/download/latest/"), current),
        File(tmp.root, "update"),
        scope,
    )

    @Test
    fun check_then_download_is_ready_to_install() = runBlocking {
        val m = model()
        assertEquals(UpdateUi.Idle, m.ui.value)
        // An old download left in the folder goes when a new one starts.
        File(tmp.root, "update").mkdirs()
        File(tmp.root, "update/CardsNX-1.1.apk").writeText("old")

        github.enqueue(MockResponse().setBody("""{"versionCode":1007,"versionName":"1.7","sha256":"$sha"}"""))
        m.check()
        val available = withTimeout(5_000) { m.ui.first { it is UpdateUi.Available } } as UpdateUi.Available
        assertEquals(UpdateResult.Available("1.7", 1007, sha), available.update)

        github.enqueue(MockResponse().setBody(Buffer().write(apk)))
        m.download()
        val ready = withTimeout(5_000) { m.ui.first { it is UpdateUi.Ready } } as UpdateUi.Ready
        assertTrue(apk.contentEquals(ready.apk.readBytes()))
        assertEquals(File(tmp.root, "update"), ready.apk.parentFile)
        assertEquals(setOf(ready.apk.name, "offer.json"), File(tmp.root, "update").list()!!.toSet())
        assertEquals(2, github.requestCount)
    }

    @Test
    fun up_to_date_and_errors() = runBlocking {
        val m = model(1007)
        github.enqueue(MockResponse().setBody("""{"versionCode":1007,"versionName":"1.7","sha256":"$sha"}"""))
        m.check()
        withTimeout(5_000) { m.ui.first { it == UpdateUi.UpToDate } }

        // A failed check: one message for the snackbar, and the row can be tapped again.
        val message = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { m.errors.first() } }
        github.enqueue(MockResponse().setResponseCode(500))
        m.check()
        assertTrue(message.await().isNotBlank())
        withTimeout(5_000) { m.ui.first { it == UpdateUi.Idle } }

        // A download with the wrong hash: a message, and back to the update offer.
        github.enqueue(MockResponse().setBody("""{"versionCode":1008,"versionName":"1.8","sha256":"${"0".repeat(64)}"}"""))
        m.check()
        withTimeout(5_000) { m.ui.first { it is UpdateUi.Available } }
        val failed = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { m.errors.first() } }
        github.enqueue(MockResponse().setBody(Buffer().write(apk)))
        m.download()
        assertTrue(failed.await().isNotBlank())
        withTimeout(5_000) { m.ui.first { it is UpdateUi.Available } }
        assertEquals(0, File(tmp.root, "update").list()?.size ?: 0)
    }

    private fun saveDownload(code: Int, bytes: ByteArray = apk, offerSha: String = sha) {
        val dir = File(tmp.root, "update").apply { mkdirs() }
        File(dir, "CardsNX-$code.apk").writeBytes(bytes)
        File(dir, "offer.json").writeText("""{"versionName":"1.${code - 1000}","versionCode":$code,"sha256":"$offerSha"}""")
    }

    private suspend fun waitUntil(what: () -> Boolean) = withTimeout(5_000) {
        while (!what()) delay(10)
    }

    @Test
    fun restart_offers_an_intact_download_again() = runBlocking {
        saveDownload(1007)
        val m = model(1001)
        val ready = withTimeout(5_000) { m.ui.first { it is UpdateUi.Ready } } as UpdateUi.Ready
        assertEquals(UpdateResult.Available("1.7", 1007, sha), ready.update)
        assertEquals(ready.apk, m.readyApk())
        // The cache was cleared meanwhile: no installer, the download is offered again.
        ready.apk.delete()
        assertNull(m.readyApk())
        assertEquals(UpdateUi.Available(ready.update), m.ui.value)
        assertEquals(0, github.requestCount)
    }

    @Test
    fun restart_drops_a_changed_or_installed_download() = runBlocking {
        val dir = File(tmp.root, "update")
        // Its SHA-256 no longer matches: back to "Check for updates", nothing kept.
        saveDownload(1007, bytes = apk + byteArrayOf(1))
        val changed = model(1001)
        waitUntil { dir.list().isNullOrEmpty() }
        assertEquals(UpdateUi.Idle, changed.ui.value)

        // Already installed (this app is that version): nothing offered either.
        saveDownload(1007)
        val installed = model(1007)
        waitUntil { dir.list().isNullOrEmpty() }
        assertEquals(UpdateUi.Idle, installed.ui.value)
    }
}
