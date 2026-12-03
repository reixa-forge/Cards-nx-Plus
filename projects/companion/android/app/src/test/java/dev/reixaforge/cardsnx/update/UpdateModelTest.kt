package dev.reixaforge.cardsnx.update

import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Settings' update states: Idle → Checking → Available → Downloading → Ready, errors as messages. */
class UpdateModelTest {
    @get:Rule val tmp = TemporaryFolder()

    private val github = MockWebServer().apply { start() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val client = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build()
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
        assertEquals(listOf(ready.apk.name), File(tmp.root, "update").list()!!.toList())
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
}
