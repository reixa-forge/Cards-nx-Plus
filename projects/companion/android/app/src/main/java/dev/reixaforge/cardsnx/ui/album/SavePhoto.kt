package dev.reixaforge.cardsnx.ui.album

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import dev.reixaforge.cardsnx.data.AlbumStore
import dev.reixaforge.cardsnx.data.Photo
import dev.reixaforge.cardsnx.ui.components.Haptics
import dev.reixaforge.cardsnx.ui.components.findActivity
import dev.reixaforge.cardsnx.ui.components.openAppSettings
import dev.reixaforge.cardsnx.ui.components.rememberHaptics
import dev.reixaforge.cardsnx.ui.theme.Cards
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

enum class SaveResult { Saved, AlreadySaved, NeedsPermission, Failed }

/** The folder under Pictures that saved photos go to. */
const val SAVE_FOLDER = "CardsNX"

/** At most this many photos per "Save new", as on the page. */
const val SAVE_NEW_MAX = 20

/** Saving on Android 8–9 writes to shared storage and needs WRITE_EXTERNAL_STORAGE first. */
fun saveNeedsPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < 29 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED

/**
 * Copies [photo] into the phone's gallery as `Pictures/CardsNX/<key>.jpg` (MediaStore on Android
 * 10+, the public Pictures folder before). Blocking file work: call it off the main thread.
 */
fun savePhoto(context: Context, photo: Photo): SaveResult {
    if (!photo.file.isFile) return SaveResult.Failed
    val name = photo.key + ".jpg"
    return try {
        if (Build.VERSION.SDK_INT >= 29) saveToMediaStore(context.contentResolver, photo, name) else saveToPictures(context, photo, name)
    } catch (e: Exception) {
        SaveResult.Failed
    }
}

@RequiresApi(29)
private fun saveToMediaStore(resolver: ContentResolver, photo: Photo, name: String): SaveResult {
    val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val folder = Environment.DIRECTORY_PICTURES + "/" + SAVE_FOLDER
    // Saved before (and still there): once is enough. MediaStore keeps the folder with a trailing slash.
    resolver.query(
        collection,
        arrayOf(MediaStore.Images.Media._ID),
        "${MediaStore.Images.Media.DISPLAY_NAME}=? AND ${MediaStore.Images.Media.RELATIVE_PATH}=?",
        arrayOf(name, "$folder/"),
        null,
    )?.use { if (it.moveToFirst()) return SaveResult.AlreadySaved }

    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name)
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, folder)
        put(MediaStore.Images.Media.IS_PENDING, 1)
        takenAt(photo.key)?.let { put(MediaStore.Images.Media.DATE_TAKEN, it) }
    }
    val uri = resolver.insert(collection, values) ?: return SaveResult.Failed
    return try {
        val out = resolver.openOutputStream(uri) ?: throw IOException("no output stream")
        out.use { o -> photo.file.inputStream().use { it.copyTo(o) } }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        SaveResult.Saved
    } catch (e: Exception) {
        try {
            resolver.delete(uri, null, null)
        } catch (ignored: Exception) {
        }
        SaveResult.Failed
    }
}

@Suppress("DEPRECATION") // The public folder is the way on Android 8–9.
private fun saveToPictures(context: Context, photo: Photo, name: String): SaveResult {
    if (saveNeedsPermission(context)) return SaveResult.NeedsPermission
    val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), SAVE_FOLDER)
    val target = File(dir, name)
    if (target.isFile) return SaveResult.AlreadySaved
    if (!dir.isDirectory && !dir.mkdirs()) return SaveResult.Failed
    // Through a temporary file, so a failed copy never leaves half a picture in the gallery.
    val part = File(dir, ".$name.part")
    try {
        photo.file.copyTo(part, overwrite = true)
        if (!part.renameTo(target)) throw IOException("rename failed")
    } catch (e: Exception) {
        part.delete()
        return SaveResult.Failed
    }
    MediaScannerConnection.scanFile(context.applicationContext, arrayOf(target.path), arrayOf("image/jpeg"), null)
    return SaveResult.Saved
}

