package dev.reixaforge.cardsnx.connection.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.content.ContextCompat
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The USB cable to the Switch's dock: while the Switch's CardsNX accessory is attached and open,
 * a [UsbRelay] serves 127.0.0.1:8765 and [ready] is true once the Switch answers. Started by
 * [attach] (Android opened [dev.reixaforge.cardsnx.UsbAttachActivity]) or [check] (the app
 * started with the cable already in); ended by unplugging (the relay's read fails, and Android
 * says the accessory went).
 */
class UsbLink(context: Context, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    private val usb: UsbManager? = app.getSystemService(UsbManager::class.java)

    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private val _status = MutableStateFlow<String?>(null)
    /** What the cable link is doing (null: no cable), for the status pill while it isn't online. */
    val status: StateFlow<String?> = _status.asStateFlow()

    private val lock = Any()
    private var relay: UsbRelay? = null
    private var fd: ParcelFileDescriptor? = null
    private var watch: Job? = null

    init {
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_ACCESSORY_DETACHED)
            addAction(ACTION_PERMISSION)
        }
        ContextCompat.registerReceiver(
            app,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    when (intent.action) {
                        UsbManager.ACTION_USB_ACCESSORY_DETACHED -> close()
                        // (asked again only by the next plug-in, never in a loop after a "no")
                        ACTION_PERMISSION -> if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) check()
                    }
                }
            },
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    /** The accessory Android handed over (permission comes with it), or any that is attached. */
    fun attach(accessory: UsbAccessory?) {
        if (accessory != null && isOurs(accessory)) open(accessory) else check()
    }

    /** Opens the Switch's accessory if it is attached; asks for permission once if needed. */
    fun check() {
        val manager = usb ?: return
        val accessory = try {
            manager.accessoryList?.firstOrNull(::isOurs)
        } catch (e: RuntimeException) {
            null
        } ?: return
        if (manager.hasPermission(accessory)) {
            open(accessory)
        } else {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val intent = Intent(ACTION_PERMISSION).setPackage(app.packageName)
            _status.value = "asking for permission"
            try {
                manager.requestPermission(accessory, PendingIntent.getBroadcast(app, 0, intent, flags))
            } catch (e: RuntimeException) {
                // No USB service to ask: stays on Wi-Fi.
            }
        }
    }

    private fun isOurs(a: UsbAccessory) = a.manufacturer == MANUFACTURER && a.model == MODEL

    private fun open(accessory: UsbAccessory) {
        synchronized(lock) {
            if (relay != null) return
            val pfd = try {
                usb?.openAccessory(accessory)
            } catch (e: RuntimeException) {
                null
            }
            if (pfd == null) {
                _status.value = "couldn't open the cable"
                return
            }
            // The streams don't close the descriptor (the pfd owns it and closes it once, in [ended]).
            val r = UsbRelay(
                object : FilterInputStream(FileInputStream(pfd.fileDescriptor)) {
                    override fun close() = Unit
                },
                object : FilterOutputStream(FileOutputStream(pfd.fileDescriptor)) {
                    override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                    override fun close() = Unit
                },
                onEnded = { ended(pfd) },
            )
            if (!r.start()) {
                _status.value = "port 8765 is in use on the phone"
                closeQuietly(pfd)
                return
            }
            relay = r
            fd = pfd
            watch = scope.launch {
                launch { r.status.collect { _status.value = it } }
                r.ready.collect { _ready.value = it }
            }
        }
    }

    /** Unplugged (or the link broke): back to Wi-Fi. */
    fun close() {
        val r = synchronized(lock) { relay } ?: return
        r.stop() // (calls ended)
    }

    private fun ended(pfd: ParcelFileDescriptor) {
        synchronized(lock) {
            if (fd !== pfd) return
            val last = relay?.status?.value
            watch?.cancel()
            watch = null
            relay = null
            fd = null
            _ready.value = false
            _status.value = "cable link ended (${last ?: "unplugged"})"
        }
        closeQuietly(pfd)
    }

    private fun closeQuietly(pfd: ParcelFileDescriptor) {
        try {
            pfd.close()
        } catch (e: IOException) {
        }
    }

    companion object {
        /** What the Switch's daemon presents itself as (usb_link.hpp's kStrings). */
        const val MANUFACTURER = "reixa-forge"
        const val MODEL = "CardsNX"
        const val HOST = "127.0.0.1"
        private const val ACTION_PERMISSION = "dev.reixaforge.cardsnx.USB_PERMISSION"
    }
}
