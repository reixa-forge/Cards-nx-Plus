package dev.reixaforge.cardsnx

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import coil3.ImageLoader
import dev.reixaforge.cardsnx.connection.OkHttpProber
import dev.reixaforge.cardsnx.connection.SwitchConnection
import dev.reixaforge.cardsnx.data.AlbumStore
import dev.reixaforge.cardsnx.data.DiskCache
import dev.reixaforge.cardsnx.data.IconLoader
import dev.reixaforge.cardsnx.data.SwitchRepository
import dev.reixaforge.cardsnx.pairing.Discovery
import dev.reixaforge.cardsnx.pairing.PairingStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient

class CardsNxApp : Application() {
    /** Built on first use (not in onCreate), so nothing starts in processes that never show the UI. */
    val graph: AppGraph by lazy { AppGraph(this) }
}

/**
 * The app's objects, by hand: one [OkHttpClient], the pairing store, the one [SwitchConnection] and
 * the [SwitchRepository]. The repository is built right after the connection and before anything
 * starts it, because the connection's messages are not replayed.
 */
class AppGraph(context: Context) {
    private val app = context.applicationContext
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val client = OkHttpClient()

    val pairing = PairingStore(
        PreferenceDataStoreFactory.create(scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) {
            app.preferencesDataStoreFile("pairing")
        },
    )

    val connection = SwitchConnection(
        client = client,
        scope = scope,
        discovery = Discovery(OkHttpProber(client)),
        network = AndroidNetworkInfo(app),
        onIpChanged = { ip ->
            val p = pairing.paired.first()
            if (p != null && p.ip != ip) pairing.save(p.copy(ip = ip))
        },
    )

    val repository = SwitchRepository(
        connection,
        DiskCache(File(app.filesDir, "cache")),
        AlbumStore(app.filesDir),
        scope,
    )

    val icons: ImageLoader = IconLoader.create(app, client, app.cacheDir)
}

val Context.graph: AppGraph get() = (applicationContext as CardsNxApp).graph
