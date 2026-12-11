package dev.reixaforge.cardsnx.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Text messages of the Switch's companion protocol. [decode] reads them leniently by their `type`
 * field and never throws: anything unknown or broken is [Unknown]. Inside a list, an entry that is
 * broken is skipped and the good ones stay.
 */
object Codec {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    fun decode(text: String): SwitchMessage =
        try {
            val root = json.parseToJsonElement(text) as? JsonObject
            if (root == null) Unknown else decodeObject(root) ?: Unknown
        } catch (e: Exception) {
            Unknown
        }

    private fun decodeObject(o: JsonObject): SwitchMessage? =
        when (o.str("type")) {
            "hello" -> o.bool("online")?.let { Hello(it, (o["state"] as? JsonObject)?.let(::state)) }
            "state" -> state(o)
            "games" -> o.list("games")?.let { list ->
                Games(list.mapNotNull(::game), o.list("order").orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content })
            }
            "homebrew" -> o.list("list")?.let { Homebrew(it.mapNotNull(::app)) }
            "pic" -> pic(o)
            // The settings backup: base64 parts as a picture's, put together the same way.
            "backup" -> backup(o)
            "profile" -> profile(o)
            "friends" -> o.list("friends")?.let { Friends(it.mapNotNull(::friend)) }
            "achievements" -> achievements(o)
            "settings" -> (o["values"] as? JsonObject)?.let { v ->
                Settings(v.entries.mapNotNull { (k, e) -> (e as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { k to it } }.toMap())
            }
            "music" -> o.bool("on")?.let {
                Music(
                    it, o.bool("playing") ?: false, o.str("title") ?: "", o.str("artist") ?: "",
                    o.int("volume") ?: 0, o.str("id") ?: "",
                )
            }
            "sys" -> o.int("brightness")?.let(::Sys)
            "toast" -> o.str("text")?.let(::Toast)
            "alert" -> o.str("text")?.let(::Alert)
            "notice" -> o.str("title")?.let { Notice(o.str("kind").orEmpty(), it, o.str("text").orEmpty()) }
            "pong" -> o.long("t")?.let(::Pong)
            else -> null
        }

    private fun state(o: JsonObject): SwitchState? {
        val battery = o.int("battery") ?: return null
        val charging = o.bool("charging") ?: return null
        val today = o.int("todayMinutes") ?: return null
        val p = o["playing"]
        val playing = when (p) {
            null, JsonNull -> null
            is JsonObject -> Playing(p.str("name") ?: return null, p.str("tid"), p.long("since") ?: return null)
            else -> return null
        }
        return SwitchState(playing, battery, charging, today, o.str("user")?.takeIf { it.isNotEmpty() })
    }

    private fun game(e: JsonElement): Game? {
        val o = e as? JsonObject ?: return null
        return Game(o.str("tid") ?: return null, o.str("name") ?: return null, o.str("own").orEmpty())
    }

    private fun app(e: JsonElement): HomebrewApp? {
        val o = e as? JsonObject ?: return null
        return HomebrewApp(o.str("name") ?: return null, o.str("path") ?: return null)
    }

    private fun backup(o: JsonObject): PicPart? {
        val part = o.int("part") ?: return null
        val parts = o.int("parts") ?: return null
        if (parts < 1 || part !in 0 until parts) return null
        return PicPart("backup", "settings", part, parts, o.str("data") ?: return null, null, false)
    }

    private fun pic(o: JsonObject): PicPart? {
        val part = o.int("part") ?: return null
        val parts = o.int("parts") ?: return null
        if (parts < 1 || part !in 0 until parts) return null
        return PicPart(
            o.str("kind") ?: return null, o.str("key") ?: return null, part, parts, o.str("data") ?: return null,
            o.str("game"), o.bool("video") ?: false,
        )
    }

    private fun profile(o: JsonObject): Profile? {
        val top = o.list("top") ?: return null
        return Profile(
            o.str("name") ?: return null, o.str("code") ?: return null, o.long("minutes") ?: return null,
            o.int("games") ?: return null, top.mapNotNull(::played),
        )
    }

    private fun played(e: JsonElement): PlayedGame? {
        val o = e as? JsonObject ?: return null
        return PlayedGame(
            o.str("tid") ?: return null, o.str("name") ?: return null, o.long("minutes") ?: return null,
            o.long("last") ?: return null,
        )
    }

