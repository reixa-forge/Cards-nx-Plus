package dev.reixaforge.cardsnx.ui.files

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import dev.reixaforge.cardsnx.data.DownloadSink
import dev.reixaforge.cardsnx.data.DownloadTarget
import java.io.File
import java.io.IOException

/** The folder under Download that files from the Switch go to. */
const val DOWNLOAD_FOLDER = "CardsNX"

/**
 * Files from the Switch go to the phone's `Download/CardsNX`: through MediaStore on Android 10+
 * (no permission; a name that is taken gets " (1)"), the public folder before (the screen asks for
 * storage first, see [saveNeedsPermission]). Until done a file is pending (10+) or a hidden
 * `.part` (8–9), so a stopped download never shows up as a broken file.
 */
class DownloadsFolder(context: Context) : DownloadTarget {
    private val app = context.applicationContext

    override fun open(name: String, size: Long): DownloadSink? = try {
        if (Build.VERSION.SDK_INT >= 29) openMediaStore(name) else openPublic(name)
    } catch (e: Exception) {
        null
    }

    @RequiresApi(29)
    private fun openMediaStore(name: String): DownloadSink? {
        val resolver = app.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mimeOf(name))
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + DOWNLOAD_FOLDER)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) ?: return null
        val out = try {
            resolver.openOutputStream(uri) ?: throw IOException("no output stream")
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            return null
        }
        return DownloadSink(
            out,
            commit = {
                resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                "${Environment.DIRECTORY_DOWNLOADS}/$DOWNLOAD_FOLDER"
            },
            abort = { resolver.delete(uri, null, null) },
        )
    }

    @Suppress("DEPRECATION") // The public folder is the way on Android 8–9.
    private fun openPublic(name: String): DownloadSink? {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), DOWNLOAD_FOLDER)
        if (!dir.isDirectory && !dir.mkdirs()) return null
        val target = freeName(dir, name)
        val part = File(dir, ".${target.name}.part")
        val out = part.outputStream()
        return DownloadSink(
            out,
            commit = {
                if (!part.renameTo(target)) {
                    part.delete()
                    throw IOException("rename failed")
                }
                MediaScannerConnection.scanFile(app, arrayOf(target.path), arrayOf(mimeOf(name)), null)
                "${Environment.DIRECTORY_DOWNLOADS}/$DOWNLOAD_FOLDER"
            },
            abort = {
                runCatching { out.close() }
                part.delete()
            },
        )
    }

    private fun mimeOf(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }
}

/** [name] in [dir], or "name (1).ext", "name (2).ext", … if taken. */
internal fun freeName(dir: File, name: String): File {
    var f = File(dir, name)
    if (!f.exists()) return f
    val dot = name.lastIndexOf('.')
    val stem = if (dot > 0) name.substring(0, dot) else name
    val ext = if (dot > 0) name.substring(dot) else ""
    var i = 1
    while (f.exists()) f = File(dir, "$stem (${i++})$ext")
    return f
}
