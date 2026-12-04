package dev.reixaforge.cardsnx.data

import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class SwitchFilesTest {
    private lateinit var server: MockWebServer
    private lateinit var files: SwitchFiles
    private val key = "0123456789abcdef0123456789abcdef"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val client = OkHttpClient.Builder().readTimeout(2, TimeUnit.SECONDS).build()
        files = SwitchFiles({ client }, Dispatchers.IO, port = server.port, retryDelayMs = 1)
    }

    @After
    fun tearDown() = server.shutdown()

    private val ip get() = server.hostName

    @Test
    fun paths() {
        assertEquals("/switch", sdChild("/", "switch"))
        assertEquals("/switch/a b.nro", sdChild("/switch", "a b.nro"))
        assertNull(sdParent("/"))
        assertEquals("/", sdParent("/switch"))
        assertEquals("/switch", sdParent("/switch/CardsNX"))
        assertEquals(listOf("SD card" to "/"), sdCrumbs("/"))
        assertEquals(listOf("SD card" to "/", "switch" to "/switch", "x" to "/switch/x"), sdCrumbs("/switch/x"))
        assertEquals("0 B", sizeText(0))
        assertEquals("1023 B", sizeText(1023))
        assertEquals("1.0 KB", sizeText(1024))
        assertEquals("1.5 MB", sizeText(1536L * 1024))
        assertEquals("23 MB", sizeText(23L * 1024 * 1024 + 5))
        assertEquals("4.0 GB", sizeText(4L shl 30))
    }

    @Test
    fun urlsEncodeThePath() {
        val url = files.listUrl("192.168.1.5", key, "/a b+c/é&x=1#?", from = 256).toString()
        // The daemon decodes %XX only: a space must be %20 and '+', '&', '#', '?' escaped.
        assertTrue(url, url.startsWith("http://192.168.1.5:${server.port}/fs/list?key=$key&path="))
        val path = url.substringAfter("&path=").substringBefore("&from=")
        assertEquals("%2Fa%20b%2Bc%2F%C3%A9%26x%3D1%23%3F", path)
        assertTrue(url.endsWith("&from=256"))
        assertFalse(files.listUrl("h", key, "/").toString().contains("from="))
        assertTrue(files.fileUrl("h", key, "/x").toString().contains("/fs/file?key="))
    }

    @Test
    fun listsEveryPageSorted() = runBlocking {
        server.enqueue(json("""{"path":"/","entries":[{"name":"b.txt","dir":false,"size":5,"mtime":10},{"name":"Zed","dir":true,"size":0,"mtime":0}],"next":2}"""))
        server.enqueue(json("""{"path":"/","entries":[{"name":"a.nsp","dir":false,"size":7,"mtime":11},{"name":"atmosphere","dir":true,"size":0,"mtime":0},{"bad":1},{"name":"../x","dir":false}],"next":null}"""))
        val folder = files.list(ip, key, "/")
        assertEquals(listOf("atmosphere", "Zed", "a.nsp", "b.txt"), folder.entries.map { it.name })
        assertEquals(SdEntry("a.nsp", false, 7, 11), folder.entries[2])
        assertFalse(folder.truncated)
        val first = server.takeRequest()
        assertEquals("/fs/list", first.requestUrl!!.encodedPath)
        assertEquals("/", first.requestUrl!!.queryParameter("path"))
        assertNull(first.requestUrl!!.queryParameter("from"))
        assertEquals("2", server.takeRequest().requestUrl!!.queryParameter("from"))
    }

    @Test
    fun listErrors() = runBlocking {
        for ((code, error) in listOf(403 to SdError.WrongKey, 404 to SdError.NotFound, 400 to SdError.BadPath, 500 to SdError.BadAnswer)) {
            server.enqueue(MockResponse().setResponseCode(code))
            try {
                files.list(ip, key, "/x")
                fail("no error for $code")
            } catch (e: SdException) {
                assertEquals(error, e.error)
            }
        }
        server.enqueue(json("not json"))
        try {
            files.list(ip, key, "/")
            fail()
        } catch (e: SdException) {
            assertEquals(SdError.BadAnswer, e.error)
        }
        server.enqueue(json("""{"entries":[],"next":"x"}"""))
        try {
            files.list(ip, key, "/")
            fail()
        } catch (e: SdException) {
            assertEquals(SdError.BadAnswer, e.error)
        }
    }

    @Test
    fun downloads() = runBlocking {
        val data = ByteArray(300_000) { (it * 31).toByte() }
        server.enqueue(MockResponse().setBody(Buffer().write(data)))
        val out = ByteArrayOutputStream()
        val seen = mutableListOf<Pair<Long, Long>>()
        assertEquals(data.size.toLong(), files.download(ip, key, "/switch/x.nsp", out) { d, t -> seen += d to t })
        assertArrayEquals(data, out.toByteArray())
        assertEquals(0L to data.size.toLong(), seen.first())
        assertEquals(data.size.toLong() to data.size.toLong(), seen.last())
        val r = server.takeRequest()
        assertEquals("/switch/x.nsp", r.requestUrl!!.queryParameter("path"))
        assertNull(r.getHeader("Range"))
    }

    @Test
    fun waitsWhileBusy() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503).addHeader("Retry-After", "2"))
        server.enqueue(MockResponse().setBody("hi"))
        val out = ByteArrayOutputStream()
        assertEquals(2L, files.download(ip, key, "/a", out))
        assertEquals("hi", out.toString())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun resumesAfterADrop() = runBlocking {
        val data = ByteArray(200_000) { (it % 251).toByte() }
        // The first answer stops halfway (the connection drops), the second goes on from there.
        server.dispatcher = object : Dispatcher() {
            var n = 0
            override fun dispatch(request: RecordedRequest): MockResponse {
                n++
                return if (n == 1) {
                    MockResponse().setBody(Buffer().write(data)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
                } else {
                    val from = request.getHeader("Range")!!.removePrefix("bytes=").removeSuffix("-").toInt()
                    MockResponse().setResponseCode(206)
                        .addHeader("Content-Range", "bytes $from-${data.size - 1}/${data.size}")
                        .setBody(Buffer().write(data, from, data.size - from))
                }
            }
        }
        val out = ByteArrayOutputStream()
        assertEquals(data.size.toLong(), files.download(ip, key, "/big", out))
        assertArrayEquals(data, out.toByteArray())
        server.takeRequest()
        val second = server.takeRequest()
        assertTrue(second.getHeader("Range")!!.matches(Regex("bytes=[1-9][0-9]*-")))
    }

    @Test
    fun resumeRefusedIsAnError() = runBlocking {
        val data = ByteArray(100_000) { 7 }
        server.enqueue(MockResponse().setBody(Buffer().write(data)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        server.enqueue(MockResponse().setBody(Buffer().write(data))) // 200: the Range was ignored
        try {
            files.download(ip, key, "/big", ByteArrayOutputStream())
            fail()
        } catch (e: SdException) {
            assertEquals(SdError.BadAnswer, e.error)
        }
    }

    @Test
    fun givesUpAfterRepeatedDrops() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
        }
        try {
            files.download(ip, key, "/x", ByteArrayOutputStream())
            fail()
        } catch (e: SdException) {
            assertEquals(SdError.Network, e.error)
        }
        // (OkHttp may retry a dropped connection once on its own, on top of ours)
        assertTrue(server.requestCount in SwitchFiles.MAX_RESUMES + 1..2 * (SwitchFiles.MAX_RESUMES + 1))
    }

    @Test
    fun uploads() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(201))
        val data = ByteArray(200_000) { (it % 7).toByte() }
        val seen = mutableListOf<Long>()
        files.upload(ip, key, "/switch/a b.nro", data.inputStream(), data.size.toLong()) { d, _ -> seen += d }
        val r = server.takeRequest()
        assertEquals("PUT", r.method)
        assertEquals("/switch/a b.nro", r.requestUrl!!.queryParameter("path"))
        assertEquals(data.size.toString(), r.getHeader("Content-Length"))
        assertArrayEquals(data, r.body.readByteArray())
        assertEquals(data.size.toLong(), seen.last())

        for ((code, reason, error) in listOf(
            Triple(409, "Already There", SdError.Exists),
            Triple(403, "Protected Folder", SdError.Protected),
            Triple(403, "Forbidden", SdError.WrongKey),
            Triple(507, "Can't Write", SdError.CardFull),
        )) {
            server.enqueue(MockResponse().setResponseCode(code).setStatus("HTTP/1.1 $code $reason"))
            try {
                files.upload(ip, key, "/x", ByteArray(3).inputStream(), 3)
                fail("no error for $code $reason")
            } catch (e: SdException) {
                assertEquals(error, e.error)
            }
        }
        // a source shorter than it said: never sent as if complete
        server.enqueue(MockResponse().setResponseCode(201))
        try {
            files.upload(ip, key, "/x", ByteArray(3).inputStream(), 10)
            fail()
        } catch (e: SdException) {
        }
    }

    @Test
    fun changes() = runBlocking {
        repeat(3) { server.enqueue(MockResponse().setResponseCode(if (it == 0) 201 else 200)) }
        files.mkdir(ip, key, "/switch/new")
        files.rename(ip, key, "/switch/new", "old & new")
        files.delete(ip, key, "/switch/old & new")
        val mk = server.takeRequest()
        assertEquals("POST", mk.method)
        assertEquals("/fs/mkdir", mk.requestUrl!!.encodedPath)
        val rn = server.takeRequest()
        assertEquals("/fs/rename", rn.requestUrl!!.encodedPath)
        assertEquals("old & new", rn.requestUrl!!.queryParameter("to"))
        val del = server.takeRequest()
        assertEquals("/fs/delete", del.requestUrl!!.encodedPath)
        assertEquals("/switch/old & new", del.requestUrl!!.queryParameter("path"))
    }

    @Test
    fun protectedAndNames() {
        assertTrue(sdProtected("/") && sdProtected("/atmosphere") && sdProtected("/Atmosphere/x") && sdProtected("/payload.bin"))
        assertFalse(sdProtected("/switch") || sdProtected("/switch/payload.bin") || sdProtected("/atmosphere2"))
        assertTrue(sdNameOk("a b.nro"))
        assertFalse(sdNameOk("") || sdNameOk("..") || sdNameOk("a/b") || sdNameOk("a:b") || sdNameOk("a\\b") || sdNameOk(" "))
    }

    @Test
    fun parsePage() {
        val (entries, next) = SwitchFiles.parsePage("""{"entries":[{"name":"x","dir":"true"},{"name":"y","dir":false,"size":-4}],"next":512}""")
        assertEquals(listOf(SdEntry("x", true, 0, 0), SdEntry("y", false, 0, 0)), entries)
        assertEquals(512, next)
    }

    private fun json(body: String) = MockResponse().addHeader("Content-Type", "application/json").setBody(body)
}