    private fun friend(e: JsonElement): Friend? {
        val o = e as? JsonObject ?: return null
        return Friend(
            o.str("id") ?: return null, o.str("name") ?: return null, o.int("status") ?: return null,
            o.long("last") ?: return null, o.bool("fav") ?: return null,
            o.str("app")?.takeIf { it.isNotBlank() }, o.str("game").orEmpty(), o.str("desc").orEmpty(),
        )
    }

    private fun achievements(o: JsonObject): Achievements? {
        val earned = o.list("earned") ?: return null
        val left = o.list("left") ?: return null
        return Achievements(
            o.bool("watching") ?: return null, o.long("hours") ?: return null, o.int("played") ?: return null,
            earned.mapNotNull(::earned), left.mapNotNull(::left),
        )
    }

    private fun earned(e: JsonElement): Earned? {
        val o = e as? JsonObject ?: return null
        return Earned(
            o.str("game") ?: return null, o.str("name") ?: return null, o.str("about") ?: return null,
            o.int("tier") ?: return null, o.long("when") ?: return null,
        )
    }

    private fun left(e: JsonElement): Left? {
        val o = e as? JsonObject ?: return null
        return Left(o.str("name") ?: return null, o.str("about") ?: return null, o.int("tier") ?: return null)
    }

    // ---- Phone → Switch

    fun encode(cmd: Command): String = toJson(cmd).toString()

    private fun named(cmd: String, more: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}): JsonObject =
        buildJsonObject {
            put("cmd", cmd)
            more()
        }

    private fun toJson(cmd: Command): JsonObject =
        when (cmd) {
            GamesCmd -> named("games")
            ProfileCmd -> named("profile")
            AchievementsCmd -> named("achievements")
            SettingsCmd -> named("settings")
            Screen -> named("screen")
            ScreenOff -> named("screen_off")
            Find -> named("find")
            HomebrewCmd -> named("homebrew")
            BackupCmd -> named("backup")
            is OrderCmd -> named("order") { put("tids", buildJsonArray { cmd.tids.forEach { add(JsonPrimitive(it)) } }) }
            is RenameCmd -> named("rename") {
                put("tid", cmd.tid)
                put("name", cmd.name)
            }
            is RestorePart -> named("restore") {
                put("part", cmd.part)
                put("parts", cmd.parts)
                put("data", cmd.data)
            }
            is Launch -> named("launch") { put("tid", cmd.tid) }
            is AlbumAfter -> named("album") { put("after", cmd.key) }
            is AlbumBefore -> named("album") { put("before", cmd.key) }
            is FriendsCmd -> named("friends") { put("have", buildJsonArray { cmd.have.forEach { add(JsonPrimitive(it)) } }) }
            is Set -> named("set") {
                put("key", cmd.key)
                put("value", cmd.value)
            }
            is PadCmd -> named("pad") {
                put("b", cmd.b)
                put("x", cmd.x)
                put("y", cmd.y)
                put("rx", cmd.rx)
                put("ry", cmd.ry)
            }
            is Type -> named("type") { put("text", cmd.text) }
            is Key -> named("key") { put("k", cmd.k) }
            is MusicCmd -> named("music") {
                put("a", cmd.a)
                cmd.v?.let { put("v", it) }
            }
            is SysCmd -> named("sys") { cmd.brightness?.let { put("brightness", it) } }
            is Power -> named("power") { put("p", cmd.p) }
            is Nro -> named("nro") { put("path", cmd.path) }
            is Ping -> named("ping") { put("t", cmd.t) }
        }
}

// ---- Typed reads: a value of the wrong kind counts as missing (a string "5" is not a number).

private fun JsonObject.prim(key: String): JsonPrimitive? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }

private fun JsonObject.str(key: String): String? = prim(key)?.takeIf { it.isString }?.content

private fun JsonObject.bool(key: String): Boolean? =
    prim(key)?.takeIf { !it.isString }?.content?.let { if (it == "true") true else if (it == "false") false else null }

private fun JsonObject.long(key: String): Long? = prim(key)?.takeIf { !it.isString }?.content?.toLongOrNull()

private fun JsonObject.int(key: String): Int? = long(key)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()

private fun JsonObject.list(key: String): List<JsonElement>? = (this[key] as? JsonArray)?.toList()
