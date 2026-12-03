package dev.reixaforge.cardsnx.update

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** What the release says about the newest build, compared with this one. */
sealed interface UpdateResult {
    data object UpToDate : UpdateResult
    data class Available(val versionName: String, val versionCode: Int, val sha256: String) : UpdateResult
    data class Failed(val reason: String) : UpdateResult
}

/** `CardsNX-companion.version.json`, as CI publishes it beside the APK. */
@Serializable
private class VersionFile(val versionCode: Int, val versionName: String, val sha256: String)

/**
 * "Check for updates": the one thing the app asks of anything but the Switch, and only when the
 * user taps it. Two plain GETs under [base] (the fork's release `latest`), nothing sent with them:
 * the version file, then (if the user wants it) the APK, checked against the file's SHA-256.
 * GitHub answers both with a redirect to a signed download URL, which is followed, but only from
 * HTTPS to HTTPS: [http] never follows a redirect that changes the scheme, and an answer whose
 * final URL is not https is refused (the app allows cleartext for the Switch on the LAN).
 * [client] must be on the default network (the internet), not the Wi-Fi-bound Switch client.
 */
class UpdateChecker(
    client: OkHttpClient,
    private val base: HttpUrl = DEFAULT_BASE,
    val currentVersionCode: Int,
) {
    /** [client], never following a redirect between https and http. */
    internal val http: OkHttpClient = client.newBuilder().followSslRedirects(false).build()

    suspend fun check(): UpdateResult = withContext(Dispatchers.IO) {
        try {
            val body = http.newCall(get(VERSION_FILE)).execute().use { r ->
                if (!r.request.url.isHttps) return@withContext UpdateResult.Failed("not HTTPS")
                if (!r.isSuccessful) return@withContext UpdateResult.Failed("HTTP ${r.code}")
                val b = r.body ?: return@withContext UpdateResult.Failed("empty answer")
                // At most 64 KB, whatever the server says about the length (or with none, chunked).
                val source = b.source()
                if (source.request(MAX_VERSION_BYTES + 1)) return@withContext UpdateResult.Failed("version file too big")
                source.buffer.readUtf8()
            }
            val v = try {
                json.decodeFromString(VersionFile.serializer(), body)
            } catch (e: Exception) {
                return@withContext UpdateResult.Failed("unreadable version file")
            }
            if (!SHA256_RE.matches(v.sha256) || v.versionName.isBlank()) return@withContext UpdateResult.Failed("unreadable version file")
            if (v.versionCode > currentVersionCode) {
                UpdateResult.Available(v.versionName, v.versionCode, v.sha256.lowercase())
            } else {
                UpdateResult.UpToDate
            }
        } catch (e: IOException) {
            UpdateResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * Downloads the APK to [dest], reporting 0..1 to [progress] when the size is known. Returns [dest]
     * only if its SHA-256 is [a]'s; otherwise (or on any error) [dest] is deleted and this throws.
     */
    suspend fun download(a: UpdateResult.Available, dest: File, progress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        try {
            dest.parentFile?.mkdirs()
            val digest = MessageDigest.getInstance("SHA-256")
            http.newCall(get(APK_FILE)).execute().use { r ->
                if (!r.request.url.isHttps) throw IOException("not HTTPS")
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                val body = r.body ?: throw IOException("empty answer")
                val total = body.contentLength()
                if (total > MAX_APK_BYTES) throw IOException("download too big")
                var done = 0L
                var shown = -1
                body.byteStream().use { input ->
                    dest.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            done += n
                            if (done > MAX_APK_BYTES) throw IOException("download too big")
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                if (pct != shown) {
                                    shown = pct
                                    progress((done.toFloat() / total).coerceIn(0f, 1f))
                                }
                            }
                        }
                    }
                }
            }
            val hex = digest.digest().joinToString("") { "%02x".format(it) }
            if (hex != a.sha256.lowercase()) throw IOException("SHA-256 does not match the release's version file")
            progress(1f)
            dest
        } catch (e: Throwable) {
            dest.delete()
            throw e
        }
    }

    private fun get(name: String): Request =
        Request.Builder().url(base.resolve(name) ?: throw IOException("bad update URL")).get().build()

    companion object {
        /** The fork's release `latest` (tools/check_android_app.py allows exactly this URL). */
        val DEFAULT_BASE: HttpUrl = "https://github.com/reixa-forge/homenx/releases/download/latest/".toHttpUrl()
        const val VERSION_FILE = "CardsNX-companion.version.json"
        const val APK_FILE = "CardsNX-companion.apk"

        private const val MAX_VERSION_BYTES = 64 * 1024L
        private const val MAX_APK_BYTES = 200L * 1024 * 1024
        private val SHA256_RE = Regex("^[0-9a-fA-F]{64}$")
        private val json = Json { ignoreUnknownKeys = true }
    }
}