/** When the Switch took it, from its key (`YYYYMMDDhhmmss…`), in epoch ms; null if the key isn't a time. */
internal fun takenAt(key: String): Long? = try {
    LocalDateTime.parse(key.take(14), DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
} catch (e: Exception) {
    null
}

/** The authority of the app's FileProvider (see AndroidManifest.xml and res/xml/file_paths.xml). */
fun fileAuthority(context: Context): String = context.packageName + ".files"

/** The name a shared photo has in the app it goes to, as the page's downloads: `CardsNX-<key>.jpg`. */
fun shareName(photo: Photo): String = "CardsNX-${photo.key}.jpg"

private const val SHARE_KEEP_MS = 24L * 60 * 60 * 1000

/**
 * Copies [photo] to `cache/share/CardsNX-<key>.jpg` and returns its content URI (the name is what
 * the receiving app shows). Copies older than a day are cleared. Blocking: call it off the main thread.
 */
fun shareUri(context: Context, photo: Photo): Uri {
    val dir = File(context.cacheDir, "share").apply { mkdirs() }
    val out = File(dir, shareName(photo))
    val now = System.currentTimeMillis()
    dir.listFiles()?.filter { it.name != out.name && now - it.lastModified() > SHARE_KEEP_MS }?.forEach { it.delete() }
    if (!out.isFile || out.length() != photo.file.length()) {
        val part = File(dir, out.name + ".part")
        photo.file.copyTo(part, overwrite = true)
        if (!part.renameTo(out)) {
            part.delete()
            throw IOException("rename failed")
        }
    }
    return FileProvider.getUriForFile(context, fileAuthority(context), out)
}

/** Opens the system share sheet for [uri] (a JPEG); false if nothing can take it. */
fun startShare(context: Context, uri: Uri): Boolean = try {
    val send = Intent(Intent.ACTION_SEND)
        .setType("image/jpeg")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(null, uri)
    val chooser = Intent.createChooser(send, null)
    if (context.findActivity() == null) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(chooser)
    true
} catch (e: ActivityNotFoundException) {
    false
}

/**
 * Saves photos to the gallery for the album and the viewer: asks for storage first on Android 8–9
 * (the photos waiting for the answer survive a configuration change), marks what went in as saved,
 * and tells the user. If storage was refused for good, [BlockedDialog] offers the app's settings.
 * The saving itself runs in [work] (an app-lifetime scope), the toast and haptic in [scope] (the screen's).
 */
@Stable
class PhotoSaver internal constructor(
    private val context: Context,
    private val album: AlbumStore,
    private val scope: CoroutineScope,
    private val work: CoroutineScope,
    private val haptics: Haptics,
    private val toast: (String) -> Unit,
    private val pending: MutableState<String>,
    internal val blocked: MutableState<Boolean>,
) {
    var busy by mutableStateOf(false)
        private set
    internal var askPermission: () -> Unit = {}

    /** Saves [photos] (newest first, as given). */
    fun save(photos: List<Photo>) {
        if (busy || photos.isEmpty()) return
        if (saveNeedsPermission(context)) {
            pending.value = photos.joinToString(",") { it.key } // keys have no commas (see safeKey)
            askPermission()
            return
        }
        run(photos)
    }

    internal fun answered(granted: Boolean) {
        val keys = pending.value.split(',').filter { it.isNotEmpty() }.toSet()
        pending.value = ""
        if (granted) {
            run(album.photos.value.filter { it.key in keys })
            return
        }
        haptics.reject()
        // Denied and no rationale to show: Android won't ask again, only settings can allow it.
        val activity = context.findActivity()
        if (activity != null && !activity.shouldShowRequestPermissionRationale(Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
            blocked.value = true
        } else {
            toast(NO_STORAGE_TEXT)
        }
    }

    private fun run(photos: List<Photo>) {
        if (photos.isEmpty()) return
        busy = true
        // The copy and its record belong to the app ([work]): they finish even if this screen goes
        // mid-save. Only what the user sees and feels (busy, toast, haptic) belongs to the screen.
        val app = context.applicationContext
        val saving = work.async(Dispatchers.IO) {
            val results = photos.map { it to savePhoto(app, it) }
            val ok = results.filter { it.second == SaveResult.Saved || it.second == SaveResult.AlreadySaved }
            if (ok.isNotEmpty()) album.markSaved(ok.map { it.first.key })
            results
        }
        scope.launch {
            val results = try {
                saving.await()
            } finally {
                busy = false
            }
            val ok = results.count { it.second == SaveResult.Saved || it.second == SaveResult.AlreadySaved }
            val failed = results.size - ok
            when {
                results.size == 1 && results[0].second == SaveResult.Saved -> toast("Saved to Pictures/$SAVE_FOLDER")
                results.size == 1 && results[0].second == SaveResult.AlreadySaved -> toast("Already in Pictures/$SAVE_FOLDER")
                results.size == 1 -> toast("Couldn't save the picture")
                failed == 0 -> toast("Saved $ok to Pictures/$SAVE_FOLDER")
                ok == 0 -> toast("Couldn't save the pictures")
                else -> toast("Saved $ok to Pictures/$SAVE_FOLDER, $failed couldn't be saved")
            }
            if (failed == 0) haptics.confirm() else haptics.reject()
        }
    }
}

private const val NO_STORAGE_TEXT = "Saving needs permission to store pictures"
private const val STORAGE_BLOCKED_TEXT = "Storage isn't allowed. Allow it for CardsNX in Settings, then save again."

/**
 * The saver for [album]; its toasts go to [onToast]. [work] outlives the screen (the repository's
 * scope), so a save that is under way still lands in the gallery and is marked saved if the user leaves.
 */
@Composable
fun rememberPhotoSaver(album: AlbumStore, work: CoroutineScope, onToast: (String) -> Unit): PhotoSaver {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val toast by rememberUpdatedState(onToast)
    val pending = rememberSaveable { mutableStateOf("") }
    val blocked = rememberSaveable { mutableStateOf(false) }
    val saver = remember(album, context, haptics, scope, work) {
        PhotoSaver(context, album, scope, work, haptics, { toast(it) }, pending, blocked)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> saver.answered(granted) }
    saver.askPermission = { launcher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) }
    return saver
}

/** Storage refused for good: say so, and offer the app's settings page (as pairing does for the camera). */
@Composable
fun PhotoSaver.BlockedDialog() {
    if (!blocked.value) return
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = { blocked.value = false },
        containerColor = Cards.Panel2,
        shape = Cards.CardShape,
        title = { Text("Can't save pictures", style = MaterialTheme.typography.titleLarge) },
        text = { Text(STORAGE_BLOCKED_TEXT, style = MaterialTheme.typography.bodyMedium, color = Cards.Muted) },
        confirmButton = {
            TextButton(onClick = {
                blocked.value = false
                context.openAppSettings()
            }) { Text("Open settings", color = Cards.Teal, style = MaterialTheme.typography.labelLarge) }
        },
        dismissButton = {
            TextButton(onClick = { blocked.value = false }) { Text("Cancel", color = Cards.Muted, style = MaterialTheme.typography.labelLarge) }
        },
    )
}
