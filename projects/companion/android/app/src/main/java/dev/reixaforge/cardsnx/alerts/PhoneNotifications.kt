package dev.reixaforge.cardsnx.alerts

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.reixaforge.cardsnx.MainActivity
import dev.reixaforge.cardsnx.R
import dev.reixaforge.cardsnx.data.PhoneAlert

/**
 * The phone's notifications: the Switch's awards and Discord messages while the app isn't on
 * screen (only with "Stay connected" on: otherwise the link pauses as the app goes), and the
 * service's own quiet one. Nothing is posted without Android's notification permission.
 */
class PhoneNotifications(context: Context) {
    private val app = context.applicationContext
    private val manager = app.getSystemService(NotificationManager::class.java)
    private var nextId = FIRST_ALERT_ID

    init {
        manager?.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, "From your Switch", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Awards and Discord messages your Switch gets"
            },
        )
        manager?.createNotificationChannel(
            NotificationChannel(CHANNEL_LINK, "Staying connected", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Shown while the app stays connected to your Switch in the background"
                setShowBadge(false)
            },
        )
    }

    /** Android lets this app post notifications (always below Android 13, once allowed from 13 on). */
    fun allowed(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun post(alert: PhoneAlert) {
        if (!allowed()) return
        val title = when (alert.kind) {
            "achievement" -> "Award unlocked"
            else -> alert.title
        }
        val text = if (alert.kind == "achievement") alert.text else alert.text.ifEmpty { "New message" }
        val n = NotificationCompat.Builder(app, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_cards)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSubText(if (alert.kind == "discord") "Discord" else null)
            .setContentIntent(openApp())
            .setAutoCancel(true)
            .build()
        manager?.notify(nextId, n)
        nextId = if (nextId >= LAST_ALERT_ID) FIRST_ALERT_ID else nextId + 1
    }

    /** The service's notification (Android shows one for as long as it runs). */
    fun linkNotification() = NotificationCompat.Builder(app, CHANNEL_LINK)
        .setSmallIcon(R.drawable.ic_stat_cards)
        .setContentTitle("Connected to your Switch")
        .setContentText("For its awards and Discord messages. Turn it off in Settings.")
        .setContentIntent(openApp())
        .setOngoing(true)
        .setSilent(true)
        .setPriority(NotificationCompat.PRIORITY_MIN)
        .build()

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        app,
        0,
        Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val CHANNEL_ALERTS = "switch-alerts"
        const val CHANNEL_LINK = "switch-link"
        const val LINK_ID = 1
        private const val FIRST_ALERT_ID = 100
        private const val LAST_ALERT_ID = 199
    }
}

/** "Stay connected" (Settings), kept on this phone. Off unless the user turns it on. */
object StayConnectedPrefs {
    private const val FILE = "link"
    private const val KEY = "stayConnected"

    fun load(context: Context): Boolean = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun save(context: Context, on: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
    }
}
