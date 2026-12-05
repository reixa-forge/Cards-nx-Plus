package dev.reixaforge.cardsnx.protocol

import java.util.Base64

class Pic(val kind: String, val key: String, val jpeg: ByteArray, val game: String?, val video: Boolean) {
    override fun equals(other: Any?): Boolean =
        other is Pic && kind == other.kind && key == other.key && game == other.game && video == other.video &&
            jpeg.contentEquals(other.jpeg)

    override fun hashCode(): Int = ((kind.hashCode() * 31 + key.hashCode()) * 31 + jpeg.contentHashCode()) * 31 + video.hashCode()

    override fun toString(): String = "Pic($kind, $key, ${jpeg.size} bytes, game=$game, video=$video)"
}

/** Puts the base64 parts of a picture back together. Not thread-safe: use from one thread. */
class PicAssembler {
    private class Entry(val parts: Int, val game: String?, val video: Boolean) {
        val data = arrayOfNulls<String>(parts)
        var got = 0
    }

    // Insertion order = oldest first.
    private val pending = LinkedHashMap<String, Entry>()

    /** The finished picture once its last part arrives; null while waiting, or when the entry was dropped. */
    fun add(p: PicPart): Pic? {
        if (p.parts !in 1..MAX_PARTS || p.part !in 0 until p.parts) return null
        val id = p.kind + ":" + p.key
        var entry = pending[id]
        if (entry == null || entry.parts != p.parts) {
            pending.remove(id)
            entry = Entry(p.parts, p.game, p.video)
            pending[id] = entry
            while (pending.size > MAX_PENDING) pending.remove(pending.keys.first())
        }
        if (entry.data[p.part] != null) return null
        entry.data[p.part] = p.data
        entry.got++
        if (entry.got < entry.parts) return null
        pending.remove(id)
        val jpeg = try {
            Base64.getDecoder().decode(entry.data.joinToString(""))
        } catch (e: IllegalArgumentException) {
            return null
        }
        return Pic(p.kind, p.key, jpeg, entry.game, entry.video)
    }

    /** Forgets every picture that is still waiting for parts. */
    fun clear() {
        pending.clear()
    }

    private companion object {
        const val MAX_PENDING = 16
        const val MAX_PARTS = 256
    }
}
