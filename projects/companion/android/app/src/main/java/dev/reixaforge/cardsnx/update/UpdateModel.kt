package dev.reixaforge.cardsnx.update

import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The Settings row's states. */
sealed interface UpdateUi {
    data object Idle : UpdateUi
    data object Checking : UpdateUi
    data object UpToDate : UpdateUi
    data class Available(val update: UpdateResult.Available) : UpdateUi
    data class Downloading(val update: UpdateResult.Available, val progress: Float) : UpdateUi
    data class Ready(val update: UpdateResult.Available, val apk: File) : UpdateUi
}

/** The offer a downloaded APK belongs to, kept beside it (`offer.json`) for after a restart. */
@Serializable
private class SavedOffer(val versionName: String, val versionCode: Int, val sha256: String)

/**
 * "Check for updates" for the app's lifetime (a download goes on when Settings closes). Nothing
 * goes out until [check] (the user's tap); [download] fetches the offered APK into [dir] (only one
 * APK is kept there, with `offer.json` naming its version and SHA-256). A finished download is
 * offered on [installs] only to a screen collecting it at that moment; the Ready state stays.
 * After a restart, a downloaded APK whose SHA-256 still matches its offer (and is newer than this
 * app) is offered again as Ready. Failures come once each on [errors], for a snackbar.
 */
class UpdateModel(
    private val checker: UpdateChecker,
    private val dir: File,
    private val scope: CoroutineScope,
) {
    private val _ui = MutableStateFlow<UpdateUi>(UpdateUi.Idle)
    val ui: StateFlow<UpdateUi> = _ui.asStateFlow()

    private val _errors = Channel<String>(Channel.BUFFERED)
    val errors: Flow<String> = _errors.receiveAsFlow()

    // No replay and nothing kept for later: a download that ends with no screen watching does not
    // open the installer some other time.
    private val _installs = MutableSharedFlow<File>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Each finished download, to the screen collecting at that moment (if any). */
    val installs: SharedFlow<File> = _installs.asSharedFlow()

    init {
        scope.launch {
            val restored = withContext(Dispatchers.IO) { restore() }
            if (restored != null) _ui.compareAndSet(UpdateUi.Idle, restored)
        }
    }

    fun check() {
        val now = _ui.value
        if (now is UpdateUi.Checking || now is UpdateUi.Downloading) return
        _ui.value = UpdateUi.Checking
        scope.launch {
            _ui.value = when (val r = checker.check()) {
                UpdateResult.UpToDate -> UpdateUi.UpToDate
                is UpdateResult.Available -> UpdateUi.Available(r)
                is UpdateResult.Failed -> {
                    _errors.trySend("Couldn't check for updates (${r.reason})")
                    UpdateUi.Idle
                }
            }
        }
    }

    fun download() {
        val offer = when (val now = _ui.value) {
            is UpdateUi.Available -> now.update
            else -> return
        }
        _ui.value = UpdateUi.Downloading(offer, 0f)
        scope.launch {
            try {
                val apk = withContext(Dispatchers.IO) {
                    dir.listFiles()?.forEach { it.delete() }
                    File(dir, "CardsNX-${offer.versionCode}.apk")
                }
                val file = checker.download(offer, apk) { p -> _ui.value = UpdateUi.Downloading(offer, p) }
                withContext(Dispatchers.IO) {
                    val saved = SavedOffer(offer.versionName, offer.versionCode, offer.sha256)
                    File(dir, OFFER_FILE).writeText(json.encodeToString(SavedOffer.serializer(), saved))
                }
                _ui.value = UpdateUi.Ready(offer, file)
                _installs.tryEmit(file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _errors.trySend("Update download failed (${e.message ?: e.javaClass.simpleName})")
                _ui.value = UpdateUi.Available(offer)
            }
        }
    }

    /**
     * The APK to install now, if the state is Ready and its file is still there; otherwise null,
     * and a Ready whose file went (the cache was cleared) goes back to offering the download.
     */
    fun readyApk(): File? {
        val now = _ui.value as? UpdateUi.Ready ?: return null
        if (now.apk.exists()) return now.apk
        _ui.compareAndSet(now, UpdateUi.Available(now.update))
        return null
    }

    /** A downloaded APK from before a restart, if it is intact and newer than this app. */
    private fun restore(): UpdateUi.Ready? {
        val offerFile = File(dir, OFFER_FILE)
        if (!offerFile.exists()) return null
        val saved = try {
            json.decodeFromString(SavedOffer.serializer(), offerFile.readText())
        } catch (e: Exception) {
            null
        }
        val apk = saved?.let { File(dir, "CardsNX-${it.versionCode}.apk") }
        if (saved == null || apk == null || !apk.isFile || saved.versionCode <= checker.currentVersionCode ||
            sha256(apk) != saved.sha256.lowercase()
        ) {
            // Installed already, changed or half there: nothing to offer, nothing to keep.
            dir.listFiles()?.forEach { it.delete() }
            return null
        }
        return UpdateUi.Ready(UpdateResult.Available(saved.versionName, saved.versionCode, saved.sha256.lowercase()), apk)
    }

    private fun sha256(f: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                d.update(buf, 0, n)
            }
        }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val OFFER_FILE = "offer.json"
        val json = Json { ignoreUnknownKeys = true }
    }
}
