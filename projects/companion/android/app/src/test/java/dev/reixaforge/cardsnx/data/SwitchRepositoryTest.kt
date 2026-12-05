package dev.reixaforge.cardsnx.data

import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.connection.SwitchLink
import dev.reixaforge.cardsnx.protocol.AchievementsCmd
import dev.reixaforge.cardsnx.protocol.Achievements
import dev.reixaforge.cardsnx.protocol.AlbumAfter
import dev.reixaforge.cardsnx.protocol.Alert
import dev.reixaforge.cardsnx.protocol.Command
import dev.reixaforge.cardsnx.protocol.Earned
import dev.reixaforge.cardsnx.protocol.Friend
import dev.reixaforge.cardsnx.protocol.Game
import dev.reixaforge.cardsnx.protocol.HomebrewApp
import dev.reixaforge.cardsnx.protocol.Left
import dev.reixaforge.cardsnx.protocol.PlayedGame
import dev.reixaforge.cardsnx.protocol.Friends
import dev.reixaforge.cardsnx.protocol.FriendsCmd
import dev.reixaforge.cardsnx.protocol.Games
import dev.reixaforge.cardsnx.protocol.GamesCmd
import dev.reixaforge.cardsnx.protocol.Hello
import dev.reixaforge.cardsnx.protocol.Homebrew
import dev.reixaforge.cardsnx.protocol.HomebrewCmd
import dev.reixaforge.cardsnx.protocol.MusicCmd
import dev.reixaforge.cardsnx.protocol.PadCmd
import dev.reixaforge.cardsnx.protocol.PicPart
import dev.reixaforge.cardsnx.protocol.Profile
import dev.reixaforge.cardsnx.protocol.ProfileCmd
import dev.reixaforge.cardsnx.protocol.Settings
import dev.reixaforge.cardsnx.protocol.SettingsCmd
import dev.reixaforge.cardsnx.protocol.SwitchMessage
import dev.reixaforge.cardsnx.protocol.SwitchState
import dev.reixaforge.cardsnx.protocol.SysCmd
import dev.reixaforge.cardsnx.protocol.Toast
import java.io.File
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A connection that records what is sent and lets a test play the Switch's side. */
private class FakeLink : SwitchLink {
    override val state = MutableStateFlow<LinkState>(LinkState.Connecting)
    override val messages = MutableSharedFlow<SwitchMessage>(extraBufferCapacity = 64)
    val sent = mutableListOf<Command>()

    override fun send(cmd: Command): Boolean {
        if (state.value !is LinkState.Online) return false
        sent += cmd
        return true
    }

    /** What the real connection does: Online first, then the hello. */
    fun comesOnline(hello: Hello = Hello(true, null)) {
        state.value = LinkState.Online("192.168.1.37")
        check(messages.tryEmit(hello))
    }

    fun emit(m: SwitchMessage) = check(messages.tryEmit(m))
}

