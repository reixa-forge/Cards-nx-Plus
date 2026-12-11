package dev.reixaforge.cardsnx.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CodecTest {
    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader!!.getResource("fixtures/$name.json")) { "missing fixture $name" }.readText()

    private fun decodeFixture(name: String) = Codec.decode(fixture(name))

    private fun json(cmd: Command): JsonObject = Json.parseToJsonElement(Codec.encode(cmd)).jsonObject

    @Test
    fun state_carries_the_switch_user() {
        val text = """{"type":"state","playing":null,"battery":50,"charging":false,"todayMinutes":3,"user":"0123456789ABCDEF0123456789ABCDEF"}"""
        assertEquals(SwitchState(null, 50, false, 3, "0123456789ABCDEF0123456789ABCDEF"), Codec.decode(text))
        val empty = """{"type":"state","playing":null,"battery":50,"charging":false,"todayMinutes":3,"user":""}"""
        assertEquals(SwitchState(null, 50, false, 3, null), Codec.decode(empty))
    }

    @Test
    fun ping_goes_out_and_pong_comes_back_with_its_time() {
        assertEquals("""{"cmd":"ping","t":123456789012}""", Codec.encode(Ping(123456789012)))
        assertEquals(Pong(42), Codec.decode("""{"type":"pong","t":42}"""))
    }

    @Test
    fun decode_every_fixture() {
        val state = SwitchState(Playing("Super Mario Odyssey", "0100000000010000", 1764691234567L), 64, true, 42)
        assertEquals(state, decodeFixture("state"))

        assertEquals(
            Hello(
                true,
                SwitchState(Playing("The Legend of Zelda: Tears of the Kingdom", "0100F2C0115B6000", 1764684300000L), 78, false, 95),
            ),
            decodeFixture("hello"),
        )

        assertEquals(
            Games(
                listOf(
                    Game("0100000000010000", "Super Mario Odyssey"),
                    Game("0100F2C0115B6000", "The Legend of Zelda: Tears of the Kingdom"),
                    Game("01006A800016E000", "Super Smash Bros. Ultimate"),
                ),
            ),
            decodeFixture("games"),
        )

        assertEquals(
            Homebrew(
                listOf(
                    HomebrewApp("Checkpoint", "sdmc:/switch/Checkpoint/Checkpoint.nro"),
                    HomebrewApp("NX-Shell", "sdmc:/switch/NX-Shell.nro"),
                ),
            ),
            decodeFixture("homebrew"),
        )

        assertEquals(
            PicPart("photo", "2026120214305500", 0, 2, "/9j/4AAQ", "Super Mario Odyssey", true),
            decodeFixture("pic"),
        )

        assertEquals(
            Profile(
                "Reixa", "SW-1234-5678-9012", 18240L, 37,
                listOf(
                    PlayedGame("0100F2C0115B6000", "The Legend of Zelda: Tears of the Kingdom", 5120L, 1764600000L),
                    PlayedGame("0100000000010000", "Super Mario Odyssey", 2310L, 1764300000L),
                ),
            ),
            decodeFixture("profile"),
        )

        assertEquals(
            Friends(
                listOf(
                    Friend("A1B2C3D4E5F60718", "Mika", 2, 1764690000L, true, "0100C2500FC20000", "Splatoon 3", "Playing online: Turf War"),
                    Friend("0F1E2D3C4B5A6978", "Jonas", 0, 1764000000L, false),
                ),
            ),
            decodeFixture("friends"),
        )

        assertEquals(
            Achievements(
                true, 304L, 37,
                listOf(
                    Earned("Super Mario Odyssey", "Marathon", "Play for 10 hours", 1, 1764500000L),
                    Earned("", "Collector", "Play 25 different games", 2, 1764400000L),
                ),
                listOf(Left("Centurion", "Play for 100 hours", 3)),
            ),
            decodeFixture("achievements"),
        )

        val settings = decodeFixture("settings") as Settings
        assertEquals(17, settings.values.size)
        assertEquals(JsonPrimitive(1), settings.values["style"])
        assertEquals(JsonPrimitive(35), settings.values["haze"])
        assertEquals(JsonPrimitive(true), settings.values["motion"])
        assertEquals(JsonPrimitive(false), settings.values["bgMotion"])

        assertEquals(Music(true, true, "Lofi Beats", "Chillhop", 45, "dQw4w9WgXcQ"), decodeFixture("music"))
        assertEquals(Music(false, false, "", "", 0, ""), decodeFixture("music_off"))
        assertEquals(Sys(70), decodeFixture("sys"))
        assertEquals(Toast("Starting it on your Switch"), decodeFixture("toast"))
        assertEquals(Alert("Battery is at 10%"), decodeFixture("alert"))
    }

    @Test
    fun hello_without_state_and_idle_state() {
        assertEquals(Hello(true, null), Codec.decode("""{"type":"hello","online":true,"state":null}"""))
        assertEquals(
            SwitchState(null, 100, false, 0),
            Codec.decode("""{"type":"state","playing":null,"battery":100,"charging":false,"todayMinutes":0}"""),
        )
        // homebrew running: no tid
        assertEquals(
            SwitchState(Playing("Checkpoint", null, 5L), 50, false, 1),
            Codec.decode("""{"type":"state","playing":{"name":"Checkpoint","since":5},"battery":50,"charging":false,"todayMinutes":1}"""),
        )
    }

    @Test
    fun encode_commands() {
        assertEquals("""{"cmd":"games"}""", Codec.encode(GamesCmd))

        val launch = json(Launch("0100F2C0115B6000"))
        assertEquals("launch", launch["cmd"]!!.jsonPrimitive.content)
        assertEquals("0100F2C0115B6000", launch["tid"]!!.jsonPrimitive.content)

        assertEquals("20261202143055", json(AlbumAfter("20261202143055"))["after"]!!.jsonPrimitive.content)
        assertEquals("album", json(AlbumAfter(""))["cmd"]!!.jsonPrimitive.content)
        val before = json(AlbumBefore("20261202143055"))
        assertEquals("album", before["cmd"]!!.jsonPrimitive.content)
        assertEquals("20261202143055", before["before"]!!.jsonPrimitive.content)

        for ((cmd, name) in listOf(
            ProfileCmd to "profile", AchievementsCmd to "achievements", SettingsCmd to "settings", Screen to "screen",
            ScreenOff to "screen_off", Find to "find", HomebrewCmd to "homebrew",
        )) {
            val o = json(cmd)
            assertEquals(name, o["cmd"]!!.jsonPrimitive.content)
            assertEquals(1, o.size)
        }

        val friends = json(FriendsCmd(listOf("A1B2C3D4E5F60718", "0F1E2D3C4B5A6978")))
        assertEquals("friends", friends["cmd"]!!.jsonPrimitive.content)
        assertEquals(
            listOf("A1B2C3D4E5F60718", "0F1E2D3C4B5A6978"),
            friends["have"]!!.jsonArray.map { it.jsonPrimitive.content },
        )

        val setInt = json(Set("haze", JsonPrimitive(35)))
        assertEquals("set", setInt["cmd"]!!.jsonPrimitive.content)
        assertEquals("haze", setInt["key"]!!.jsonPrimitive.content)
        assertEquals(35, setInt["value"]!!.jsonPrimitive.int)
        val setBool = json(Set("motion", JsonPrimitive(true)))
        assertTrue(setBool["value"]!!.jsonPrimitive.boolean)

        val pad = json(PadCmd(1L shl 0 or (1L shl 13), 0.5f, -1f, 0f, 0f))
        assertEquals("pad", pad["cmd"]!!.jsonPrimitive.content)
        assertEquals(8193L, pad["b"]!!.jsonPrimitive.content.toLong())
        assertEquals(0.5, pad["x"]!!.jsonPrimitive.content.toDouble(), 0.0)
        assertEquals(-1.0, pad["y"]!!.jsonPrimitive.content.toDouble(), 0.0)
        assertEquals(0.0, pad["rx"]!!.jsonPrimitive.content.toDouble(), 0.0)
        assertEquals(0.0, pad["ry"]!!.jsonPrimitive.content.toDouble(), 0.0)

        val type = json(Type("héllo \"you\""))
        assertEquals("type", type["cmd"]!!.jsonPrimitive.content)
        assertEquals("héllo \"you\"", type["text"]!!.jsonPrimitive.content)

        assertEquals(40, json(Key(40))["k"]!!.jsonPrimitive.int)

        val vol = json(MusicCmd("volume", 55))
        assertEquals("music", vol["cmd"]!!.jsonPrimitive.content)
        assertEquals("volume", vol["a"]!!.jsonPrimitive.content)
        assertEquals(55, vol["v"]!!.jsonPrimitive.int)
        val toggle = json(MusicCmd("toggle"))
        assertEquals("toggle", toggle["a"]!!.jsonPrimitive.content)
        assertTrue("v" !in toggle)

        assertEquals(80, json(SysCmd(80))["brightness"]!!.jsonPrimitive.int)
        val sysPoll = json(SysCmd(null))
        assertEquals("sys", sysPoll["cmd"]!!.jsonPrimitive.content)
        assertTrue("brightness" !in sysPoll)

        assertEquals(3, json(Power(3))["p"]!!.jsonPrimitive.int)
        assertEquals("sdmc:/switch/NX-Shell.nro", json(Nro("sdmc:/switch/NX-Shell.nro"))["path"]!!.jsonPrimitive.content)
    }

    @Test
    fun unknown_and_malformed_messages_are_ignored() {
        for (text in listOf(
            """{"type":"zzz"}""", "not json", """{"type":"state"}""", "[]", "", "null", "42", """{"nope":1}""",
            """{"type":5}""", """{"type":"hello"}""", """{"type":"sys","brightness":"high"}""",
            """{"type":"pic","kind":"photo","key":"k","part":3,"parts":2,"data":"AAAA"}""",
            """{"type":"games","games":"x"}""", """{"type":"toast"}""",
        )) {
            assertEquals("for $text", Unknown, Codec.decode(text))
        }

        // One bad entry keeps the good ones.
        assertEquals(
            Games(listOf(Game("0100000000010000", "Good"), Game("01006A800016E000", "Also good"))),
            Codec.decode(
                """{"type":"games","games":[{"tid":"0100000000010000","name":"Good"},{"tid":"x"},7,null,""" +
                    """{"tid":"01006A800016E000","name":"Also good"}]}""",
            ),
        )
        assertEquals(
            Friends(listOf(Friend("A", "n", 1, 2L, false))),
            Codec.decode("""{"type":"friends","friends":[{"id":"A","name":"n","status":1,"last":2,"fav":false},{"id":"B"}]}"""),
        )
    }

    @Test
    fun games_carry_my_order_and_renames() {
        assertEquals(
            Games(listOf(Game("0100000000010000", "Mario", own = "Super Mario Odyssey"), Game("01006A800016E000", "Smash")), listOf("01006A800016E000", "0100000000010000")),
            Codec.decode(
                """{"type":"games","games":[{"tid":"0100000000010000","name":"Mario","own":"Super Mario Odyssey"},""" +
                    """{"tid":"01006A800016E000","name":"Smash"}],"order":["01006A800016E000",5,"0100000000010000"]}""",
            ),
        )
        // An older Switch build: no order, no renames.
        assertEquals(Games(listOf(Game("0100000000010000", "Mario"))), Codec.decode("""{"type":"games","games":[{"tid":"0100000000010000","name":"Mario"}]}"""))
    }

    @Test
    fun arrange_rename_backup_and_restore_go_out() {
        assertEquals("""{"cmd":"order","tids":["A","B"]}""", Codec.encode(OrderCmd(listOf("A", "B"))))
        assertEquals("""{"cmd":"rename","tid":"0100000000010000","name":"Mario"}""", Codec.encode(RenameCmd("0100000000010000", "Mario")))
        assertEquals("""{"cmd":"backup"}""", Codec.encode(BackupCmd))
        assertEquals("""{"cmd":"restore","part":1,"parts":3,"data":"QUJD"}""", Codec.encode(RestorePart(1, 3, "QUJD")))
    }

    @Test
    fun backup_parts_and_notices_come_in() {
        assertEquals(
            PicPart("backup", "settings", 0, 2, "e30=", null, false),
            Codec.decode("""{"type":"backup","part":0,"parts":2,"data":"e30="}"""),
        )
        assertEquals(Unknown, Codec.decode("""{"type":"backup","part":2,"parts":2,"data":"e30="}"""))
        assertEquals(Notice("discord", "Sam", "hi"), Codec.decode("""{"type":"notice","kind":"discord","title":"Sam","text":"hi"}"""))
        assertEquals(Unknown, Codec.decode("""{"type":"notice","kind":"discord"}"""))
    }

    @Test
    fun unknown_keys_are_ignored() {
        assertEquals(Sys(5), Codec.decode("""{"type":"sys","brightness":5,"future":{"a":1}}"""))
    }
}
