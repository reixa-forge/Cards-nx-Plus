package dev.reixaforge.cardsnx.data

import dev.reixaforge.cardsnx.connection.SwitchLink
import dev.reixaforge.cardsnx.protocol.Achievements
import dev.reixaforge.cardsnx.protocol.AchievementsCmd
import dev.reixaforge.cardsnx.protocol.AlbumAfter
import dev.reixaforge.cardsnx.protocol.AlbumBefore
import dev.reixaforge.cardsnx.protocol.Alert
import dev.reixaforge.cardsnx.protocol.BackupCmd
import dev.reixaforge.cardsnx.protocol.Friend
import dev.reixaforge.cardsnx.protocol.Friends
import dev.reixaforge.cardsnx.protocol.FriendsCmd
import dev.reixaforge.cardsnx.protocol.Game
import dev.reixaforge.cardsnx.protocol.Games
import dev.reixaforge.cardsnx.protocol.GamesCmd
import dev.reixaforge.cardsnx.protocol.Hello
import dev.reixaforge.cardsnx.protocol.Homebrew
import dev.reixaforge.cardsnx.protocol.HomebrewApp
import dev.reixaforge.cardsnx.protocol.HomebrewCmd
import dev.reixaforge.cardsnx.protocol.Music
import dev.reixaforge.cardsnx.protocol.Notice
import dev.reixaforge.cardsnx.protocol.OrderCmd
import dev.reixaforge.cardsnx.protocol.MusicCmd
import dev.reixaforge.cardsnx.protocol.PadCmd
import dev.reixaforge.cardsnx.protocol.Pic
import dev.reixaforge.cardsnx.protocol.PicAssembler
import dev.reixaforge.cardsnx.protocol.PicPart
import dev.reixaforge.cardsnx.protocol.Profile
import dev.reixaforge.cardsnx.protocol.ProfileCmd
import dev.reixaforge.cardsnx.protocol.RenameCmd
import dev.reixaforge.cardsnx.protocol.RestorePart
import dev.reixaforge.cardsnx.protocol.Settings
import dev.reixaforge.cardsnx.protocol.SettingsCmd
import dev.reixaforge.cardsnx.protocol.SwitchMessage
import dev.reixaforge.cardsnx.protocol.SwitchState
import dev.reixaforge.cardsnx.protocol.Sys
import dev.reixaforge.cardsnx.protocol.SysCmd
import dev.reixaforge.cardsnx.protocol.Toast
import java.io.File
import java.util.Base64
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive

/** A profile picture; [version] changes whenever a new picture was saved to [file], so the UI can reload it. */
data class Face(val file: File, val version: Long)

/** Something for the phone's notification shade: an award ([kind] "achievement") or a Discord message ("discord"). */
data class PhoneAlert(val kind: String, val title: String, val text: String)

/** The app's tabs; [SwitchRepository.refresh] asks the Switch for what each one shows. */
enum class Tab { Home, Online, Album, Remote, Me, Awards, Settings }

/** The address of a game icon on the paired Switch (port 8765, path /icon/<TID16>, the pairing key as `key`). */
fun iconUrl(ip: String, key: String, tid: String): String = "http://$ip:8765/icon/$tid?key=$key"

/**
 * What the app knows about the Switch. Starts from [cache], follows the connection's messages and
 * asks for data whenever a link comes up.
 *
 * Collecting [SwitchLink.messages] starts in the constructor, before the caller starts the
 * connection, because that flow has no replay: the first `hello` carries the Switch's state.
 */
