package dev.reixaforge.cardsnx.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.ui.graphics.graphicsLayer
import dev.reixaforge.cardsnx.protocol.Playing
import dev.reixaforge.cardsnx.ui.components.FaceImage
import kotlin.math.absoluteValue
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.connection.SwitchLink
import dev.reixaforge.cardsnx.data.SwitchRepository
import dev.reixaforge.cardsnx.protocol.Command
import dev.reixaforge.cardsnx.protocol.Game
import dev.reixaforge.cardsnx.protocol.HomebrewApp
import dev.reixaforge.cardsnx.protocol.Launch
import dev.reixaforge.cardsnx.protocol.Nro
import dev.reixaforge.cardsnx.protocol.SwitchState
import dev.reixaforge.cardsnx.ui.components.AccentButton
import dev.reixaforge.cardsnx.ui.components.SoftButton
import dev.reixaforge.cardsnx.ui.components.halo
import dev.reixaforge.cardsnx.data.Face
import dev.reixaforge.cardsnx.data.NextendoStatus
import dev.reixaforge.cardsnx.data.OnlineModel
import dev.reixaforge.cardsnx.data.Tab
import dev.reixaforge.cardsnx.ui.friends.PlayingGroup
import dev.reixaforge.cardsnx.ui.friends.playingNow
import dev.reixaforge.cardsnx.ui.online.titleNames
import dev.reixaforge.cardsnx.ui.components.Eyebrow
import dev.reixaforge.cardsnx.ui.components.GameIcon
import dev.reixaforge.cardsnx.ui.components.Meter
import dev.reixaforge.cardsnx.ui.components.Panel
import dev.reixaforge.cardsnx.ui.components.SectionTitle
import dev.reixaforge.cardsnx.ui.components.Skeleton
import dev.reixaforge.cardsnx.ui.components.pressScale
import dev.reixaforge.cardsnx.ui.components.rememberHaptics
import dev.reixaforge.cardsnx.ui.theme.Cards
import kotlinx.coroutines.delay

object HomeTags {
    const val LIST = "homeList"
    const val SEARCH = "homeSearch"
    const val ARRANGE = "homeArrange"
}

/** How long, once online, an empty list is shown as "on its way" before it counts as empty. */
private const val ARRIVING_MS = 4_000L

/** Minutes as the page writes them: `45 min`, `2 h 5`, `12 h`. */
internal fun hours(min: Int): String =
    if (min < 60) "$min min" else "${min / 60} h" + if (min % 60 != 0 && min < 600) " ${min % 60}" else ""

/** How long something has been going, from its start in epoch ms. */
internal fun since(startMs: Long, nowMs: Long): String {
    val m = ((nowMs - startMs) / 60_000.0).let { Math.round(it).toInt() }.coerceAtLeast(0)
    return when {
        m < 1 -> "just now"
        m < 60 -> "for $m min"
        else -> "for ${m / 60} h ${m % 60} min"
    }
}

/** Home bound to the repository: the cached data shows at once, the Switch's follows. */
@Composable
fun HomeRoute(
    repository: SwitchRepository,
    link: SwitchLink,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    onToast: (String) -> Unit = {},
    onSheet: (Boolean) -> Unit = {},
    onWatch: () -> Unit = {},
    /** Nextendo's live counts (the Online tab's model), when the app has it. */
    online: OnlineModel? = null,
    /** Opens a tab of the bar (Online from the live strips, Remote from Now playing). */
    onOpen: (Tab) -> Unit = {},
) {
    val linkState by link.state.collectAsStateWithLifecycle()
    val state by repository.state.collectAsStateWithLifecycle()
    val games by repository.games.collectAsStateWithLifecycle()
    val homebrew by repository.homebrew.collectAsStateWithLifecycle()
    val friends by repository.friends.collectAsStateWithLifecycle()
    val avatars by repository.avatars.collectAsStateWithLifecycle()
    val nextendo = online?.state?.collectAsStateWithLifecycle()?.value?.status
    // Home never asks nextendo.network itself (only the open Online tab does): it shows the counts Online last got.
    val names = remember(nextendo, games) { titleNames(nextendo, games) }
    val playing = remember(friends, names) { playingNow(friends, names) }
    val order by repository.order.collectAsStateWithLifecycle()
    HomeScreen(
        linkState, state, games, homebrew, link::send, modifier, contentPadding, onToast, onSheet, onWatch,
        nextendo = nextendo,
        friendsPlaying = playing,
        avatars = avatars,
        onOpen = onOpen,
        order = order,
        onArrange = repository::arrange,
        onRename = repository::rename,
    )
}

