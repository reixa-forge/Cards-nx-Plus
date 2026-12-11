package dev.reixaforge.cardsnx.ui.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import dev.reixaforge.cardsnx.alerts.StayConnectedPrefs
import dev.reixaforge.cardsnx.alerts.StayConnectedService
import dev.reixaforge.cardsnx.data.SwitchRepository
import dev.reixaforge.cardsnx.ui.theme.Cards
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** The largest settings file a restore reads (CardsNX's is a few dozen KB). */
private const val MAX_BACKUP = 384 * 1024

/**
 * A backup file the Switch can take: JSON, an object, with CardsNX's "style" in it (not any JSON
 * file the user happened to pick).
 */
internal fun isSettingsBackup(bytes: ByteArray): Boolean =
    bytes.size in 2..MAX_BACKUP && try {
        (Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) as? JsonObject)?.containsKey("style") == true
    } catch (e: Exception) {
        false
    }

/** Settings' backup rows and "Stay connected": what they do, bound to the repository and this phone. */
class BackupActions(
    val save: () -> Unit,
    val restore: () -> Unit,
    val stayConnected: Boolean,
    val setStayConnected: (Boolean) -> Unit,
)

/**
 * "Back up settings": asks the Switch for CardsNX's settings file, then lets the user pick where on
 * the phone it goes. "Restore settings": a file the user picks, checked, confirmed, then sent back
 * (CardsNX keeps the settings it replaces). "Stay connected": the service that keeps the link in the
 * background, after Android's notification permission (13+) is asked for.
 */
@Composable
internal fun rememberBackupActions(repository: SwitchRepository, onToast: (String) -> Unit): BackupActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val toast by rememberUpdatedState(onToast)
    var pending by remember { mutableStateOf<ByteArray?>(null) }
    var restoring by remember { mutableStateOf<ByteArray?>(null) }
    var stay by remember { mutableStateOf(StayConnectedPrefs.load(context)) }

    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        val bytes = pending
        pending = null
        if (uri == null || bytes == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } != null
                } catch (e: Exception) {
                    false
                }
            }
            toast(if (ok) "Backup saved" else "Couldn't save the backup there")
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        // At most one byte past the limit (too big then), without reading the rest.
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        while (out.size() <= MAX_BACKUP) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                        }
                        out.toByteArray()
                    }
                } catch (e: Exception) {
                    null
                }
            }
            if (bytes != null && isSettingsBackup(bytes)) restoring = bytes
            else toast("That file isn't a CardsNX settings backup")
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) toast("Android won't show your Switch's notifications until you allow them")
    }

    // The file comes while Settings is open: then the user picks where it goes.
    LaunchedEffect(repository) {
        repository.backups.collect { bytes ->
            pending = bytes
            val day = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())
            try {
                create.launch("CardsNX-settings-$day.json")
            } catch (e: ActivityNotFoundException) {
                pending = null
                toast("This phone has no place to save files")
            }
        }
    }

    restoring?.let { bytes ->
        AlertDialog(
            onDismissRequest = { restoring = null },
            containerColor = Cards.Panel2,
            shape = Cards.CardShape,
            title = { Text("Restore these settings?", style = MaterialTheme.typography.titleLarge) },
            text = {
                Text(
                    "CardsNX on your Switch takes them in place of its own (it keeps a copy of the ones it replaces).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Cards.Muted,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    restoring = null
                    if (!repository.restore(bytes)) toast("Your Switch is offline")
                }) { Text("Restore", color = Cards.Teal, style = MaterialTheme.typography.labelLarge) }
            },
            dismissButton = {
                TextButton(onClick = { restoring = null }) { Text("Cancel", color = Cards.Muted, style = MaterialTheme.typography.labelLarge) }
            },
        )
    }

    return BackupActions(
        save = {
            if (repository.askBackup()) toast("Getting the settings from your Switch") else toast("Your Switch is offline")
        },
        restore = {
            try {
                open.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
            } catch (e: ActivityNotFoundException) {
                toast("This phone has no file picker")
            }
        },
        stayConnected = stay,
        setStayConnected = { on ->
            stay = on
            StayConnectedPrefs.save(context, on)
            StayConnectedService.apply(context, on)
            if (on && !notificationsAllowed(context)) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        },
    )
}

private fun notificationsAllowed(context: Context): Boolean =
    Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
