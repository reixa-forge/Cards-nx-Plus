package dev.reixaforge.cardsnx.data

import android.content.Context
import coil3.ImageLoader
import coil3.disk.DiskCache as CoilDiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ImageRequest
import java.io.File
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath

/** Coil loader for game icons: OkHttp, a memory cache and a 50 MB disk cache under [cacheDir]. */
object IconLoader {
    const val DISK_BYTES = 50L * 1024 * 1024

    fun create(context: Context, client: OkHttpClient, cacheDir: File): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { client })) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.15).build() }
            .diskCache { CoilDiskCache.Builder().directory(File(cacheDir, "icons").toOkioPath()).maxSizeBytes(DISK_BYTES).build() }
            .build()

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