/** The Halo carousel shows from this many games up (fewer read better as the grid alone). */
internal const val CAROUSEL_MIN = 3

/** How many games the carousel holds: the first of the Switch's list, most recently played first. */
private const val CAROUSEL_MAX = 10

/** Home: what's playing, battery and today, the games grid (→ sheet) and the homebrew list. */
@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    linkState: LinkState,
    switchState: SwitchState?,
    games: List<Game>,
    homebrew: List<HomebrewApp>,
    send: (Command) -> Boolean,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    onToast: (String) -> Unit = {},
    onSheet: (Boolean) -> Unit = {},
    onWatch: () -> Unit = {},
    nextendo: NextendoStatus? = null,
    friendsPlaying: List<PlayingGroup> = emptyList(),
    avatars: Map<String, Face> = emptyMap(),
    onOpen: (Tab) -> Unit = {},
    /** The Switch's My order (Arrange starts from it). */
    order: List<String> = emptyList(),
    /** Sends a new My order; false while offline. Null: no Arrange. */
    onArrange: ((List<String>) -> Boolean)? = null,
    /** Renames a game on the Switch ("" = its own name); false while offline. Null: no Rename. */
    onRename: ((String, String) -> Boolean)? = null,
) {
    val haptics = rememberHaptics()
    var arranging by rememberSaveable { mutableStateOf(false) }
    var renameTid by rememberSaveable { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    val online = linkState is LinkState.Online
    var query by rememberSaveable { mutableStateOf("") }
    var sheetTid by rememberSaveable { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<HomebrewApp?>(null) }

    // Data is "on its way" while connecting, and for a moment after coming online.
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(online) {
        settled = false
        if (online) {
            delay(ARRIVING_MS)
            settled = true
        }
    }
    val arriving = linkState == LinkState.Connecting || (online && !settled)

    val q = query.trim()
    // Lazy keys must be unique: a duplicate from the Switch shows once.
    val shownGames = remember(games, q) { games.distinctBy { it.tid }.filter { q.isEmpty() || it.name.contains(q, ignoreCase = true) } }
    val shownBrew = remember(homebrew, q) { homebrew.distinctBy { it.path }.filter { q.isEmpty() || it.name.contains(q, ignoreCase = true) } }
    val sheetGame = sheetTid?.let { tid -> games.firstOrNull { it.tid == tid } }
    val playing = switchState?.playing

    val sheetOpen = sheetGame != null
    val onSheetNow by rememberUpdatedState(onSheet)
    LaunchedEffect(sheetOpen) { onSheetNow(sheetOpen) }
    DisposableEffect(Unit) { onDispose { onSheetNow(false) } }

    SharedTransitionLayout(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(96.dp),
                modifier = Modifier.fillMaxSize().testTag(HomeTags.LIST),
                contentPadding = PaddingValues(
                    start = 18.dp,
                    end = 18.dp,
                    top = contentPadding.calculateTopPadding() + 4.dp,
                    bottom = contentPadding.calculateBottomPadding() + 24.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                wide("now") {
                    NowPlaying(
                        linkState,
                        switchState,
                        arriving,
                        onWatch = {
                            // As the page: offline, it says so instead of opening.
                            if (online) {
                                haptics.tick()
                                onWatch()
                            } else {
                                haptics.reject()
                                onToast("Your Switch is offline")
                            }
                        },
                        onRemote = {
                            haptics.tick()
                            onOpen(Tab.Remote)
                        },
                    )
                }
                if (nextendo != null) {
                    wide("live") {
                        LiveStrip(nextendo, playing) {
                            haptics.tick()
                            onOpen(Tab.Online)
                        }
                    }
                }
                wide("stats") { Stats(switchState, arriving) }
                val carousel = games.distinctBy { it.tid }.take(CAROUSEL_MAX)
                if (q.isEmpty() && carousel.size >= CAROUSEL_MIN) {
                    wide("carouselTitle") { SectionTitle("Jump back in", modifier = Modifier.padding(top = 8.dp)) }
                    wide("carousel") {
                        HaloCarousel(carousel, nextendo, playing?.tid) { g ->
                            haptics.tick()
                            focus.clearFocus()
                            sheetTid = g.tid
                        }
                    }
                }
                if (friendsPlaying.isNotEmpty()) {
                    wide("friends") {
                        FriendsStrip(friendsPlaying, avatars) {
                            haptics.tick()
                            onOpen(Tab.Online)
                        }
                    }
                }
                wide("gamesTitle") {
                    Row(verticalAlignment = Alignment.Bottom) {
                        SectionTitle(
                            "Your games",
                            count = if (games.isEmpty()) "" else games.size.toString(),
                            modifier = Modifier.weight(1f).padding(top = 8.dp),
                        )
                        if (onArrange != null && games.size > 1) {
                            TextButton(
                                onClick = {
                                    if (online) {
                                        haptics.tick()
                                        arranging = true
                                    } else {
                                        haptics.reject()
                                        onToast("Your Switch is offline")
                                    }
                                },
                                modifier = Modifier.padding(bottom = 2.dp).testTag(HomeTags.ARRANGE),
                            ) { Text("Arrange", color = Cards.Teal, style = MaterialTheme.typography.labelLarge) }
                        }
                    }
                }
                wide("search") {
                    SearchField(query, { query = it }, onDone = { focus.clearFocus() })
                }
                when {
                    shownGames.isNotEmpty() -> items(shownGames, key = { "g-" + it.tid }, contentType = { "game" }) { g ->
                        GameTile(
                            g,
                            isPlaying = playing?.tid == g.tid,
                            hidden = sheetGame?.tid == g.tid,
                            modifier = Modifier.animateItem(),
                            onClick = {
                                haptics.tick()
                                focus.clearFocus()
                                sheetTid = g.tid
                            },
                        )
                    }
                    games.isEmpty() && arriving -> items(8, key = { "gs-$it" }, contentType = { "game" }) { GameTileSkeleton() }
                    games.isEmpty() -> wide("gamesEmpty") { Muted("Your games show up here once the Switch is on.") }
                    else -> wide("gamesNone") { Muted("No games match “$q”.") }
                }

                if (homebrew.isNotEmpty() || arriving) {
                    wide("brewTitle") {
                        SectionTitle("Homebrew", count = if (homebrew.isEmpty()) "" else homebrew.size.toString(), modifier = Modifier.padding(top = 8.dp))
                    }
                    if (homebrew.isEmpty()) {
                        for (i in 0 until 3) wide("bs-$i") { BrewRowSkeleton(first = i == 0, last = i == 2) }
                    } else if (shownBrew.isEmpty()) {
                        wide("brewNone") { Muted("No homebrew matches “$q”.") }
                    } else {
                        shownBrew.forEachIndexed { i, app ->
                            wide("b-" + app.path) {
                                BrewRow(app, first = i == 0, last = i == shownBrew.lastIndex, modifier = Modifier.animateItem()) {
                                    haptics.tick()
                                    confirm = app
                                }
                            }
                        }
                    }
                }
            }

            GameSheet(
                game = sheetGame,
                note = { g ->
                    when {
                        !online -> "Your Switch is offline"
                        playing?.tid == g.tid -> "Playing now"
                        playing != null -> "Closes ${playing.name} first (the Switch asks)"
                        else -> "Starts on your Switch"
                    }
                },
                canPlay = { g -> online && playing?.tid != g.tid },
                onPlay = { g ->
                    if (send(Launch(g.tid))) {
                        haptics.confirm()
                        onToast("Starting ${g.name}")
                    } else {
                        haptics.reject()
                        onToast("Your Switch is offline")
                    }
                    sheetTid = null
                },
                onDismiss = { sheetTid = null },
                scope = this,
                onRename = if (onRename == null) null else { g ->
                    if (online) {
                        haptics.tick()
                        sheetTid = null // (the sheet goes; the rename dialog takes its place)
                        renameTid = g.tid
                    } else {
                        haptics.reject()
                        onToast("Your Switch is offline")
                    }
                },
            )
        }
    }

    if (arranging && onArrange != null) {
        ArrangeGames(games, order, onSave = { tids ->
            arranging = false
            if (onArrange(tids)) haptics.confirm() else {
                haptics.reject()
                onToast("Your Switch is offline")
            }
        }, onCancel = { arranging = false })
    }
    val renaming = renameTid?.let { tid -> games.firstOrNull { it.tid == tid } }
    if (renaming != null && onRename != null) {
        RenameGame(renaming, onDone = { name ->
            renameTid = null
            if (onRename(renaming.tid, name)) haptics.confirm() else {
                haptics.reject()
                onToast("Your Switch is offline")
            }
        }, onCancel = { renameTid = null })
    }

    confirm?.let { app ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            containerColor = Cards.Panel2,
            shape = Cards.CardShape,
            title = { Text("Open ${app.name}?", style = MaterialTheme.typography.titleLarge) },
            text = { Text("It opens on your Switch.", style = MaterialTheme.typography.bodyMedium, color = Cards.Muted) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    if (send(Nro(app.path))) {
                        haptics.confirm()
                        onToast("Opening ${app.name}")
                    } else {
                        haptics.reject()
                        onToast("Your Switch is offline")
                    }
                }) { Text("Open", color = Cards.Teal, style = MaterialTheme.typography.labelLarge) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = null }) { Text("Cancel", color = Cards.Muted, style = MaterialTheme.typography.labelLarge) }
            },
        )
    }
}

