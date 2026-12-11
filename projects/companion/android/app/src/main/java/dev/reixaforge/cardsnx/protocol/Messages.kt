package dev.reixaforge.cardsnx.protocol

import kotlinx.serialization.json.JsonPrimitive

/** Everything the Switch sends as text; see companion.hpp. */
sealed interface SwitchMessage

data class Hello(val online: Boolean, val state: SwitchState?) : SwitchMessage

/**
 * The `state` message; `hello` carries the same fields. [user] is the account in use on the Switch
 * (32 hex digits; missing from older Switch builds): the profile, friends and awards are that one's.
 */
data class SwitchState(
    val playing: Playing?,
    val battery: Int,
    val charging: Boolean,
    val todayMinutes: Int,
    val user: String? = null,
) : SwitchMessage

/** `tid` is missing while a homebrew app runs; `since` is in milliseconds. */
data class Playing(val name: String, val tid: String?, val since: Long)

/** [order]: every game's id in the Switch's My order (Arrange); empty from older Switch builds. */
data class Games(val games: List<Game>, val order: List<String> = emptyList()) : SwitchMessage

/** [own] is the game's own name when it was renamed on the Switch (or from here), else empty. */
data class Game(val tid: String, val name: String, val own: String = "")

data class Homebrew(val list: List<HomebrewApp>) : SwitchMessage

data class HomebrewApp(val name: String, val path: String)

data class PicPart(
    val kind: String,
    val key: String,
    val part: Int,
    val parts: Int,
    val data: String,
    val game: String?,
    val video: Boolean,
) : SwitchMessage

data class Profile(val name: String, val code: String, val minutes: Long, val games: Int, val top: List<PlayedGame>) : SwitchMessage

data class PlayedGame(val tid: String, val name: String, val minutes: Long, val last: Long)

data class Friends(val friends: List<Friend>) : SwitchMessage

/**
 * [status]: 0 offline, 1 online, 2 playing online. While online, [app] is the title id of the game
 * they're in (missing at HOME on some networks and from older Switch builds), [game] its name when
 * the Switch knows it, and [desc] the status line the game sets ("Playing online: Turf War").
 */
data class Friend(
    val id: String,
    val name: String,
    val status: Int,
    val last: Long,
    val fav: Boolean,
    val app: String? = null,
    val game: String = "",
    val desc: String = "",
)

data class Achievements(
    val watching: Boolean,
    val hours: Long,
    val played: Int,
    val earned: List<Earned>,
    val left: List<Left>,
) : SwitchMessage

data class Earned(val game: String, val name: String, val about: String, val tier: Int, val `when`: Long)

data class Left(val name: String, val about: String, val tier: Int)

data class Settings(val values: Map<String, JsonPrimitive>) : SwitchMessage

data class Music(
    val on: Boolean,
    val playing: Boolean,
    val title: String,
    val artist: String,
    val volume: Int,
    val id: String,
) : SwitchMessage

data class Sys(val brightness: Int) : SwitchMessage

data class Toast(val text: String) : SwitchMessage

data class Alert(val text: String) : SwitchMessage

/** Something HOME was told while this phone is connected: a Discord message ([kind] "discord"). */
data class Notice(val kind: String, val title: String, val text: String) : SwitchMessage

/** The answer to [Ping]: its [t], unchanged. */
data class Pong(val t: Long) : SwitchMessage

/** A type this app doesn't know, or a message that couldn't be read. Ignored by callers. */
object Unknown : SwitchMessage
