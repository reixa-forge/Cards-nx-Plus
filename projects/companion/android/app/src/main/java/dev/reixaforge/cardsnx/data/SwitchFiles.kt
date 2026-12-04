package dev.reixaforge.cardsnx.data

import dev.reixaforge.cardsnx.connection.DerivedClient
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** One file or folder on the Switch's SD card. [mtime] is epoch seconds (0 if unknown). */
data class SdEntry(val name: String, val dir: Boolean, val size: Long, val mtime: Long)

/** A folder's contents, folders first, then by name. [truncated]: more than [SwitchFiles.MAX_ENTRIES]. */
data class SdFolder(val path: String, val entries: List<SdEntry>, val truncated: Boolean = false)

/** Why a request to the Switch's files failed (what the screen says). */
enum class SdError { WrongKey, NotFound, BadPath, Busy, Network, BadAnswer, Protected, Exists, CardFull, TooLarge }

class SdException(val error: SdError, message: String? = null, cause: Throwable? = null) : IOException(message ?: error.name, cause)

// ---- Paths on the SD: "/" is the card itself, "/switch/x.nro" a file (no trailing slash). ----

/**
 * What the Switch never lets the phone change (it checks too, see the daemon's lan_fs.hpp): the
 * card itself, the CFW's and console's folders and the boot files at the top. The app only hides
 * the actions for them.
 */
fun sdProtected(path: String): Boolean {
    if (path.isEmpty() || path == "/") return true
    val top = path.removePrefix("/").substringBefore('/').lowercase()
    if (top in setOf("atmosphere", "bootloader", "nintendo", "emummc", "sept", "exosphere")) return true
    val atTop = path.indexOf('/', 1) < 0
    return atTop && top in setOf("hbmenu.nro", "payload.bin", "boot.dat", "boot.ini", "exosphere.ini", "reboot_payload.bin")
}

/** A name the Switch takes for a new file or folder: no slashes, backslashes, colons or control characters. */
fun sdNameOk(name: String): Boolean =
    name.isNotBlank() && name != "." && name != ".." && name.length <= 255 &&
        name.none { it == '/' || it == '\\' || it == ':' || it < ' ' || it == '\u007f' }

/** [name] inside the folder [parent]. */
fun sdChild(parent: String, name: String): String = if (parent == "/") "/$name" else "$parent/$name"

/** The folder holding [path]; null for "/". */
fun sdParent(path: String): String? {
    if (path == "/" || path.isEmpty()) return null
    val slash = path.lastIndexOf('/')
    return if (slash <= 0) "/" else path.substring(0, slash)
}

/** The folders from the card down to [path]: ("SD card", "/"), ("switch", "/switch"), … */
fun sdCrumbs(path: String, rootLabel: String = "SD card"): List<Pair<String, String>> {
    val out = mutableListOf(rootLabel to "/")
    var at = ""
    for (seg in path.split('/')) {
        if (seg.isEmpty()) continue
        at += "/$seg"
        out += seg to at
    }
    return out
}

/** Bytes as the app shows them: 512 B, 1.4 KB, 23 MB, 4.2 GB (1024 steps, one decimal under 10). */
fun sizeText(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var v = bytes.toDouble() / 1024
    var u = 0
    while (v >= 1024 && u < units.lastIndex) {
        v /= 1024
        u++
    }
    return if (v < 10) String.format(java.util.Locale.ROOT, "%.1f %s", v, units[u]) else "${v.toLong()} ${units[u]}"
}

/**
 * The Switch's SD card, read-only, over the daemon's HTTP API on port 8765 (the pairing key as
 * `key`): `/fs/list` gives a folder a page at a time, `/fs/file` a file (one download at a time;
 * it answers 503 while another runs, and supports `Range` for resuming).
 * [clients] gives the client bound to the Wi-Fi (as for icons).
 */