/** A full-width item of the grid. */
private fun androidx.compose.foundation.lazy.grid.LazyGridScope.wide(key: String, content: @Composable LazyGridItemScope.() -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }, content = content)

@Composable
private fun Muted(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp), color = Cards.Muted, modifier = Modifier.padding(horizontal = 2.dp))
}

// ---- Now playing

@Composable
private fun NowPlaying(linkState: LinkState, state: SwitchState?, arriving: Boolean, onWatch: () -> Unit, onRemote: () -> Unit = {}) {
    val online = linkState is LinkState.Online
    val p = state?.playing
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(30_000)
            value = System.currentTimeMillis()
        }
    }
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val art = Modifier.size(84.dp).shadow(16.dp, Cards.TileShape, ambientColor = Color.Black, spotColor = Color.Black)
            if (p != null) {
                // The game in focus wears the Halo ring, as on the Switch.
                GameIcon(p.tid, p.name, Modifier.size(84.dp).halo(Cards.TileShape, on = online))
            } else {
                Box(art.clip(Cards.TileShape).background(Cards.Panel2).border(1.dp, Cards.Line, Cards.TileShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.SportsEsports, contentDescription = null, tint = Cards.Muted, modifier = Modifier.size(36.dp))
                }
            }
            Column(Modifier.weight(1f).heightIn(min = 84.dp), verticalArrangement = Arrangement.Center) {
                if (state == null && arriving) {
                    Skeleton(Modifier.width(90.dp).height(12.dp), RoundedCornerShape(6.dp))
                    Skeleton(Modifier.padding(top = 10.dp).fillMaxWidth(0.8f).height(22.dp), RoundedCornerShape(8.dp))
                    Skeleton(Modifier.padding(top = 8.dp).width(70.dp).height(12.dp), RoundedCornerShape(6.dp))
                } else {
                    val label = if (!online) "Last seen" else if (p != null) "Now playing" else "On the Switch"
                    val name = p?.name ?: when {
                        online -> "In HOME"
                        // Only "can't find it" suggests it is off; busy or re-paired are told by the pill.
                        linkState == LinkState.Offline -> "Switch is asleep or off"
                        else -> "Not connected"
                    }
                    // A running "for N min" only while the Switch is there to vouch for it.
                    val duration = if (online && p != null && p.since > 0) since(p.since, now) else ""
                    AnimatedContent(
                        targetState = Triple(label, name, duration),
                        transitionSpec = { fadeIn(tween(220, delayMillis = 60)) togetherWith fadeOut(tween(120)) },
                        label = "now",
                    ) { (l, n, s) ->
                        Column {
                            Eyebrow(l)
                            Text(
                                n,
                                style = MaterialTheme.typography.headlineSmall,
                                modifier = Modifier.padding(vertical = 4.dp),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (s.isNotEmpty()) Text(s, style = MaterialTheme.typography.bodyMedium, color = Cards.Muted)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AccentButton(
                "Watch the screen",
                onClick = onWatch,
                modifier = Modifier.weight(1.3f),
                leading = { Icon(Icons.Rounded.Tv, contentDescription = null, modifier = Modifier.size(20.dp)) },
            )
            SoftButton(
                "Remote",
                onClick = onRemote,
                modifier = Modifier.weight(1f),
                leading = { Icon(Icons.Rounded.SportsEsports, contentDescription = null, modifier = Modifier.size(20.dp)) },
            )
        }
    }
}

// ---- Battery and today

@Composable
private fun Stats(state: SwitchState?, arriving: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val charging = state?.charging == true
        Stat(
            label = if (charging) "Charging" else "Battery",
            value = state?.let { "${it.battery}%" },
            fraction = (state?.battery ?: 0) / 100f,
            loading = state == null && arriving,
            modifier = Modifier.weight(1f),
            trailing = if (charging) {
                { Icon(Icons.Rounded.Bolt, contentDescription = "Charging", tint = Cards.Amber, modifier = Modifier.size(22.dp)) }
            } else {
                null
            },
        )
        Stat(
            label = "Played today",
            value = state?.let { hours(it.todayMinutes) },
            fraction = (state?.todayMinutes ?: 0) / 300f, // full at 5 hours, as on the page
            loading = state == null && arriving,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun Stat(
    label: String,
    value: String?,
    fraction: Float,
    loading: Boolean,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier
            .clip(shape)
            .background(Cards.Panel)
            .border(1.dp, Cards.Line, shape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), color = Cards.Muted)
        Box(Modifier.height(36.dp), contentAlignment = Alignment.CenterStart) {
            if (loading) {
                Skeleton(Modifier.width(64.dp).height(24.dp), RoundedCornerShape(8.dp))
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AnimatedContent(
                        value ?: "–",
                        transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) },
                        label = "stat",
                    ) { Text(it, style = MaterialTheme.typography.headlineMedium.copy(fontSize = 26.sp)) }
                    trailing?.invoke()
                }
            }
        }
        Meter(fraction, Modifier.padding(top = 8.dp).fillMaxWidth().height(6.dp))
    }
}

