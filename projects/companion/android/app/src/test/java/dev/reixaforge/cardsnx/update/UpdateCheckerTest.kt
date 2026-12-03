package dev.reixaforge.cardsnx.update

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The update check against a fake GitHub (MockWebServer over HTTPS): the two GETs, the version file, the hash. */
class UpdateCheckerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val github = Tls.server()
    private val objects = Tls.server()
    private val plain = MockWebServer().apply { start() }
    private val client: OkHttpClient = Tls.client()
    private val base: HttpUrl = github.url("/reixa-forge/homenx/releases/download/latest/")

    private val apk = ByteArray(300_000) { (it * 31 % 251).toByte() }
    private val apkSha = sha256(apk)

    @After
    fun tearDown() {
        runCatching { github.shutdown() }
        runCatching { objects.shutdown() }
        runCatching { plain.shutdown() }
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun versionJson(code: Int, name: String = "1.${code - 1000}", sha: String = apkSha) =
        """{"versionCode":$code,"versionName":"$name","sha256":"$sha"}"""

    private fun checker(current: Int) = UpdateChecker(client, base, current)

    @Test
    fun default_base_is_the_forks_latest_release() {
        assertEquals("https://github.com/reixa-forge/homenx/releases/download/latest/", UpdateChecker.DEFAULT_BASE.toString())
    }

    @Test
    fun newer_version_is_available() = runBlocking {
        github.enqueue(MockResponse().setBody(versionJson(1042)))
        assertEquals(UpdateResult.Available("1.42", 1042, apkSha), checker(1041).check())
        val req = github.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/reixa-forge/homenx/releases/download/latest/CardsNX-companion.version.json", req.path)
        assertEquals(1, github.requestCount)
    }

    @Test
    fun same_version_is_up_to_date() = runBlocking {
        github.enqueue(MockResponse().setBody(versionJson(1042)))
        assertEquals(UpdateResult.UpToDate, checker(1042).check())
        // A phone that has a newer build than the release (a local build) is up to date too.
        github.enqueue(MockResponse().setBody(versionJson(1042)))
        assertEquals(UpdateResult.UpToDate, checker(2000).check())
    }

    @Test
    fun bad_json_or_http_error_is_failed() = runBlocking {
        val bodies = listOf(
            MockResponse().setResponseCode(404).setBody("Not Found"),
            MockResponse().setResponseCode(500),
            MockResponse().setBody("not json"),
            MockResponse().setBody("""{"versionCode":1042,"versionName":"1.42"}"""),
            MockResponse().setBody(versionJson(1042, sha = "abc")),
            MockResponse().setBody(versionJson(1042, sha = "z".repeat(64))),
            MockResponse().setBody("""{"versionCode":"x","versionName":"1.42","sha256":"$apkSha"}"""),
        )
        for (b in bodies) {
            github.enqueue(b)
            val r = checker(1).check()
            assertTrue("expected Failed, got $r", r is UpdateResult.Failed)
        }
        // Nothing listening: also Failed, never a throw.
        github.shutdown()
        assertTrue(checker(1).check() is UpdateResult.Failed)
    }

    @Test
    fun download_verifies_sha256() = runBlocking {
        val dest = File(tmp.root, "update/CardsNX-1.42.apk")
        github.enqueue(MockResponse().setBody(Buffer().write(apk)))
        val progress = mutableListOf<Float>()
        val file = checker(1).download(UpdateResult.Available("1.42", 1042, apkSha), dest) { progress += it }
        assertEquals(dest, file)
        assertTrue(apk.contentEquals(file.readBytes()))
        assertEquals("/reixa-forge/homenx/releases/download/latest/CardsNX-companion.apk", github.takeRequest().path)
        assertEquals(1f, progress.last(), 0.0001f)
        assertTrue(progress.zipWithNext().all { (a, b) -> b >= a })

        // The wrong hash (or a changed file): nothing is kept, and it says so.
        github.enqueue(MockResponse().setBody(Buffer().write(apk)))
        try {
            checker(1).download(UpdateResult.Available("1.42", 1042, "0".repeat(64)), dest) {}
            fail("a wrong SHA-256 must throw")
        } catch (e: IOException) {
            assertTrue(e.message.orEmpty(), e.message.orEmpty().contains("SHA-256"))
        }
        assertFalse(dest.exists())

        // An HTTP error: no file either.
        github.enqueue(MockResponse().setResponseCode(404))
        try {
            checker(1).download(UpdateResult.Available("1.42", 1042, apkSha), dest) {}
            fail("HTTP 404 must throw")
        } catch (e: IOException) {
            // expected
        }
        assertFalse(dest.exists())
    }

    @Test
    fun client_never_follows_scheme_changing_redirects() {
        assertTrue(client.followSslRedirects)
        assertFalse(checker(1).http.followSslRedirects)
        assertTrue(checker(1).http.followRedirects)
    }

    @Test
    fun https_to_http_redirect_is_refused() = runBlocking {
        assertTrue(base.isHttps)
        github.enqueue(MockResponse().setResponseCode(302).setHeader("Location", plain.url("/version.json")))
        assertTrue(checker(1).check() is UpdateResult.Failed)

        val dest = File(tmp.root, "update/a.apk")
        github.enqueue(MockResponse().setResponseCode(302).setHeader("Location", plain.url("/a.apk")))
        try {
            checker(1).download(UpdateResult.Available("1.42", 1042, apkSha), dest) {}
            fail("an HTTPS to HTTP redirect must throw")
        } catch (e: IOException) {
            // expected
        }
        assertFalse(dest.exists())
        assertEquals(0, plain.requestCount)
    }

    @Test
    fun plain_http_answer_is_refused() = runBlocking {
        // The final URL must be https, even when nothing redirected.
        val http = UpdateChecker(client, plain.url("/reixa-forge/homenx/releases/download/latest/"), 1)
        plain.enqueue(MockResponse().setBody(versionJson(1042)))
        assertEquals(UpdateResult.Failed("not HTTPS"), http.check())

        val dest = File(tmp.root, "b.apk")
        plain.enqueue(MockResponse().setBody(Buffer().write(apk)))
        try {
            http.download(UpdateResult.Available("1.42", 1042, apkSha), dest) {}
            fail("an http download must throw")
        } catch (e: IOException) {
            assertEquals("not HTTPS", e.message)
        }
        assertFalse(dest.exists())
    }

    @Test
    fun version_file_is_capped_even_when_chunked() = runBlocking {
        val big = versionJson(1042).dropLast(1) + ",\"pad\":\"" + "x".repeat(70_000) + "\"}"
        github.enqueue(MockResponse().setChunkedBody(big, 4096))
        assertEquals(UpdateResult.Failed("version file too big"), checker(1).check())
        // Just under the cap, chunked, is read.
        val ok = versionJson(1042).dropLast(1) + ",\"pad\":\"" + "x".repeat(60_000) + "\"}"
        github.enqueue(MockResponse().setChunkedBody(ok, 4096))
        assertEquals(UpdateResult.Available("1.42", 1042, apkSha), checker(1).check())
    }

    @Test
    fun follows_redirect() = runBlocking {
        // GitHub answers releases/download/... with 302 to a signed HTTPS URL on another host.
        github.enqueue(MockResponse().setResponseCode(302).setHeader("Location", objects.url("/signed/version?sig=1")))
        objects.enqueue(MockResponse().setBody(versionJson(1042)))
        assertEquals(UpdateResult.Available("1.42", 1042, apkSha), checker(1).check())

        github.enqueue(MockResponse().setResponseCode(302).setHeader("Location", objects.url("/signed/apk?sig=2")))
        objects.enqueue(MockResponse().setBody(Buffer().write(apk)))
        val file = checker(1).download(UpdateResult.Available("1.42", 1042, apkSha), File(tmp.root, "a.apk")) {}
        assertTrue(apk.contentEquals(file.readBytes()))
        assertEquals("/signed/version?sig=1", objects.takeRequest().path)
        assertEquals("/signed/apk?sig=2", objects.takeRequest().path)
    }
}