class SwitchFiles(
    clients: () -> OkHttpClient,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val port: Int = 8765,
    /** Waits between retries (tests pass a short one). */
    private val retryDelayMs: Long = 2_000,
) {
    // The SD can be slow on a big folder (one stat per entry) or a cold read: longer read timeout.
    private val client = DerivedClient(clients) {
        it.readTimeout(30, TimeUnit.SECONDS).connectTimeout(5, TimeUnit.SECONDS)
    }

    fun listUrl(ip: String, key: String, path: String, from: Int = 0): HttpUrl = base(ip, key, "list", path)
        .apply { if (from > 0) addQueryParameter("from", from.toString()) }
        .build()

    fun fileUrl(ip: String, key: String, path: String): HttpUrl = base(ip, key, "file", path).build()

    /** Makes the folder [path]. */
    suspend fun mkdir(ip: String, key: String, path: String) = change(base(ip, key, "mkdir", path).build())

    /** Gives [path] the name [to] (in the same folder). */
    suspend fun rename(ip: String, key: String, path: String, to: String) =
        change(base(ip, key, "rename", path).addQueryParameter("to", to).build())

    /** Removes [path]: a file, or a folder with everything in it. */
    suspend fun delete(ip: String, key: String, path: String) = change(base(ip, key, "delete", path).build())

    private suspend fun change(url: HttpUrl) = withContext(io) {
        execute(Request.Builder().url(url).post(ByteArray(0).toRequestBody(null)).build()) { }
    }

    /**
     * Sends [size] bytes from [source] as the new file [path] (the Switch never replaces one:
     * [SdError.Exists]). Not resumed: a cut upload leaves nothing on the card. [onProgress] gets
     * (bytes sent, size). Cancelling the coroutine stops it.
     */
    suspend fun upload(
        ip: String,
        key: String,
        path: String,
        source: InputStream,
        size: Long,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ) = withContext(io) {
        val job = currentCoroutineContext()[Job]
        val body = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength() = size
            override fun writeTo(sink: BufferedSink) {
                val buf = ByteArray(64 * 1024)
                var sent = 0L
                onProgress(0, size)
                while (sent < size) {
                    if (job?.isActive == false) throw IOException("cancelled")
                    val n = source.read(buf, 0, minOf(buf.size.toLong(), size - sent).toInt())
                    if (n < 0) throw SdException(SdError.BadAnswer, "the file ended early")
                    sink.write(buf, 0, n)
                    sent += n
                    onProgress(sent, size)
                }
            }
        }
        // (no retries: the body is a one-time stream)
        val request = Request.Builder().url(fileUrl(ip, key, path)).put(body).build()
        val call = client.get().newBuilder().retryOnConnectionFailure(false).build().newCall(request)
        val cancel = job?.invokeOnCompletion { if (it != null) call.cancel() }
        try {
            val response = try {
                call.execute()
            } catch (e: SdException) {
                throw e
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                throw SdException(SdError.Network, cause = e)
            }
            response.use { checkStatus(it) }
        } finally {
            cancel?.dispose()
        }
    }

    private fun base(ip: String, key: String, what: String, path: String) = HttpUrl.Builder()
        .scheme("http").host(ip).port(port)
        .addPathSegment("fs").addPathSegment(what)
        .addQueryParameter("key", key)
        .addQueryParameter("path", path)

    /** Every entry of the folder [path] (all its pages, up to [MAX_ENTRIES]), sorted. */
    suspend fun list(ip: String, key: String, path: String): SdFolder = withContext(io) {
        val entries = ArrayList<SdEntry>()
        var from = 0
        var truncated = false
        while (true) {
            currentCoroutineContext().ensureActive()
            val page = execute(Request.Builder().url(listUrl(ip, key, path, from)).build()) { r ->
                parsePage(r.body?.string() ?: throw SdException(SdError.BadAnswer))
            }
            entries += page.first
            val next = page.second ?: break
            if (next <= from || entries.size >= MAX_ENTRIES) {
                truncated = entries.size >= MAX_ENTRIES
                break
            }
            from = next
        }
        val shown = if (entries.size > MAX_ENTRIES) entries.subList(0, MAX_ENTRIES) else entries
        SdFolder(path, sortEntries(shown), truncated || entries.size > MAX_ENTRIES)
    }

    /**
     * Writes the file [path] to [out], resuming with `Range` after a dropped connection (up to
     * [MAX_RESUMES] times) and waiting while another download holds the Switch (503). [onProgress]
     * gets (bytes so far, total) after each piece. Returns the size. Cancelling the coroutine stops it.
     */
    suspend fun download(
        ip: String,
        key: String,
        path: String,
        out: OutputStream,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): Long = withContext(io) { downloadTo(fileUrl(ip, key, path), out, onProgress) }

    private suspend fun downloadTo(url: HttpUrl, out: OutputStream, onProgress: (Long, Long) -> Unit): Long {
        var done = 0L
        var total = -1L
        var resumes = 0
        var waits = 0
        val buf = ByteArray(64 * 1024)
        while (true) {
            currentCoroutineContext().ensureActive()
            val request = Request.Builder().url(url).apply { if (done > 0) header("Range", "bytes=$done-") }.build()
            val response = try {
                client.get().newCall(request).execute()
            } catch (e: IOException) {
                if (resumes++ >= MAX_RESUMES) throw SdException(SdError.Network, cause = e)
                delay(retryDelayMs)
                continue
            }
            var dropped: IOException? = null
            response.use { r ->
                if (r.code == 503 && waits < MAX_BUSY_WAITS) {
                    waits++
                } else {
                    checkStatus(r)
                    val body = r.body ?: throw SdException(SdError.BadAnswer)
                    val length = body.contentLength()
                    if (done == 0L) {
                        if (r.code != 200 || length < 0) throw SdException(SdError.BadAnswer)
                        total = length
                    } else if (r.code != 206 || contentRangeStart(r) != done || done + length != total) {
                        throw SdException(SdError.BadAnswer, "resume refused")
                    }
                    onProgress(done, total)
                    val input = body.byteStream()
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = try {
                            input.read(buf)
                        } catch (e: IOException) {
                            dropped = e // (the Wi-Fi blipped, the Switch slept): resumed below
                            break
                        }
                        if (n < 0) break
                        out.write(buf, 0, n) // (a failure here is the phone's storage: not retried)
                        done += n
                        onProgress(done, total)
                    }
                    if (dropped == null && done == total) return total
                    if (dropped == null) dropped = IOException("the file ended early")
                }
            }
            val cause = dropped
            if (cause != null && resumes++ >= MAX_RESUMES) throw SdException(SdError.Network, cause = cause)
            delay(retryDelayMs)
        }
    }

    private fun <T> execute(request: Request, read: (Response) -> T): T {
        val response = try {
            client.get().newCall(request).execute()
        } catch (e: IOException) {
            throw SdException(SdError.Network, cause = e)
        }
        return response.use {
            checkStatus(it)
            try {
                read(it)
            } catch (e: SdException) {
                throw e
            } catch (e: IOException) {
                throw SdException(SdError.Network, cause = e)
            }
        }
    }

    private fun checkStatus(r: Response) {
        when (r.code) {
            200, 201, 206 -> Unit
            // 403 is a wrong key, or (its reason says) a protected folder
            403 -> throw SdException(if (r.message.contains("Protected")) SdError.Protected else SdError.WrongKey)
            404 -> throw SdException(SdError.NotFound)
            400 -> throw SdException(SdError.BadPath)
            503 -> throw SdException(SdError.Busy)
            409 -> throw SdException(SdError.Exists)
            413 -> throw SdException(SdError.TooLarge)
            507 -> throw SdException(SdError.CardFull)
            else -> throw SdException(SdError.BadAnswer, "HTTP ${r.code}")
        }
    }

    companion object {
        /** A folder shows at most this many entries (the Switch sends 256 a page). */
        const val MAX_ENTRIES = 10_000
        const val MAX_RESUMES = 3
        const val MAX_BUSY_WAITS = 10

        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /** One `/fs/list` answer: its entries (broken ones skipped) and the next page's `from` (null at the end). */
        internal fun parsePage(text: String): Pair<List<SdEntry>, Int?> {
            val root = try {
                json.parseToJsonElement(text) as? JsonObject
            } catch (e: Exception) {
                null
            } ?: throw SdException(SdError.BadAnswer)
            val list = root["entries"] as? JsonArray ?: throw SdException(SdError.BadAnswer)
            val entries = list.mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                val name = (o["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@mapNotNull null
                if (name.isEmpty() || name == "." || name == ".." || '/' in name) return@mapNotNull null
                val dir = (o["dir"] as? JsonPrimitive)?.booleanOrNull ?: return@mapNotNull null
                SdEntry(
                    name,
                    dir,
                    (o["size"] as? JsonPrimitive)?.longOrNull?.coerceAtLeast(0) ?: 0,
                    (o["mtime"] as? JsonPrimitive)?.longOrNull?.coerceAtLeast(0) ?: 0,
                )
            }
            val next = when (val n = root["next"]) {
                null, is JsonNull -> null
                is JsonPrimitive -> n.longOrNull?.takeIf { it in 1..Int.MAX_VALUE }?.toInt() ?: throw SdException(SdError.BadAnswer)
                else -> throw SdException(SdError.BadAnswer)
            }
            return entries to next
        }

        /** Folders first, then by name (case-insensitive, then exact, so the order is stable). */
        internal fun sortEntries(entries: List<SdEntry>): List<SdEntry> =
            entries.sortedWith(compareBy<SdEntry>({ !it.dir }, { it.name.lowercase() }, { it.name }))

        /** The first byte of a 206's `Content-Range: bytes F-L/T`, or -1. */
        internal fun contentRangeStart(r: Response): Long {
            val v = r.header("Content-Range") ?: return -1
            if (!v.startsWith("bytes ")) return -1
            return v.substring(6).substringBefore('-').toLongOrNull() ?: -1
        }
    }
}
