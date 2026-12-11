package dev.reixaforge.cardsnx

import android.app.Application
import android.content.Context
import android.net.Network
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import coil3.ImageLoader
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import dev.reixaforge.cardsnx.alerts.PhoneNotifications
import dev.reixaforge.cardsnx.connection.ConnectionKeeper
import dev.reixaforge.cardsnx.connection.LanNetwork
import dev.reixaforge.cardsnx.connection.LinkControl
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.connection.OkHttpProber
import dev.reixaforge.cardsnx.pairing.PairedSwitch
import dev.reixaforge.cardsnx.connection.SwitchConnection
import dev.reixaforge.cardsnx.connection.usb.UsbLink
import dev.reixaforge.cardsnx.data.AlbumStore
import dev.reixaforge.cardsnx.data.DiskCache
import dev.reixaforge.cardsnx.data.FilesModel
import dev.reixaforge.cardsnx.data.SwitchFiles
import dev.reixaforge.cardsnx.data.IconLoader
import dev.reixaforge.cardsnx.data.NextendoClient
import dev.reixaforge.cardsnx.data.OnlineModel
import dev.reixaforge.cardsnx.data.SwitchRepository
import dev.reixaforge.cardsnx.pairing.Discovery
import dev.reixaforge.cardsnx.pairing.PairingStore
import dev.reixaforge.cardsnx.update.UpdateChecker
import dev.reixaforge.cardsnx.update.UpdateInstaller
import dev.reixaforge.cardsnx.ui.files.DownloadsFolder
import dev.reixaforge.cardsnx.update.UpdateModel
import dev.reixaforge.cardsnx.ui.online.OnlineFeed
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient

class CardsNxApp : Application() {
    /** Built on first use (not in onCreate), so nothing starts in processes that never show the UI. */
    val graph: AppGraph by lazy { AppGraph(this) }
}

/**
 * The app's objects, by hand: the Wi-Fi network and its [OkHttpClient]s, the pairing store, the
 * one [SwitchConnection] and the [SwitchRepository]. The repository is built right after the
 * connection and before anything starts it, because the connection's messages are not replayed.
 * Built on the main thread (it observes the process lifecycle).
 */
class AppGraph(context: Context) {
    private val app = context.applicationContext
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The plain client, on the default network; one connection pool and thread pool for all. */
    private val http = OkHttpClient()

    /** Everything that talks to the Switch uses [LanNetwork.client]: sockets bound to the Wi-Fi. */
    val lan = LanNetwork<Network>(http) { it.socketFactory }

    /** The USB cable to the Switch's dock (the phone plugged into it): first choice while it is up. */
    val usb = UsbLink(app, scope)

    /**
     * The client for the Switch: over the cable, a plain one that keeps no idle connections (each
     * holds one of the cable's few channels); otherwise the one bound to the Wi-Fi.
     */
    private val usbHttp = http.newBuilder().connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).build()
    private val switchClient: () -> OkHttpClient = { if (usb.ready.value) usbHttp else lan.client() }
    private val network = AndroidNetworkInfo(app, lan)

    val pairing = PairingStore(
        PreferenceDataStoreFactory.create(scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) {
            app.preferencesDataStoreFile("pairing")
        },
    )

    val connection = SwitchConnection(
        clients = switchClient,
        scope = scope,
        discovery = Discovery(OkHttpProber(lan::client)),
        network = network,
        onIpChanged = { ip ->
            val p = pairing.paired.first()
            if (p != null && p.ip != ip) pairing.save(p.copy(ip = ip))
        },
        direct = { if (usb.ready.value) UsbLink.HOST else null },
    ).also { c ->
        // The cable came or went: the link moves to it, or back to the Wi-Fi.
        scope.launch { usb.ready.drop(1).distinctUntilChanged().collect { c.reroute() } }
        usb.check() // (the app started with the phone already plugged in)
    }

    val repository = SwitchRepository(
        connection,
        DiskCache(File(app.filesDir, "cache")),
        AlbumStore(app.filesDir),
        scope,
    )

    val icons: ImageLoader = IconLoader.create(app, switchClient, app.cacheDir)

    /**
     * The notification shade: the Switch's awards and Discord messages while the app isn't on screen
     * (on screen they show as the usual snackbar). They only come in the background with "Stay
     * connected" on, since the link pauses as the app goes otherwise.
     */
    val notifications = PhoneNotifications(app).also { n ->
        scope.launch {
            repository.alerts.collect { alert ->
                val onScreen = withContext(Dispatchers.Main) {
                    ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                }
                if (!onScreen) n.post(alert)
            }
        }
    }

    /** The Files screen: the Switch's SD card (read-only); downloads go on while the app lives. */
    val files = FilesModel(
        SwitchFiles(switchClient),
        address = {
            pairing.paired.first()?.let { p -> ((connection.state.value as? LinkState.Online)?.ip ?: p.ip)?.let { it to p.key } }
        },
        scope = scope,
        target = DownloadsFolder(app),
    )

    /**
     * "Check for updates" (Settings, only on the user's tap): GitHub is on the internet, so this
     * uses [http] on the default network, never the Wi-Fi-bound Switch client.
     */
    val updates = UpdateModel(
        UpdateChecker(http, currentVersionCode = BuildConfig.VERSION_CODE),
        UpdateInstaller.dir(app),
        scope,
    )

    /**
     * The Online tab: nextendo.network's live counts and game pictures. On the internet, so [http]
     * on the default network (never the Switch's Wi-Fi-bound client), with its own image cache.
     */
    val online: OnlineFeed = NextendoClient(http).let { client ->
        OnlineFeed(
            OnlineModel(client::fetch, scope),
            IconLoader.create(app, { http }, File(app.cacheDir, "nextendo")),
            client::iconUrl,
        )
    }

    /** Connects while the app is in the foreground, for as long as the process lives. */
    val keeper = ConnectionKeeper(
        pairing.paired,
        object : LinkControl {
            override fun start(paired: PairedSwitch) = connection.start(paired)
            override fun pause() = connection.pause()
            override fun resume() = connection.resume()
            override fun stop() = connection.stop()
            override fun nudge() = connection.nudge()
        },
        ProcessLifecycleOwner.get().lifecycle,
        // Main: lifecycle observers are added and called on the main thread.
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        // A Wi-Fi that comes up or changes while not online: retry now, not after the backoff.
        wifi = lan.current,
    )
}

val Context.graph: AppGraph get() = (applicationContext as CardsNxApp).graph
