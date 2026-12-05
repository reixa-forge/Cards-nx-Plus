package dev.reixaforge.cardsnx.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

/**
 * Hands a downloaded APK to Android's own installer. Android checks the signature itself: an APK
 * signed with another key than the installed app is refused there, not here.
 */
object UpdateInstaller {
    /** Where [UpdateModel] downloads to: `cache/update/`, the only folder the FileProvider shares for this. */
    fun dir(context: Context): File = File(context.cacheDir, "update")

    /** Whether the user let this app install apps ("Install unknown apps"). */
    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    /** The system screen where the user allows this app to install apps. */
    fun permissionIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))

    /** The system installer for [apk], with read access to it through the FileProvider. */
    fun installIntent(context: Context, apk: File): Intent {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", apk)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /**
     * Opens the "Install unknown apps" setting first if this app may not install yet (returns false:
     * call again once the user is back), else the system installer for [apk] (returns true).
     */
    fun install(context: Context, apk: File): Boolean {
        val newTask = if (context is android.app.Activity) 0 else Intent.FLAG_ACTIVITY_NEW_TASK
        return try {
            if (!canInstall(context)) {
                context.startActivity(permissionIntent(context).addFlags(newTask))
                false
            } else {
                context.startActivity(installIntent(context, apk).addFlags(newTask))
                true
            }
        } catch (e: ActivityNotFoundException) {
            false
        }
    }
}
