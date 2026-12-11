package dev.reixaforge.cardsnx.protocol

import kotlinx.serialization.json.JsonPrimitive

/** Everything the phone sends to the Switch as text (`{"cmd":...}`). */
sealed interface Command

object GamesCmd : Command
object ProfileCmd : Command
object AchievementsCmd : Command
object SettingsCmd : Command
object Screen : Command
object ScreenOff : Command
object Find : Command
object HomebrewCmd : Command

data class Launch(val tid: String) : Command

/** Screenshots newer than [key] (an empty key asks for the newest). */
data class AlbumAfter(val key: String) : Command

/** The 12 screenshots older than [key]. */
data class AlbumBefore(val key: String) : Command

/** [have] lists the friend ids whose picture the phone already holds. */
data class FriendsCmd(val have: List<String>) : Command

data class Set(val key: String, val value: JsonPrimitive) : Command

/** The whole pad: buttons held ([b], see [PadButton]) and both sticks, each −1..1 with y up positive. */
data class PadCmd(val b: Long, val x: Float, val y: Float, val rx: Float, val ry: Float) : Command

data class Type(val text: String) : Command

/** 40 Enter, 42 Delete. */
data class Key(val k: Int) : Command

/** [a] is toggle, next, prev or volume; an empty [a] only asks what is playing. */
data class MusicCmd(val a: String = "", val v: Int? = null) : Command

/** A [brightness] of null only asks for the current one. */
data class SysCmd(val brightness: Int? = null) : Command

/** 1 sleep, 2 power off, 3 restart. */
data class Power(val p: Int) : Command

data class Nro(val path: String) : Command

/** Arrange: the games' ids in the new My order (the Switch keeps the ones it has that aren't here after them). */
data class OrderCmd(val tids: List<String>) : Command

/** A game's new name on the Switch; an empty [name] gives it its own name again. */
data class RenameCmd(val tid: String, val name: String) : Command

/** Asks for CardsNX's settings file; it comes back as base64 parts ([PicPart] of kind "backup"). */
object BackupCmd : Command

/** A settings backup going back to the Switch, as base64 [data] in [parts] parts (each well under 64 KB). */
data class RestorePart(val part: Int, val parts: Int, val data: String) : Command

/** Asks the Switch to answer [Pong] with [t] at once: the link's round trip. */
data class Ping(val t: Long) : Command
