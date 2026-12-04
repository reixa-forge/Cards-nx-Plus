package dev.reixaforge.cardsnx.data

import dev.reixaforge.cardsnx.connection.DerivedClient
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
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
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** One file or folder on the Switch's SD card. [mtime] is epoch seconds (0 if unknown). */
data class SdEntry(val name: String, val dir: Boolean, val size: Long, val mtime: Long)

/** A folder's contents, folders first, then by name. [truncated]: more than [SwitchFiles.MAX_ENTRIES]. */
data class SdFolder(val path: String, val entries: List<SdEntry>, val truncated: Boolean = false)

/** Why a request to the Switch's files failed (what the screen says). */
enum class SdError { WrongKey, NotFound, BadPath, Busy, Network, BadAnswer }

class SdException(val error: SdError, message: String? = null, cause: Throwable? = null) : IOException(message ?: error.name, cause)

// ---- Paths on the SD: "/" is the card itself, "/switch/x.nro" a file (no trailing slash). ----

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
            200, 206 -> Unit
            403 -> throw SdException(SdError.WrongKey)
            404 -> throw SdException(SdError.NotFound)
            400 -> throw SdException(SdError.BadPath)
            503 -> throw SdException(SdError.Busy)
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
