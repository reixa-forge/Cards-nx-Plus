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
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import dev.reixaforge.cardsnx.data.Photo
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class SaveResult { Saved, AlreadySaved, NeedsPermission, Failed }

/** The folder under Pictures that saved photos go to. */
const val SAVE_FOLDER = "CardsNX"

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
    photo.file.copyTo(target)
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

/** Opens the system share sheet for [photo]; false if nothing can take it. */
fun sharePhoto(context: Context, photo: Photo): Boolean = try {
    val uri = FileProvider.getUriForFile(context, fileAuthority(context), photo.file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("image/jpeg")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, null))
    true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: IllegalArgumentException) {
    false
}