class SwitchRepository(
    private val connection: SwitchLink,
    private val cache: DiskCache,
    val album: AlbumStore,
    private val scope: CoroutineScope,
    /** Where messages are handled (JSON and base64 work); the caller's scope may be the main thread. */
    private val work: CoroutineDispatcher = Dispatchers.Default,
    /** Where the disk cache is read at startup (never the caller's thread). */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** The repository's scope: it lives as long as the app, for work that must outlive a screen. */
    val appScope: CoroutineScope get() = scope

    private val _state = MutableStateFlow<SwitchState?>(null)
    val state: StateFlow<SwitchState?> = _state.asStateFlow()

    private val _games = MutableStateFlow<List<Game>>(emptyList())
    val games: StateFlow<List<Game>> = _games.asStateFlow()

    private val _order = MutableStateFlow<List<String>>(emptyList())
    /** The games' ids in the Switch's My order (Arrange); empty until a Switch build that sends it. */
    val order: StateFlow<List<String>> = _order.asStateFlow()

    private val _homebrew = MutableStateFlow<List<HomebrewApp>>(emptyList())
    val homebrew: StateFlow<List<HomebrewApp>> = _homebrew.asStateFlow()

    private val _profile = MutableStateFlow<Profile?>(null)
    val profile: StateFlow<Profile?> = _profile.asStateFlow()

    private val _friends = MutableStateFlow<List<Friend>>(emptyList())
    val friends: StateFlow<List<Friend>> = _friends.asStateFlow()

    private val _achievements = MutableStateFlow<Achievements?>(null)
    val achievements: StateFlow<Achievements?> = _achievements.asStateFlow()

    private val _settings = MutableStateFlow<Map<String, JsonPrimitive>>(emptyMap())
    val settings: StateFlow<Map<String, JsonPrimitive>> = _settings.asStateFlow()

    private val _music = MutableStateFlow<Music?>(null)
    val music: StateFlow<Music?> = _music.asStateFlow()

    private val _brightness = MutableStateFlow<Int?>(null)
    val brightness: StateFlow<Int?> = _brightness.asStateFlow()

    private val _avatars = MutableStateFlow<Map<String, Face>>(emptyMap())
    /** Profile pictures: `"me"` and the ids of friends. */
    val avatars: StateFlow<Map<String, Face>> = _avatars.asStateFlow()

    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Text of the Switch's `toast` and `alert` messages. */
    val notices: SharedFlow<String> = _notices.asSharedFlow()

    private val _alerts = MutableSharedFlow<PhoneAlert>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Awards and Discord messages, for a notification when the app isn't on screen. */
    val alerts: SharedFlow<PhoneAlert> = _alerts.asSharedFlow()

    private val _backups = MutableSharedFlow<ByteArray>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** CardsNX's settings file, each time the Switch sends it ([askBackup]). */
    val backups: SharedFlow<ByteArray> = _backups.asSharedFlow()

    private val _newPhotos = MutableStateFlow(0)
    /** New photos that came while another tab was open (the Album tab's badge); 0 once Album opens. */
    val newPhotos: StateFlow<Int> = _newPhotos.asStateFlow()

    private val assembler = PicAssembler()

    /** Messages and [clear] take turns: [assembler] is used by one at a time. */
    private val turns = Mutex()
    @Volatile private var tab = Tab.Home

    /** The account in use on the Switch, as the last state said (null until one says). */
    private var user: String? = null

    /** Reading the cache and the album from disk; flows start empty and fill when it is done. */
    private val loading = scope.launch {
        val cached = withContext(io) { cache.load() }
        _games.value = sorted(cached.games?.games.orEmpty())
        _order.value = cached.games?.order.orEmpty()
        _homebrew.value = cached.homebrew?.list.orEmpty()
        _profile.value = cached.profile
        _friends.value = cached.friends?.friends.orEmpty()
        _achievements.value = cached.achievements
        _settings.value = cached.settings?.values.orEmpty()
        _avatars.value = withContext(io) { cached.faces.mapValues { (_, f) -> Face(f, f.lastModified()) } }
        album.flush()
    }

    init {
        album.onNew = { if (tab != Tab.Album) _newPhotos.update { it + 1 } }
        // Subscribed before this returns, so the connection can be started right after. Messages
        // wait for the disk read (they queue up in the connection's buffer), so it can't overwrite them.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            connection.messages.collect { m ->
                loading.join()
                turns.withLock { withContext(work) { handle(m) } }
            }
        }
    }

    /**
     * Forgets everything of the paired Switch: every flow back to its first value, the disk cache,
     * the album (photos and index), the half-received pictures and the new-photo badge. Waits for
     * the message being handled; what the connection delivers afterwards is of the next Switch.
     */
    suspend fun clear() {
        loading.join()
        turns.withLock {
            assembler.clear()
            _state.value = null
            user = null
            _games.value = emptyList()
            _order.value = emptyList()
            _homebrew.value = emptyList()
            _profile.value = null
            _friends.value = emptyList()
            _achievements.value = null
            _settings.value = emptyMap()
            _music.value = null
            _brightness.value = null
            _avatars.value = emptyMap()
            _newPhotos.value = 0
            cache.clear()
            album.clear()
        }
    }

    /** Asks the Switch for what [tab] shows, and remembers it as the open tab (it is asked again on reconnect). */
    fun refresh(tab: Tab) {
        this.tab = tab
        if (tab == Tab.Album) _newPhotos.value = 0
        ask(tab)
    }

    /** Asks for the 12 photos older than the oldest one held. */
    fun loadOlderPhotos() {
        album.photos.value.lastOrNull()?.let { connection.send(AlbumBefore(it.key)) }
    }

    /** Arrange: the games' ids in their new order, to the Switch's My order. False while offline. */
    fun arrange(tids: List<String>): Boolean = connection.send(OrderCmd(tids))

    /** Renames a game on the Switch; an empty [name] gives it its own name back. False while offline. */
    fun rename(tid: String, name: String): Boolean = connection.send(RenameCmd(tid, name.trim()))

    /** Asks for CardsNX's settings file (it arrives on [backups]). False while offline. */
    fun askBackup(): Boolean = connection.send(BackupCmd)

    /** Sends a settings backup back to the Switch, in parts the server takes (its frames are at most 64 KB). */
    fun restore(file: ByteArray): Boolean {
        val text = Base64.getEncoder().encodeToString(file)
        val chunks = text.chunked(RESTORE_PART)
        return chunks.withIndex().all { (i, c) -> connection.send(RestorePart(i, chunks.size, c)) }
    }

    /** Waits until everything received so far is on disk. */
    suspend fun flush() {
        cache.flush()
        album.flush()
    }

    private fun ask(tab: Tab) {
        when (tab) {
            Tab.Me -> {
                connection.send(ProfileCmd)
                connection.send(FriendsCmd(_avatars.value.keys.filter { it != "me" }.sorted()))
            }
            // Online shows what friends are playing: their presence comes with the list.
            Tab.Online -> connection.send(FriendsCmd(_avatars.value.keys.filter { it != "me" }.sorted()))
            Tab.Awards -> connection.send(AchievementsCmd)
            Tab.Settings -> connection.send(SettingsCmd)
            Tab.Remote -> {
                connection.send(PadCmd(0, 0f, 0f, 0f, 0f))
                connection.send(MusicCmd())
                connection.send(SysCmd())
            }
            Tab.Home, Tab.Album -> {}
        }
    }

    /**
     * Every hello follows the link coming Online, so [SwitchLink.send] works here. [userChanged]:
     * the hello named another account than before, whose profile, friends and awards are asked for.
     */
    private fun cameOnline(userChanged: Boolean) {
        connection.send(GamesCmd)
        connection.send(HomebrewCmd)
        connection.send(AlbumAfter(album.photos.value.firstOrNull()?.key ?: ""))
        if (userChanged) askUserData()
        if (!userChanged || tab !in USER_TABS) ask(tab)
    }

    /** The profile, friends and awards: all of them are the account's in use. */
    private fun askUserData() {
        ask(Tab.Me)
        ask(Tab.Awards)
    }

    /**
     * Remembers the account [state] names; true when it is another one than the last state's (the
     * Switch's user changed, and what was shown is someone else's). A state without one (an older
     * Switch build) changes nothing.
     */
    private fun noteUser(state: SwitchState?): Boolean {
        val now = state?.user ?: return false
        val before = user
        user = now
        return before != null && before != now
    }

    private suspend fun handle(m: SwitchMessage) {
        when (m) {
            is Hello -> {
                val changed = noteUser(m.state)
                m.state?.let { _state.value = it }
                cameOnline(changed)
            }
            is SwitchState -> {
                _state.value = m
                if (noteUser(m)) askUserData()
            }
            is Games -> {
                _games.value = sorted(m.games)
                _order.value = m.order
                cache.save(m)
            }
            is Homebrew -> {
                _homebrew.value = m.list
                cache.save(m)
            }
            is Profile -> {
                _profile.value = m
                cache.save(m)
            }
            is Friends -> {
                _friends.value = m.friends
                cache.save(m)
            }
            is Achievements -> {
                _achievements.value = m
                cache.save(m)
            }
            is Settings -> {
                _settings.value = m.values
                cache.save(m)
            }
            is Music -> _music.value = m
            is Sys -> _brightness.value = m.brightness.takeIf { it >= 0 } // -1: the Switch couldn't read it
            is Toast -> _notices.tryEmit(m.text)
            is Alert -> {
                _notices.tryEmit(m.text)
                _alerts.tryEmit(PhoneAlert("achievement", "CardsNX", m.text))
            }
            is Notice -> {
                _notices.tryEmit(if (m.text.isEmpty()) m.title else "${m.title}: ${m.text}")
                _alerts.tryEmit(PhoneAlert(m.kind, m.title, m.text))
            }
            is PicPart -> assembler.add(m)?.let { handlePic(it) }
            else -> {}
        }
    }

    private suspend fun handlePic(pic: Pic) {
        when (pic.kind) {
            "photo" -> album.add(pic)
            "backup" -> _backups.tryEmit(pic.jpeg)
            "avatar", "friend" -> {
                val id = if (pic.kind == "avatar") "me" else pic.key
                // In line, so two pictures of one id are saved in the order they came.
                cache.saveFace(id, pic.jpeg)?.let { file ->
                    _avatars.update { it + (id to Face(file, (it[id]?.version ?: 0L) + 1)) }
                }
            }
        }
    }

    private companion object {
        /** The tabs that show the account's own data (asked for again when the account changes). */
        val USER_TABS = setOf(Tab.Me, Tab.Online, Tab.Awards)

        /** Base64 characters per restore part: with the JSON around it, well under the server's 64 KB frame. */
        const val RESTORE_PART = 48 * 1024
    }

    private fun sorted(games: List<Game>): List<Game> = games.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
}