// ---- Search

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit, onDone: () -> Unit) {
    TextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().testTag(HomeTags.SEARCH),
        placeholder = { Text("Search games and homebrew", color = Cards.Muted) },
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = Cards.Muted) },
        trailingIcon = {
            AnimatedVisibility(value.isNotEmpty(), enter = fadeIn(), exit = fadeOut()) {
                IconButton(onClick = { onChange("") }) { Icon(Icons.Rounded.Close, contentDescription = "Clear search", tint = Cards.Muted) }
            }
        },
        singleLine = true,
        shape = Cards.FieldShape,
        textStyle = MaterialTheme.typography.bodyLarge,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { onDone() }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Cards.Panel,
            unfocusedContainerColor = Cards.Panel,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            cursorColor = Cards.Teal,
        ),
    )
}

// ---- Games grid

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun SharedTransitionScope.GameTile(
    game: Game,
    isPlaying: Boolean,
    hidden: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    Column(
        modifier
            .pressScale(source, 0.94f)
            .clickable(source, indication = null, role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .then(if (isPlaying) Modifier.border(3.dp, Cards.Teal, RoundedCornerShape(24.dp)).padding(5.dp) else Modifier),
        ) {
            TileIcon(game, hidden, source)
        }
        Text(
            game.name,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, lineHeight = 15.sp),
            textAlign = TextAlign.Center,
            maxLines = 2,
            minLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 7.dp),
        )
    }
}

