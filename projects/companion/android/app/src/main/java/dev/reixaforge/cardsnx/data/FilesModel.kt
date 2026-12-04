package dev.reixaforge.cardsnx.data

import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where a downloaded file goes on the phone (the app: Download/CardsNX; tests: memory). */
interface DownloadTarget {
    /** Somewhere to write [name] ([size] bytes); null if it can't be made. Blocking: called off the main thread. */
    fun open(name: String, size: Long): DownloadSink?
}

/** One file being written: [commit] makes it visible and returns where it went, [abort] removes it. */
class DownloadSink(val out: OutputStream, val commit: () -> String, val abort: () -> Unit)

/** The folder on screen: its path and what is known of it. */
data class FolderUi(val path: String, val state: FolderState)

sealed interface FolderState {
    data object Loading : FolderState
    data class Ready(val entries: List<SdEntry>, val truncated: Boolean) : FolderState
    data class Failed(val error: SdError) : FolderState
}

/** The download under way: the file's name, bytes so far and its size. */
data class DownloadUi(val name: String, val done: Long, val total: Long) {
    val fraction: Float get() = if (total > 0) (done.toDouble() / total).toFloat().coerceIn(0f, 1f) else 0f
}

/**
 * The Files screen's state, kept for the app's life (a download goes on when the screen closes,
 * and the screen opens where it was). [address] gives the Switch's IP and pairing key now (null
 * when there is none). One download at a time, as the Switch serves.
 */
class FilesModel(
    private val files: SwitchFiles,
    private val address: suspend () -> Pair<String, String>?,
    private val scope: CoroutineScope,
    private val target: DownloadTarget,
    /** Where the target's blocking file work runs. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _folder = MutableStateFlow(FolderUi("/", FolderState.Loading))
    val folder: StateFlow<FolderUi> = _folder.asStateFlow()

    private val _download = MutableStateFlow<DownloadUi?>(null)
    val download: StateFlow<DownloadUi?> = _download.asStateFlow()

    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** What to tell the user (saved, failed). */
    val notices: SharedFlow<String> = _notices.asSharedFlow()

    private var listing: Job? = null
    private var downloading: Job? = null

    /** Shows the folder [path] (loads it again if it is the one on screen). */
    fun open(path: String) {
        listing?.cancel()
        _folder.value = FolderUi(path, FolderState.Loading)
        listing = scope.launch {
            val state = try {
                val (ip, key) = address() ?: throw SdException(SdError.Network)
                val f = files.list(ip, key, path)
                FolderState.Ready(f.entries, f.truncated)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SdException) {
                FolderState.Failed(e.error)
            } catch (e: Exception) {
                FolderState.Failed(SdError.BadAnswer)
            }
            if (_folder.value.path == path) _folder.value = FolderUi(path, state)
        }
    }

    fun reload() = open(_folder.value.path)

    /** The folder above; false at the top (the screen closes then). */
    fun up(): Boolean {
        val parent = sdParent(_folder.value.path) ?: return false
        open(parent)
        return true
    }

    /** Downloads [entry] of the folder on screen; false (and nothing starts) while another runs. */
    fun startDownload(entry: SdEntry): Boolean {
        if (entry.dir || downloading?.isActive == true) return false
        val path = sdChild(_folder.value.path, entry.name)
        _download.value = DownloadUi(entry.name, 0, entry.size)
        downloading = scope.launch {
            var sink: DownloadSink? = null
            var notice = "Download stopped" // (cancelled unless something below says otherwise)
            try {
                val (ip, key) = address() ?: throw SdException(SdError.Network)
                val s = withContext(io) { target.open(entry.name, entry.size) } ?: throw IllegalStateException("no target")
                sink = s
                s.out.use { out ->
                    files.download(ip, key, path, out) { done, total -> _download.value = DownloadUi(entry.name, done, total) }
                }
                val where = withContext(io) { s.commit() }
                sink = null
                notice = "Saved ${entry.name} to $where"
            } catch (e: CancellationException) {
                throw e
            } catch (e: SdException) {
                notice = failText(entry.name, e.error)
            } catch (e: Exception) {
                notice = "Couldn't save ${entry.name} on this phone"
            } finally {
                // A half-written file never stays on the phone; the user hears once it is gone.
                val left = sink
                if (left != null) withContext(NonCancellable + io) { runCatching { left.abort() } }
                _download.value = null
                _notices.tryEmit(notice)
            }
        }
        return true
    }

    fun cancelDownload() {
        downloading?.cancel()
    }

    companion object {
        fun failText(name: String, e: SdError): String = when (e) {
            SdError.WrongKey -> "Your Switch refused: pair this phone again"
            SdError.NotFound -> "$name isn't on the SD card any more"
            SdError.Busy -> "Your Switch is sending another file: try again in a moment"
            SdError.Network -> "Lost your Switch while downloading $name"
            SdError.BadPath, SdError.BadAnswer -> "Couldn't download $name"
        }

        /** The screen's text for a folder that failed to load. */
        fun folderText(e: SdError): String = when (e) {
            SdError.WrongKey -> "Your Switch refused this phone. Pair it again in Settings."
            SdError.NotFound -> "This folder isn't on the SD card any more."
            SdError.BadPath -> "This folder's name can't be opened from the phone."
            SdError.Busy -> "Your Switch is busy. Try again in a moment."
            SdError.Network -> "Can't reach your Switch. Check it is on, on the same Wi-Fi, with the companion turned on in CardsNX."
            SdError.BadAnswer -> "Your Switch answered something unexpected. Update HomeNX on the Switch and try again."
        }
    }
}
