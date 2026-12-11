package dev.reixaforge.cardsnx.alerts

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.reixaforge.cardsnx.graph

/**
 * "Stay connected" (Settings): keeps the link to the Switch up while the app is in the
 * background, so its awards and Discord messages become notifications. Android shows the
 * service's own notification meanwhile. Off by default; it costs battery, on the phone and the
 * Switch (whose Wi-Fi stays busy).
 */
class StayConnectedService : Service() {
    override fun onCreate() {
        super.onCreate()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, PhoneNotifications.LINK_ID, graph.notifications.linkNotification(), type)
        graph.keeper.hold(true)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        graph.keeper.hold(false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        /** Starts or stops the service as [on] says (from the app's own screen: Android lets it start there). */
        fun apply(context: Context, on: Boolean) {
            val intent = Intent(context, StayConnectedService::class.java)
            if (on) {
                try {
                    ContextCompat.startForegroundService(context, intent)
                } catch (e: IllegalStateException) {
                    // Not allowed from the background (Android 12+): it starts the next time the app opens.
                }
            } else {
                context.stopService(intent)
            }
        }
    }
}
