package dev.reixaforge.cardsnx.data

import dev.reixaforge.cardsnx.protocol.Achievements
import dev.reixaforge.cardsnx.protocol.Codec
import dev.reixaforge.cardsnx.protocol.Friends
import dev.reixaforge.cardsnx.protocol.Games
import dev.reixaforge.cardsnx.protocol.Homebrew
import dev.reixaforge.cardsnx.protocol.Profile
import dev.reixaforge.cardsnx.protocol.Settings
import dev.reixaforge.cardsnx.protocol.SwitchMessage
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Runs file jobs one after the other on [dispatcher], in the order they were posted. */
internal class WriteQueue(dispatcher: CoroutineDispatcher) {
    private val jobs = Channel<() -> Unit>(Channel.UNLIMITED)

    init {
        CoroutineScope(SupervisorJob() + dispatcher).launch {
            for (job in jobs) {
                try {
                    job()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // A failed write only costs the cache entry; the app goes on.
                }
            }
        }
    }

    fun post(job: () -> Unit) {
        jobs.trySend(job)
    }

    /** Runs [job] after everything posted before it and returns its result. */
    suspend fun <T> run(job: () -> T): T {
        val done = CompletableDeferred<T>()
        jobs.trySend {
            try {
                done.complete(job())
            } catch (e: Exception) {
                done.completeExceptionally(e)
            }
        }
        return done.await()
    }

    suspend fun flush() = run {}
}

/** Writes [bytes] to [file] through a temporary file, so a crash never leaves half a file. */
internal fun writeAtomically(file: File, bytes: ByteArray) {
    file.parentFile?.mkdirs()
    val tmp = File(file.parentFile, file.name + ".tmp")
    tmp.writeBytes(bytes)
    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
}

/** Keys that arrive from the network become file names: letters, digits, `_`, `-`, `.` only, no `..`. */
internal fun safeKey(key: String): Boolean = key.isNotEmpty() && key.length <= 64 && !key.contains("..") && key.all { it.isLetterOrDigit() && it.code < 128 || it == '_' || it == '-' || it == '.' }

/** What [DiskCache.load] found; null / empty where nothing was saved. */
class CachedData(
    val games: Games?,
    val homebrew: Homebrew?,
    val profile: Profile?,
    val friends: Friends?,
    val achievements: Achievements?,
    val settings: Settings?,
    val faces: Map<String, File>,
)

/**
 * JSON snapshots of the last games, homebrew, profile, friends, achievements and settings (plus the
 * profile pictures as JPEG files), kept in [dir] so the app starts with data. Files are written one
 * at a time on [dispatcher] (never the main thread); [load] reads them at startup.
 */
class DiskCache(private val dir: File, dispatcher: CoroutineDispatcher = Dispatchers.IO) {
    private val queue = WriteQueue(dispatcher)
    private val facesDir = File(dir, "faces")

    /** Saves [msg] if it is one of the cached kinds; anything else is ignored. */
    fun save(msg: SwitchMessage) {
        val (name, json) = when (msg) {
            is Games -> "games" to buildJsonObject {
                put("type", "games")
                put("games", buildJsonArray {
                    msg.games.forEach {
                        add(buildJsonObject {
                            put("tid", it.tid)
                            put("name", it.name)
                            if (it.own.isNotEmpty()) put("own", it.own)
                        })
                    }
                })
                put("order", buildJsonArray { msg.order.forEach { add(JsonPrimitive(it)) } })
            }
            is Homebrew -> "homebrew" to buildJsonObject {
                put("type", "homebrew")
                put("list", buildJsonArray {
                    msg.list.forEach { add(buildJsonObject { put("name", it.name); put("path", it.path) }) }
                })
            }
            is Profile -> "profile" to buildJsonObject {
                put("type", "profile")
                put("name", msg.name)
                put("code", msg.code)
                put("minutes", msg.minutes)
                put("games", msg.games)
                put("top", buildJsonArray {
                    msg.top.forEach {
                        add(buildJsonObject {
                            put("tid", it.tid); put("name", it.name); put("minutes", it.minutes); put("last", it.last)
                        })
                    }
                })
            }
            is Friends -> "friends" to buildJsonObject {
                put("type", "friends")
                put("friends", buildJsonArray {
                    msg.friends.forEach {
                        add(buildJsonObject {
                            put("id", it.id); put("name", it.name); put("status", it.status); put("last", it.last); put("fav", it.fav)
                        })
                    }
                })
            }
            is Achievements -> "achievements" to buildJsonObject {
                put("type", "achievements")
                put("watching", msg.watching)
                put("hours", msg.hours)
                put("played", msg.played)
                put("earned", buildJsonArray {
                    msg.earned.forEach {
                        add(buildJsonObject {
                            put("game", it.game); put("name", it.name); put("about", it.about); put("tier", it.tier); put("when", it.`when`)
                        })
                    }
                })
                put("left", buildJsonArray {
                    msg.left.forEach { add(buildJsonObject { put("name", it.name); put("about", it.about); put("tier", it.tier) }) }
                })
            }
            is Settings -> "settings" to buildJsonObject {
                put("type", "settings")
                put("values", JsonObject(msg.values))
            }
            else -> return
        }
        val bytes = json.toString().toByteArray()
        queue.post { writeAtomically(File(dir, "$name.json"), bytes) }
    }

    /** Saves a profile picture (`me` or a friend id) and returns its file; null if it couldn't be written. */
    suspend fun saveFace(id: String, jpeg: ByteArray): File? {
        if (!safeKey(id)) return null
        return try {
            queue.run {
                File(facesDir, "$id.jpg").also { writeAtomically(it, jpeg) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** Waits until everything saved so far is on disk. */
    suspend fun flush() = queue.flush()

    /** Deletes everything kept (the snapshots and the profile pictures), after the writes posted so far. */
    suspend fun clear() = queue.run { dir.deleteRecursively(); Unit }

    /** Reads what an earlier run saved (on the cache's dispatcher, after earlier writes). Broken or missing files count as nothing. */
    suspend fun load(): CachedData = queue.run(::loadNow)

    private fun loadNow(): CachedData {
        fun read(name: String): SwitchMessage? =
            try {
                File(dir, "$name.json").takeIf { it.isFile }?.readText()?.let(Codec::decode)
            } catch (e: Exception) {
                null
            }
        val faces = facesDir.listFiles { f -> f.isFile && f.name.endsWith(".jpg") }
            ?.associate { it.name.removeSuffix(".jpg") to it }
            ?: emptyMap()
        return CachedData(
            read("games") as? Games,
            read("homebrew") as? Homebrew,
            read("profile") as? Profile,
            read("friends") as? Friends,
            read("achievements") as? Achievements,
            read("settings") as? Settings,
            faces,
        )
    }
}