/** The tile's icon; it hides while the sheet shows it (the shared element flies between the two). */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun SharedTransitionScope.TileIcon(game: Game, hidden: Boolean, source: MutableInteractionSource) {
    AnimatedVisibility(!hidden, enter = fadeIn(tween(150, delayMillis = 120)), exit = fadeOut(tween(90))) {
        GameIcon(
            game.tid,
            game.name,
            Modifier
                .sharedElement(rememberSharedContentState(iconKey(game.tid)), this@AnimatedVisibility)
                .fillMaxSize()
                .clip(Cards.TileShape)
                .indication(source, ripple()),
        )
    }
}

@Composable
private fun GameTileSkeleton() {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Skeleton(Modifier.fillMaxWidth().aspectRatio(1f), Cards.TileShape)
        Skeleton(Modifier.padding(top = 9.dp).fillMaxWidth(0.7f).height(11.dp), RoundedCornerShape(5.dp))
        Box(Modifier.height(15.dp))
    }
}

// ---- Homebrew list (one rounded group, one grid item per row)

private fun groupShape(first: Boolean, last: Boolean) = RoundedCornerShape(
    topStart = if (first) 20.dp else 0.dp,
    topEnd = if (first) 20.dp else 0.dp,
    bottomStart = if (last) 20.dp else 0.dp,
    bottomEnd = if (last) 20.dp else 0.dp,
)

