package dev.reixaforge.cardsnx.update

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The Settings row's states. */
sealed interface UpdateUi {
    data object Idle : UpdateUi
    data object Checking : UpdateUi
    data object UpToDate : UpdateUi
    data class Available(val update: UpdateResult.Available) : UpdateUi
    data class Downloading(val update: UpdateResult.Available, val progress: Float) : UpdateUi
    data class Ready(val update: UpdateResult.Available, val apk: File) : UpdateUi
}

/**
 * "Check for updates" for the app's lifetime (a download goes on when Settings closes). Nothing
 * happens until [check] (the user's tap); [download] fetches the offered APK into [dir] (only one
 * APK is kept there) and offers it once on [installs]. Failures come once each on [errors], for a snackbar.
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

    private val _installs = Channel<File>(Channel.CONFLATED)

    /** Each finished download once: the screen hands it to the system installer. */
    val installs: Flow<File> = _installs.receiveAsFlow()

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
                _ui.value = UpdateUi.Ready(offer, file)
                _installs.trySend(file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _errors.trySend("Update download failed (${e.message ?: e.javaClass.simpleName})")
                _ui.value = UpdateUi.Available(offer)
            }
        }
    }
}
