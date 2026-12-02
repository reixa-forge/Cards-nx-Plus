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
 * that is already there is ignored. At most [max] photos are kept: the oldest go, files and all.
 *
 * Nothing touches the disk on the calling thread: the album found on disk is read by a job on
 * [dispatcher] (so [photos] starts empty and fills when it ran), and so are all writes. A photo shows
 * in [photos] once its file is complete.
 */
class AlbumStore(dir: File, dispatcher: CoroutineDispatcher = Dispatchers.IO, private val max: Int = 600) {
    private val albumDir = File(dir, "album")
    private val queue = WriteQueue(dispatcher)
    private val claimed = HashSet<String>()

    private val _photos = MutableStateFlow<List<Photo>>(emptyList())
    val photos: StateFlow<List<Photo>> = _photos.asStateFlow()

    init {
        // First in the queue, so every add() lands after it.
        queue.post {
            val found = scan()
            synchronized(claimed) { found.forEach { claimed += it.key } }
            _photos.update { (it + found).distinctBy(Photo::key).sortedByDescending(Photo::key) }
            trim()
        }
    }

    /** Stores [pic] (once per key). */
    fun add(pic: Pic) {
        if (!safeKey(pic.key)) return
        synchronized(claimed) { if (!claimed.add(pic.key)) return }
        val photo = Photo(pic.key, File(albumDir, pic.key + ".jpg"), pic.game ?: "", pic.video)
        queue.post {
            try {
                if (_photos.value.any { it.key == photo.key }) return@post
                val meta = buildJsonObject {
                    put("game", photo.game)
                    put("video", photo.video)
                }.toString().toByteArray()
                writeAtomically(File(albumDir, pic.key + ".json"), meta)
                writeAtomically(photo.file, pic.jpeg)
            } catch (e: Exception) {
                synchronized(claimed) { claimed.remove(pic.key) }
                return@post
            }
            _photos.update { (it + photo).sortedByDescending(Photo::key) }
            trim()
        }
    }

    /** Waits until everything added so far (and the first read of the disk) is done. */
    suspend fun flush() = queue.flush()

    /** Drops the oldest photos beyond [max]. Runs in the queue. */
    private fun trim() {
        val all = _photos.value
        if (all.size <= max) return
        val gone = all.drop(max)
        _photos.value = all.take(max)
        for (p in gone) {
            // The key stays claimed: a photo that old isn't wanted back.
            p.file.delete()
            File(albumDir, p.key + ".json").delete()
        }
    }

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