/** Pulls rows of the group together over the grid's spacing, so they read as one list. */
private fun Modifier.joined(first: Boolean): Modifier =
    if (first) this else layout { m, c ->
        val gap = 14.dp.roundToPx()
        val p = m.measure(c)
        layout(p.width, (p.height - gap).coerceAtLeast(0)) { p.place(0, -gap) }
    }

@Composable
private fun BrewRow(app: HomebrewApp, first: Boolean, last: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = groupShape(first, last)
    Row(
        modifier
            .joined(first)
            .fillMaxWidth()
            .clip(shape)
            .background(Cards.Panel)
            .drawBehind { if (!first) drawLine(Cards.Line, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(Cards.Panel2),
            contentAlignment = Alignment.Center,
        ) {
            Text(app.name.trim().take(1).uppercase(), fontWeight = FontWeight.ExtraBold, color = Cards.Muted)
        }
        Column(Modifier.weight(1f)) {
            Text(app.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                app.path.removePrefix("sdmc:").removePrefix("/switch/"),
                style = MaterialTheme.typography.bodySmall,
                color = Cards.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun BrewRowSkeleton(first: Boolean, last: Boolean) {
    Row(
        Modifier
            .joined(first)
            .fillMaxWidth()
            .clip(groupShape(first, last))
            .background(Cards.Panel)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Skeleton(Modifier.size(42.dp), RoundedCornerShape(12.dp))
        Column(Modifier.weight(1f)) {
            Skeleton(Modifier.fillMaxWidth(0.5f).height(14.dp), RoundedCornerShape(6.dp))
            Skeleton(Modifier.padding(top = 6.dp).fillMaxWidth(0.3f).height(11.dp), RoundedCornerShape(5.dp))
        }
    }
}

// ---- Live on Nextendo, the Halo carousel, friends playing

object HomeLiveTags {
    const val LIVE = "homeLive"
    const val CAROUSEL = "homeCarousel"
    const val FRIENDS = "homeFriends"
}

/** Players on Nextendo now, and how many are in the game this Switch is playing. Opens Online. */
@Composable
private fun LiveStrip(status: NextendoStatus, playing: Playing?, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    val inGame = playing?.tid?.let { status.gameOf(it)?.players }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Cards.Green.copy(alpha = 0.08f))
            .border(1.dp, Cards.Green.copy(alpha = 0.28f), shape)
            .clickable(role = Role.Button, onClickLabel = "Open Online", onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag(HomeLiveTags.LIVE),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(10.dp).background(Cards.Green, CircleShape))
        val total = status.players
        val text = buildString {
            append(if (total == 1) "1 player" else "$total players")
            append(" on Nextendo")
            if (inGame != null && playing != null) append(" · $inGame in ${playing.name}")
        }
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Cards.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Cards.Green)
    }
}

/**
 * The Switch's Halo layout on the phone: the game in focus in the middle, ringed in teal, the others
 * smaller and dimmer either side. Under it, its name and how many play it on Nextendo now.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HaloCarousel(games: List<Game>, status: NextendoStatus?, playingTid: String?, onOpen: (Game) -> Unit) {
    val pager = rememberPagerState { games.size }
    val card = 150.dp
    Column(Modifier.fillMaxWidth().testTag(HomeLiveTags.CAROUSEL), horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val side = ((maxWidth - card) / 2).coerceAtLeast(0.dp)
            HorizontalPager(
                state = pager,
                pageSize = PageSize.Fixed(card),
                contentPadding = PaddingValues(horizontal = side),
                pageSpacing = 4.dp,
                modifier = Modifier.fillMaxWidth().height(card + 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) { page ->
                val g = games[page]
                val distance = ((pager.currentPage - page) + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                val focused = page == pager.currentPage
                val shape = RoundedCornerShape(28.dp)
                Box(
                    Modifier
                        .size(card)
                        .graphicsLayer {
                            val s = 1f - 0.18f * distance
                            scaleX = s
                            scaleY = s
                            alpha = 1f - 0.55f * distance
                        }
                        .halo(shape, on = focused, glow = 22.dp)
                        .clip(shape)
                        .clickable(role = Role.Button, onClickLabel = "Open ${g.name}") { onOpen(g) },
                ) {
                    GameIcon(g.tid, g.name, Modifier.fillMaxSize(), shape = shape, letterSize = 48.sp)
                }
            }
        }
        val g = games.getOrNull(pager.currentPage)
        if (g != null) {
            Text(
                g.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp, start = 24.dp, end = 24.dp),
            )
            val n = status?.gameOf(g.tid)?.players
            val line = when {
                playingTid != null && playingTid.equals(g.tid, ignoreCase = true) -> "Playing now" + if (n != null && n > 0) " · $n on Nextendo" else ""
                n != null && n > 0 -> "$n playing on Nextendo"
                else -> "${pager.currentPage + 1} of ${games.size}"
            }
            Text(
                line,
                style = MaterialTheme.typography.bodySmall,
                color = if (n != null && n > 0) Cards.Green else Cards.Muted,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** Friends in games now: their faces and who plays what. Opens Online. */
@Composable
private fun FriendsStrip(groups: List<PlayingGroup>, avatars: Map<String, Face>, onClick: () -> Unit) {
    val first = groups.first()
    val lead = when (first.friends.size) {
        1 -> "${first.friends[0].name} is in ${first.name.ifEmpty { "a game" }}"
        2 -> "${first.friends[0].name} and ${first.friends[1].name} are in ${first.name.ifEmpty { "a game" }}"
        else -> "${first.friends[0].name} and ${first.friends.size - 1} others are in ${first.name.ifEmpty { "a game" }}"
    }
    val rest = groups.drop(1)
    val more = when {
        rest.isEmpty() -> null
        rest.size == 1 -> "${rest[0].friends[0].name} is playing ${rest[0].name.ifEmpty { "a game" }}"
        else -> "${rest.sumOf { it.friends.size }} more friends in ${rest.size} games"
    }
    Panel(
        Modifier
            .fillMaxWidth()
            .clip(Cards.CardShape)
            .clickable(role = Role.Button, onClickLabel = "Open Online", onClick = onClick)
            .testTag(HomeLiveTags.FRIENDS),
        padding = 14,
    ) {
        Eyebrow("Friends playing")
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy((-10).dp)) {
                for (f in groups.flatMap { it.friends }.take(3)) FaceImage(avatars[f.id], f.name, Modifier.size(34.dp), letterSize = 14.sp)
            }
            Column(Modifier.weight(1f)) {
                Text(lead, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (more != null) Text(more, style = MaterialTheme.typography.bodySmall, color = Cards.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Cards.Muted)
        }
    }
}
