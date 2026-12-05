package dev.reixaforge.cardsnx.data

import android.content.Context
import coil3.ImageLoader
import coil3.disk.DiskCache as CoilDiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ImageRequest
import java.io.File
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Path.Companion.toOkioPath

/**
 * Coil loader for game icons: OkHttp, a memory cache and a 50 MB disk cache under [cacheDir].
 * Each request goes through the client [clients] gives at that moment (the one bound to the Wi-Fi).
 */
object IconLoader {
    const val DISK_BYTES = 50L * 1024 * 1024

    fun create(context: Context, clients: () -> OkHttpClient, cacheDir: File): ImageLoader {
        // Coil asks for its call factory once; this one picks the current client per call.
        val calls = object : Call.Factory {
            override fun newCall(request: Request): Call = clients().newCall(request)
        }
        return ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { calls })) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.15).build() }
            .diskCache { CoilDiskCache.Builder().directory(File(cacheDir, "icons").toOkioPath()).maxSizeBytes(DISK_BYTES).build() }
            .build()
    }

    /**
     * The request for one game's icon. Both caches are keyed by [tid], not by the URL, so a new
     * Switch IP doesn't load every icon again.
     */
    fun request(context: Context, ip: String, key: String, tid: String): ImageRequest =
        ImageRequest.Builder(context)
            .data(iconUrl(ip, key, tid))
            .memoryCacheKey(tid)
            .diskCacheKey(tid)
            .build()
}
