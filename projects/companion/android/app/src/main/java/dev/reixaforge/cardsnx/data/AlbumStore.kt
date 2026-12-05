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

/** A photo kept on this phone; [saved] once it went to the phone's gallery (kept across restarts). */
data class Photo(val key: String, val file: File, val game: String, val video: Boolean, val saved: Boolean = false)

/**
 * The screenshots and videos' still pictures that came from the Switch, as `album/<key>.jpg` under
 * [dir] (plus `<key>.json` with the game, the video flag and whether it was saved). [photos] is newest
 * first by key; a key that is already there is ignored. At most [max] photos are kept: the oldest go,
 * files and all.
 *
 * [fresh] holds the keys of photos that came while the app ran and are newer than the oldest held
 * (so not from "Load older"), until they are seen ([markSeen]) or saved ([markSaved]); each such
 * arrival is also told to [onNew].
 *
 * Nothing touches the disk on the calling thread: the album found on disk is read by a job on
 * [dispatcher] (so [photos] starts empty and fills when it ran), and so are all writes. A photo shows
 * in [photos] once its file is complete.
 */
class AlbumStore(dir: File, dispatcher: CoroutineDispatcher = Dispatchers.IO, val max: Int = 600) {
    private val albumDir = File(dir, "album")
    private val queue = WriteQueue(dispatcher)
    private val claimed = HashSet<String>()

    private val _photos = MutableStateFlow<List<Photo>>(emptyList())
    val photos: StateFlow<List<Photo>> = _photos.asStateFlow()

    private val _fresh = MutableStateFlow<Set<String>>(emptySet())
    /** Keys of the photos that are new to the user (the page's teal dot). */
    val fresh: StateFlow<Set<String>> = _fresh.asStateFlow()

    /** Told (on the store's dispatcher) of every new photo, i.e. one not from "Load older". */
    @Volatile var onNew: ((Photo) -> Unit)? = null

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
            val held = _photos.value
            try {
                if (held.any { it.key == photo.key }) return@post
                writeMeta(photo)
                writeAtomically(photo.file, pic.jpeg)
            } catch (e: Exception) {
                synchronized(claimed) { claimed.remove(pic.key) }
                return@post
            }
            // As the page: older than the oldest held means it came from "Load older".
            val older = held.isNotEmpty() && photo.key < held.last().key
            _photos.update { (it + photo).sortedByDescending(Photo::key) }
            trim()
            if (!older && _photos.value.any { it.key == photo.key }) {
                _fresh.update { it + photo.key }
                onNew?.invoke(photo)
            }
        }
    }

    /** Deletes [key] from this phone (files too). It may come from the Switch again later. */
    fun remove(key: String) {
        _fresh.update { it - key }
        queue.post {
            val gone = _photos.value.firstOrNull { it.key == key } ?: return@post
            _photos.update { list -> list.filter { it.key != key } }
            gone.file.delete()
            File(albumDir, "$key.json").delete()
            synchronized(claimed) { claimed.remove(key) }
        }
    }

    /**
     * Forgets the whole album: the photos, their `.json` index files and the list in memory. Runs
     * in the queue, after the writes posted so far; keys can be added again afterwards.
     */
    suspend fun clear() = queue.run {
        _photos.value = emptyList()
        _fresh.value = emptySet()
        synchronized(claimed) { claimed.clear() }
        albumDir.deleteRecursively()
        Unit
    }

    /** The user saw [key]: it is no longer new. */
    fun markSeen(key: String) {
        _fresh.update { it - key }
    }

    /** [keys] went to the phone's gallery: remembered on disk, and no longer new. */
    fun markSaved(keys: Collection<String>) {
        val set = keys.toSet()
        _fresh.update { it - set }
        queue.post {
            val changed = _photos.value.filter { it.key in set && !it.saved }.map { it.copy(saved = true) }
            for (p in changed) {
                try {
                    writeMeta(p)
                } catch (e: Exception) {
                    // Only the flag is lost: "Save new" would offer it once more.
                }
            }
            val byKey = changed.associateBy(Photo::key)
            _photos.update { list -> list.map { byKey[it.key] ?: it } }
        }
    }

    private fun writeMeta(photo: Photo) {
        val meta = buildJsonObject {
            put("game", photo.game)
            put("video", photo.video)
            put("saved", photo.saved)
        }.toString().toByteArray()
        writeAtomically(File(albumDir, photo.key + ".json"), meta)
    }

    /** Waits until everything added so far (and the first read of the disk) is done. */
    suspend fun flush() = queue.flush()

    /** Drops the oldest photos beyond [max]. Runs in the queue. */
    private fun trim() {
        val all = _photos.value
        if (all.size <= max) return
        val gone = all.drop(max)
        _photos.value = all.take(max)
        _fresh.update { f -> f - gone.map(Photo::key).toSet() }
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
                Photo(
                    key,
                    f,
                    (meta?.get("game") as? JsonPrimitive)?.contentOrNull ?: "",
                    (meta?.get("video") as? JsonPrimitive)?.booleanOrNull ?: false,
                    (meta?.get("saved") as? JsonPrimitive)?.booleanOrNull ?: false,
                )
            }
            .sortedByDescending(Photo::key)
}