@OptIn(ExperimentalCoroutinesApi::class)
class SwitchRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val games = Games(
        listOf(Game("0100000000010000", "super Mario Odyssey"), Game("01006A800016E000", "Animal Crossing"), Game("0100F2C0115B6000", "Zelda")),
    )

    private fun TestScope.repo(link: FakeLink, dir: File = tmp.root): SwitchRepository {
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        return SwitchRepository(
            link, DiskCache(File(dir, "cache"), Dispatchers.Unconfined), AlbumStore(File(dir, "files"), Dispatchers.Unconfined),
            scope, Dispatchers.Unconfined, Dispatchers.Unconfined,
        )
    }

    private fun jpegParts(kind: String, key: String): PicPart =
        PicPart(kind, key, 0, 1, Base64.getEncoder().encodeToString(byteArrayOf(5, 6, 7)), null, false)

    @Test
    fun cache_restores_after_restart() = runTest {
        val link = FakeLink()
        val first = repo(link)
        link.emit(games)
        link.emit(Homebrew(listOf(HomebrewApp("Checkpoint", "/switch/checkpoint.nro"))))
        link.emit(Profile("Reixa", "SW-1234-5678-9012", 18240, 37, listOf(PlayedGame("0100000000010000", "Mario", 2310, 1764300000))))
        link.emit(Friends(listOf(Friend("A1B2C3D4E5F60718", "Mika", 2, 1764690000, true))))
        link.emit(Achievements(true, 12, 3, listOf(Earned("Zelda", "First", "Do it", 1, 1764000000)), listOf(Left("Next", "Later", 2))))
        link.emit(Settings(mapOf("accent" to JsonPrimitive(3), "clock24" to JsonPrimitive(true), "theme" to JsonPrimitive("x"))))
        link.emit(jpegParts("avatar", "me"))
        first.flush()

        // A new process: nothing from the Switch yet, yet everything is already there.
        val second = repo(FakeLink())
        assertEquals(first.games.value, second.games.value)
        assertEquals(3, second.games.value.size)
        assertEquals("Checkpoint", second.homebrew.value.single().name)
        assertEquals("Reixa", second.profile.value?.name)
        assertEquals("Mika", second.friends.value.single().name)
        assertEquals(1, second.achievements.value?.earned?.size)
        assertEquals(1, second.achievements.value?.left?.size)
        assertEquals(
            mapOf("accent" to JsonPrimitive(3), "clock24" to JsonPrimitive(true), "theme" to JsonPrimitive("x")),
            second.settings.value,
        )
        assertEquals(setOf("me"), second.avatars.value.keys)
        assertEquals(listOf<Byte>(5, 6, 7), second.avatars.value.getValue("me").file.readBytes().toList())
        assertEquals(null, second.state.value)
    }

    @Test
    fun clear_forgets_everything_in_memory_and_on_disk() = runTest {
        val dir = tmp.newFolder()
        val link = FakeLink()
        val r = repo(link, dir)
        link.emit(games)
        link.emit(Homebrew(listOf(HomebrewApp("Checkpoint", "/switch/checkpoint.nro"))))
        link.emit(Profile("Reixa", "SW-1234-5678-9012", 18240, 37, emptyList()))
        link.emit(Friends(listOf(Friend("A1B2C3D4E5F60718", "Mika", 2, 1764690000, true))))
        link.emit(Settings(mapOf("accent" to JsonPrimitive(3))))
        link.emit(jpegParts("avatar", "me"))
        link.emit(jpegPhoto("20240201000000"))
        // A half-received picture must not be finished by parts of the next Switch.
        link.emit(PicPart("photo", "20240301000000", 0, 2, Base64.getEncoder().encodeToString(byteArrayOf(1)), "Zelda", false))
        r.flush()
        assertEquals(1, r.album.photos.value.size)

        r.clear()

        assertTrue(r.games.value.isEmpty())
        assertTrue(r.homebrew.value.isEmpty())
        assertEquals(null, r.profile.value)
        assertTrue(r.friends.value.isEmpty())
        assertEquals(null, r.achievements.value)
        assertTrue(r.settings.value.isEmpty())
        assertTrue(r.avatars.value.isEmpty())
        assertTrue(r.album.photos.value.isEmpty())
        assertEquals(0, r.newPhotos.value)
        assertTrue(File(dir, "cache").walkTopDown().none { it.isFile })
        assertTrue(File(dir, "files").walkTopDown().none { it.isFile })

        // The second part of the half picture alone makes nothing; a restart finds nothing on disk.
        link.emit(PicPart("photo", "20240301000000", 1, 2, Base64.getEncoder().encodeToString(byteArrayOf(2)), "Zelda", false))
        r.flush()
        assertTrue(r.album.photos.value.isEmpty())
        val again = repo(FakeLink(), dir)
        assertTrue(again.games.value.isEmpty())
        assertTrue(again.album.photos.value.isEmpty())
        assertTrue(again.avatars.value.isEmpty())

        // And it works again afterwards.
        link.emit(games)
        assertEquals(3, r.games.value.size)
    }

    @Test
    fun online_requests_initial_data() = runTest {
        val link = FakeLink()
        val r = repo(link)
        assertTrue(link.sent.isEmpty())

        val state = SwitchState(null, 80, false, 12)
        link.comesOnline(Hello(true, state))
        assertEquals(state, r.state.value)
        assertEquals(listOf(GamesCmd, HomebrewCmd, AlbumAfter("")), link.sent)

        // With photos in the album, the newest key goes along.
        link.emit(jpegPhoto("20240101000000"))
        link.emit(jpegPhoto("20240201000000"))
        link.sent.clear()
        link.state.value = LinkState.Offline
        link.comesOnline()
        assertEquals(listOf(GamesCmd, HomebrewCmd, AlbumAfter("20240201000000")), link.sent)
    }

    private fun jpegPhoto(key: String) = PicPart("photo", key, 0, 1, Base64.getEncoder().encodeToString(byteArrayOf(1)), "Zelda", false)

    @Test
    fun games_are_sorted_ignoring_case() = runTest {
        val link = FakeLink()
        val r = repo(link)
        link.emit(games)
        assertEquals(listOf("Animal Crossing", "super Mario Odyssey", "Zelda"), r.games.value.map { it.name })
    }

    @Test
    fun refresh_me_sends_profile_and_friends_with_have() = runTest {
        val link = FakeLink()
        val r = repo(link)
        link.comesOnline()
        link.emit(jpegParts("friend", "A1B2C3D4E5F60718"))
        link.emit(jpegParts("avatar", "me"))
        assertEquals(setOf("me", "A1B2C3D4E5F60718"), r.avatars.value.keys)

        link.sent.clear()
        r.refresh(Tab.Me)
        assertEquals(listOf(ProfileCmd, FriendsCmd(listOf("A1B2C3D4E5F60718"))), link.sent)

        link.sent.clear()
        r.refresh(Tab.Online) // friends' games
        assertEquals(listOf(FriendsCmd(listOf("A1B2C3D4E5F60718"))), link.sent)

        link.sent.clear()
        r.refresh(Tab.Awards)
        r.refresh(Tab.Settings)
        r.refresh(Tab.Remote)
        r.refresh(Tab.Home)
        r.refresh(Tab.Album)
        assertEquals(listOf(AchievementsCmd, SettingsCmd, PadCmd(0, 0f, 0f, 0f, 0f), MusicCmd(), SysCmd()), link.sent)
    }

    @Test
    fun another_switch_user_asks_for_their_profile_friends_and_awards() = runTest {
        val link = FakeLink()
        val r = repo(link)
        val a = "0123456789ABCDEF0123456789ABCDEF"
        val b = "FEDCBA9876543210FEDCBA9876543210"
        link.comesOnline(Hello(true, SwitchState(null, 80, false, 12, a)))
        assertEquals(listOf(GamesCmd, HomebrewCmd, AlbumAfter("")), link.sent) // (the first account: nothing extra)

        link.sent.clear()
        link.emit(SwitchState(null, 79, false, 12, a)) // (same account: nothing asked)
        link.emit(SwitchState(null, 79, false, 12, null)) // (an older Switch build: says nothing)
        assertTrue(link.sent.isEmpty())

        link.emit(SwitchState(null, 79, false, 12, b))
        assertEquals(listOf(ProfileCmd, FriendsCmd(emptyList()), AchievementsCmd), link.sent)
        assertEquals(b, r.state.value?.user)

        // Changed while away, on the Me tab: asked once, not twice.
        r.refresh(Tab.Me)
        link.state.value = LinkState.Offline
        link.sent.clear()
        link.comesOnline(Hello(true, SwitchState(null, 70, false, 12, a)))
        assertEquals(
            listOf(GamesCmd, HomebrewCmd, AlbumAfter(""), ProfileCmd, FriendsCmd(emptyList()), AchievementsCmd),
            link.sent,
        )
    }

    @Test
    fun toast_and_alert_become_notices() = runTest {
        val link = FakeLink()
        val r = repo(link)
        val seen = mutableListOf<String>()
        CoroutineScope(UnconfinedTestDispatcher(testScheduler)).launch { r.notices.collect { seen += it } }
        link.emit(Toast("Screenshot saved"))
        link.emit(Alert("Battery low"))
        assertEquals(listOf("Screenshot saved", "Battery low"), seen)
    }

    @Test
    fun photo_parts_reach_the_album_and_unknown_state_is_kept() = runTest {
        val link = FakeLink()
        val r = repo(link)
        link.emit(jpegPhoto("20240101000000"))
        assertEquals(listOf("20240101000000"), r.album.photos.value.map { it.key })
        assertNotNull(r.album.photos.value.single().file)
    }

    @Test
    fun construction_does_no_file_work_on_the_calling_thread() = runTest {
        // A first run saves things; a second one reads them with disk work on a dispatcher the test controls.
        val dir = tmp.newFolder()
        val s2 = FakeLink()
        val seed = repo(s2, dir)
        s2.emit(games)
        s2.emit(jpegPhoto("20240101000000"))
        s2.emit(jpegParts("avatar", "me"))
        seed.flush()

        val disk = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val r = SwitchRepository(
            FakeLink(), DiskCache(File(dir, "cache"), disk), AlbumStore(File(dir, "files"), disk),
            CoroutineScope(UnconfinedTestDispatcher(testScheduler)), Dispatchers.Unconfined, Dispatchers.Unconfined,
        )
        assertTrue(r.games.value.isEmpty())
        assertTrue(r.album.photos.value.isEmpty())
        assertTrue(r.avatars.value.isEmpty())
        testScheduler.advanceUntilIdle()
        assertEquals(3, r.games.value.size)
        assertEquals(1, r.album.photos.value.size)
        assertEquals(setOf("me"), r.avatars.value.keys)
    }

    @Test
    fun resent_picture_bumps_the_version() = runTest {
        val link = FakeLink()
        val r = repo(link)
        link.emit(jpegParts("friend", "A1B2C3D4E5F60718"))
        val v1 = r.avatars.value.getValue("A1B2C3D4E5F60718")
        link.emit(PicPart("friend", "A1B2C3D4E5F60718", 0, 1, Base64.getEncoder().encodeToString(byteArrayOf(9)), null, false))
        val v2 = r.avatars.value.getValue("A1B2C3D4E5F60718")
        assertTrue(v2.version > v1.version)
        assertEquals(v1.file, v2.file)
        assertEquals(listOf<Byte>(9), v2.file.readBytes().toList())
    }

    @Test
    fun failed_brightness_is_null() = runTest {
        val link = FakeLink()
        val r = repo(link)
        link.emit(dev.reixaforge.cardsnx.protocol.Sys(40))
        assertEquals(40, r.brightness.value)
        link.emit(dev.reixaforge.cardsnx.protocol.Sys(-1))
        assertEquals(null, r.brightness.value)
    }

    @Test
    fun icon_url_template() {
        assertEquals(
            "http://192.168.1.37:8765/icon/0100F2C0115B6000?key=0123456789abcdef0123456789abcdef",
            iconUrl("192.168.1.37", "0123456789abcdef0123456789abcdef", "0100F2C0115B6000"),
        )
    }
}
