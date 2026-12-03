package dev.reixaforge.cardsnx.ui

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.connection.SwitchLink
import dev.reixaforge.cardsnx.data.AlbumStore
import dev.reixaforge.cardsnx.data.DiskCache
import dev.reixaforge.cardsnx.data.IconLoader
import dev.reixaforge.cardsnx.data.SwitchRepository
import dev.reixaforge.cardsnx.pairing.PairedSwitch
import dev.reixaforge.cardsnx.pairing.PairingStore
import dev.reixaforge.cardsnx.protocol.AlbumAfter
import dev.reixaforge.cardsnx.protocol.Command
import dev.reixaforge.cardsnx.protocol.Friend
import dev.reixaforge.cardsnx.protocol.Friends
import dev.reixaforge.cardsnx.protocol.Game
import dev.reixaforge.cardsnx.protocol.Games
import dev.reixaforge.cardsnx.protocol.GamesCmd
import dev.reixaforge.cardsnx.protocol.Hello
import dev.reixaforge.cardsnx.protocol.HomebrewCmd
import dev.reixaforge.cardsnx.protocol.PicPart
import dev.reixaforge.cardsnx.protocol.SwitchMessage
import java.io.File
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

private class FakeLink : SwitchLink {
    override val state = MutableStateFlow<LinkState>(LinkState.Connecting)
    override val messages = MutableSharedFlow<SwitchMessage>(extraBufferCapacity = 64)
    val sent = mutableListOf<Command>()

    override fun send(cmd: Command): Boolean {
        if (state.value !is LinkState.Online) return false
        sent += cmd
        return true
    }

    fun comesOnline() {
        state.value = LinkState.Online("192.168.1.37")
        check(messages.tryEmit(Hello(true, null)))
    }

    fun emit(m: SwitchMessage) = check(messages.tryEmit(m))
}

/** Forgetting or re-pairing with another Switch leaves nothing of the old one on the phone. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppViewModelTest {
    @get:Rule val tmp = TemporaryFolder()

    private val key1 = "0123456789abcdef0123456789abcdef"
    private val key2 = "fedcba9876543210fedcba9876543210"

    private lateinit var root: File
    private lateinit var link: FakeLink
    private lateinit var pairing: PairingStore
    private lateinit var repo: SwitchRepository
    private lateinit var vm: AppViewModel
    private val repaired = mutableListOf<PairedSwitch>()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        root = tmp.newFolder()
        link = FakeLink()
        val ds = PreferenceDataStoreFactory.create(scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) {
            File(root, "pairing.preferences_pb")
        }
        pairing = PairingStore(ds)
        repo = SwitchRepository(
            link,
            DiskCache(File(root, "cache"), Dispatchers.Unconfined),
            AlbumStore(File(root, "files"), Dispatchers.Unconfined),
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            Dispatchers.Unconfined,
            Dispatchers.Unconfined,
        )
        val icons = IconLoader.create(RuntimeEnvironment.getApplication(), { OkHttpClient() }, File(root, "icons"))
        vm = AppViewModel(pairing, link, repo, icons, { repaired += it })
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun part(kind: String, key: String) =
        PicPart(kind, key, 0, 1, Base64.getEncoder().encodeToString(byteArrayOf(5, 6, 7)), "Zelda", false)

    private suspend fun seed() {
        link.emit(Games(listOf(Game("0100000000010000", "Mario"))))
        link.emit(Friends(listOf(Friend("A1B2C3D4E5F60718", "Mika", 2, 1764690000, true))))
        link.emit(part("photo", "20240201000000"))
        link.emit(part("avatar", "me"))
        repo.flush()
        assertEquals(1, repo.games.value.size)
        assertEquals(1, repo.album.photos.value.size)
        assertEquals(setOf("me"), repo.avatars.value.keys)
    }

    private fun eventually(what: String, check: () -> Boolean) = runBlocking {
        val end = System.nanoTime() + 5_000_000_000L
        while (!check()) {
            if (System.nanoTime() > end) throw AssertionError("not true in time: $what")
            kotlinx.coroutines.delay(10)
        }
    }

    private fun files(dir: String) = File(root, dir).walkTopDown().filter { it.isFile }.toList()

    @Test
    fun forget_leaves_nothing_of_the_switch() = runBlocking {
        pairing.save(PairedSwitch(key1, "192.168.1.37"))
        seed()
        assertTrue(files("files/album").isNotEmpty())
        assertTrue(files("cache").isNotEmpty())

        vm.forget()
        eventually("paired is gone") { runBlocking { pairing.paired.first() } == null }
        eventually("repository is empty") {
            repo.games.value.isEmpty() && repo.friends.value.isEmpty() && repo.profile.value == null &&
                repo.avatars.value.isEmpty() && repo.album.photos.value.isEmpty() && repo.settings.value.isEmpty()
        }
        eventually("disk is empty") { files("files/album").isEmpty() && files("cache").isEmpty() }
    }

    @Test
    fun a_new_key_starts_empty_and_asks_for_all_photos() = runBlocking {
        pairing.save(PairedSwitch(key1, "192.168.1.37"))
        seed()

        vm.pair(PairedSwitch(key2, "192.168.1.50"))
        eventually("paired changed") { runBlocking { pairing.paired.first() }?.key == key2 }
        eventually("repository is empty") {
            repo.games.value.isEmpty() && repo.album.photos.value.isEmpty() && repo.avatars.value.isEmpty()
        }
        assertEquals(listOf(PairedSwitch(key2, "192.168.1.50")), repaired)

        link.comesOnline()
        assertEquals(listOf(GamesCmd, HomebrewCmd, AlbumAfter("")), link.sent)
    }

    @Test
    fun the_same_key_at_a_new_ip_keeps_the_data() = runBlocking {
        pairing.save(PairedSwitch(key1, "192.168.1.37"))
        seed()

        vm.pair(PairedSwitch(key1, "192.168.1.50"))
        eventually("paired changed") { runBlocking { pairing.paired.first() }?.ip == "192.168.1.50" }
        eventually("keeper told") { repaired.size == 1 }
        assertEquals(1, repo.games.value.size)
        assertEquals(1, repo.album.photos.value.size)
    }
}
