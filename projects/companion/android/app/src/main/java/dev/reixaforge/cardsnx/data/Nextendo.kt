package dev.reixaforge.cardsnx.data

import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** One game on Nextendo: its name (may be empty), players in it now, and every title id it covers. */
data class NextendoGame(val name: String, val players: Int, val titles: List<String>)

/** What nextendo.network says is being played: [counts] by title id (16 hex digits, upper case). */
data class NextendoStatus(val games: List<NextendoGame>, val counts: Map<String, Int>, val names: Map<String, String>) {
    /** Everyone online across the games (a player is in one game at a time). */
    val players: Int get() = games.sumOf { it.players }

    /** The game a title id belongs to, if Nextendo lists it. */
    fun gameOf(tid: String): NextendoGame? {
        val id = NextendoParser.normalize(tid) ?: return null
        return games.firstOrNull { id in it.titles }
    }
}

/**
 * nextendo.network's counts, read as HOME reads them (Library.cpp `nextendoOnline`): the site's list
 * (`/api/online-counts`: `counts`, `noms`, `jeux`), the Nintendo Classics catalogue's counts, and
 * the few games that report on their own page. Pure: [NextendoClient] does the HTTP.
 */
object NextendoParser {
    const val SITE = "/api/online-counts"
    const val CATALOG = "/service-catalog/v1/online-counts"

    /** A game that reports on its own page; [name] is used only when the site's list lacks it. */
    data class OwnPage(val path: String, val tid: String, val needsOnline: Boolean, val name: String)

    val OWN_PAGES = listOf(
        OwnPage("/game-stats/sm3dw", "010028600EBDA000", false, "Super Mario 3D World + Bowser's Fury"),
        OwnPage("/game-stats/jamboree", "0100965017338000", true, "Super Mario Party Jamboree"),
        OwnPage("/game-stats/stardew", "0100E65002BB8000", true, "Stardew Valley"),
        OwnPage("/game-stats/kirby", "0100A8E016236000", true, "Kirby's Dream Buffet"),
        OwnPage("/game-stats/justdance22", "0100EA6014BB8000", true, "Just Dance 2022"),
        OwnPage("/game-stats/uno-count", "0100B6E012EBE000", false, "UNO"),
    )

    private val json = Json { ignoreUnknownKeys = true }

    /** 16 upper-case hex digits, or null for anything that isn't a non-zero title id. */
    fun normalize(tid: String): String? {
        val v = tid.trim().toULongOrNull(16) ?: return null
        if (v == 0UL) return null
        return String.format(Locale.ROOT, "%016X", v.toLong())
    }

    private fun parse(body: String?): JsonObject? =
        body?.takeIf { it.isNotBlank() }?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }

    private fun JsonElement?.int(): Int? = (this as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

    /**
     * [site] and [catalog] are the bodies of [SITE] and [CATALOG] (null when the request failed);
     * [own] each own page's body by its path. Null when nothing could be read.
     */
    fun parse(site: String?, catalog: String?, own: Map<String, String?>): NextendoStatus? {
        val counts = LinkedHashMap<String, Int>()
        val names = HashMap<String, String>()
        val games = ArrayList<NextendoGame>()
        fun listed(id: String) = games.any { id in it.titles }
        fun readCounts(o: JsonElement?, onlyNew: Boolean) {
            val obj = o as? JsonObject ?: return
            for ((k, v) in obj) {
                val n = v.int() ?: continue
                val id = normalize(k) ?: continue
                if (!onlyNew || id !in counts) counts[id] = n
            }
        }
        var any = false

        parse(site)?.let { root ->
            readCounts(root["counts"], false)
            (root["noms"] as? JsonObject)?.forEach { (k, v) ->
                val id = normalize(k) ?: return@forEach
                val name = (v as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
                if (name.isNotEmpty()) names[id] = name
            }
            (root["jeux"] as? JsonArray)?.forEach { row ->
                val o = row as? JsonObject ?: return@forEach
                val name = (o["nom"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
                val players = o["joueurs"].int() ?: 0
                val titles = (o["titres"] as? JsonArray).orEmpty()
                    .mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.let(::normalize) }
                    .filter { !listed(it) }
                    .distinct()
                if (name.isNotEmpty() && titles.isNotEmpty()) games += NextendoGame(name, players, titles)
            }
            any = true
        }
        parse(catalog)?.let { root ->
            readCounts(root["counts"], true)
            any = true
        }
        for (page in OWN_PAGES) {
            val o = parse(own[page.path]) ?: continue
            if (page.needsOnline && (o["online"] as? JsonPrimitive)?.booleanOrNull != true) continue
            val n = o["connected"].int() ?: continue
            counts[page.tid] = n
            any = true
            if (!listed(page.tid)) games += NextendoGame(page.name, n, listOf(page.tid))
        }
        if (!any) return null
        for ((id, n) in counts) if (!listed(id)) games += NextendoGame(names[id].orEmpty(), n, listOf(id))
        // The same count sits on every title of a shared game: the largest is the game's.
        val out = games.map { g ->
            val seen = g.titles.mapNotNull { counts[it] }
            if (seen.isEmpty()) g else g.copy(players = seen.max())
        }
        return NextendoStatus(out, counts, names)
    }
}

/** Fetches what [NextendoParser] reads, one request after another on one connection. */
class NextendoClient(
    client: OkHttpClient,
    private val base: String = "https://nextendo.network",
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val http = client.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    /** A game's picture on Nextendo, for games this Switch doesn't have. */
    fun iconUrl(tid: String): String = "$base/api/game-icon/$tid.jpg"

    private fun get(path: String): String? = try {
        http.newCall(Request.Builder().url(base + path).get().build()).execute().use { r ->
            if (r.code == 200) r.body?.string() else null
        }
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    suspend fun fetch(): NextendoStatus? = withContext(io) {
        val site = get(NextendoParser.SITE)
        val catalog = get(NextendoParser.CATALOG)
        val own = NextendoParser.OWN_PAGES.associate { it.path to get(it.path) }
        NextendoParser.parse(site, catalog, own)
    }
}

/**
 * The Online screen's data: the last [NextendoStatus], when it came, and whether a fetch is on.
 * [failed]: the last fetch got nothing (no internet, or the site is down); the old status stays.
 */
data class OnlineState(
    val status: NextendoStatus? = null,
    val updatedMs: Long = 0,
    val loading: Boolean = false,
    val failed: Boolean = false,
)

class OnlineModel(
    private val fetch: suspend () -> NextendoStatus?,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(OnlineState())
    val state: StateFlow<OnlineState> = _state.asStateFlow()
    private var job: Job? = null

    /** Fetches again unless one is running or the last answer is under [minAgeMs] old. */
    fun refresh(minAgeMs: Long = 20_000) {
        if (job?.isActive == true) return
        val s = _state.value
        if (s.status != null && !s.failed && now() - s.updatedMs < minAgeMs) return
        _state.update { it.copy(loading = true) }
        job = scope.launch {
            val got = runCatching { fetch() }.getOrNull()
            _state.update {
                if (got != null) OnlineState(got, now(), loading = false, failed = false)
                else it.copy(loading = false, failed = true)
            }
        }
    }
}
