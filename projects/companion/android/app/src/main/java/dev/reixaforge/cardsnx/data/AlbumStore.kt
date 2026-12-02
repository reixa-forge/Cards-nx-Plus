package dev.reixaforge.cardsnx.data

import dev.reixaforge.cardsnx.protocol.Pic
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

data class Photo(val key: String, val file: File, val game: String, val video: Boolean)

/**
 * The screenshots and videos' still pictures that came from the Switch, as `album/<key>.jpg` under
 * [dir] (plus `<key>.json` with the game and the video flag). [photos] is newest first by key; a key
 * that is already there is ignored. Files are written on [dispatcher], and a photo shows in [photos]
 * once its file is complete.
 */
class AlbumStore(dir: File, dispatcher: CoroutineDispatcher = Dispatchers.IO) {
    private val albumDir = File(dir, "album")
    private val queue = WriteQueue(dispatcher)
    private val claimed = HashSet<String>()

    private val _photos = MutableStateFlow(scan())
    val photos: StateFlow<List<Photo>> = _photos.asStateFlow()

    init {
        _photos.value.forEach { claimed += it.key }
    }

    /** Stores [pic] (once per key). */
    fun add(pic: Pic) {
        if (!safeKey(pic.key)) return
        synchronized(claimed) { if (!claimed.add(pic.key)) return }
        val photo = Photo(pic.key, File(albumDir, pic.key + ".jpg"), pic.game ?: "", pic.video)
        val meta = buildJsonObject {
            put("game", photo.game)
            put("video", photo.video)
        }.toString().toByteArray()
        queue.post {
            try {
                writeAtomically(File(albumDir, pic.key + ".json"), meta)
                writeAtomically(photo.file, pic.jpeg)
            } catch (e: java.io.IOException) {
                synchronized(claimed) { claimed.remove(pic.key) }
                return@post
            }
            _photos.update { (it + photo).sortedByDescending(Photo::key) }
        }
    }

    /** Waits until everything added so far is on disk. */
    suspend fun flush() = queue.flush()

    private fun scan(): List<Photo> =
        (albumDir.listFiles { f -> f.isFile && f.name.endsWith(".jpg") } ?: emptyArray())
            .mapNotNull { f ->
                val key = f.name.removeSuffix(".jpg")
                if (!safeKey(key)) return@mapNotNull null
                val meta = try {
                    Json.parseToJsonElement(File(albumDir, "$key.json").readText()) as? JsonObject
                } catch (e: Exception) {
                    null
                }
                Photo(key, f, (meta?.get("game") as? JsonPrimitive)?.contentOrNull ?: "", (meta?.get("video") as? JsonPrimitive)?.booleanOrNull ?: false)
            }
            .sortedByDescending(Photo::key)
}
