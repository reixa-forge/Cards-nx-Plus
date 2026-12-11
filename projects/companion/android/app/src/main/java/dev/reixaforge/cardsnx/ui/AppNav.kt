package dev.reixaforge.cardsnx.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.data.OnlineModel
import dev.reixaforge.cardsnx.data.Tab
import dev.reixaforge.cardsnx.ui.components.IconSource
import dev.reixaforge.cardsnx.ui.components.LocalIconSource
import dev.reixaforge.cardsnx.ui.components.PILL_MAX_LINES
import dev.reixaforge.cardsnx.ui.components.PillChrome
import dev.reixaforge.cardsnx.ui.components.StatusPill
import dev.reixaforge.cardsnx.ui.components.pillText
import dev.reixaforge.cardsnx.ui.components.pillTextStyle
import dev.reixaforge.cardsnx.ui.components.rememberHaptics
import dev.reixaforge.cardsnx.ui.album.AlbumRoute
import dev.reixaforge.cardsnx.ui.album.LocalPhotoTransition
import dev.reixaforge.cardsnx.ui.album.PhotoViewer
import dev.reixaforge.cardsnx.ui.awards.AwardsRoute
import dev.reixaforge.cardsnx.ui.files.FilesScreen
import dev.reixaforge.cardsnx.ui.home.HomeRoute
import dev.reixaforge.cardsnx.ui.me.MeRoute
import dev.reixaforge.cardsnx.ui.online.OnlineRoute
import dev.reixaforge.cardsnx.ui.remote.RemoteRoute
import dev.reixaforge.cardsnx.ui.settings.SettingsRoute
import dev.reixaforge.cardsnx.ui.watch.WatchScreen
import dev.reixaforge.cardsnx.pairing.PairedSwitch
import dev.reixaforge.cardsnx.ui.pairing.PairingScreen
import dev.reixaforge.cardsnx.ui.pairing.rememberCanScan
import dev.reixaforge.cardsnx.ui.theme.Cards
import dev.reixaforge.cardsnx.ui.theme.CardsTheme
import kotlinx.coroutines.launch

/**
 * A page: route, label and icons (outlined, filled when selected). [parent] is null for the five in
 * the bottom bar; Awards and Settings open from Me, keep Me lit in the bar and show a back arrow.
 */
private class TabSpec(val tab: Tab, val label: String, val icon: ImageVector, val selectedIcon: ImageVector, val parent: Tab? = null) {
    val route: String get() = tab.name.lowercase()
}

private val Tabs = listOf(
    TabSpec(Tab.Home, "Home", Icons.Outlined.Home, Icons.Rounded.Home),
    TabSpec(Tab.Online, "Online", Icons.Outlined.Public, Icons.Rounded.Public),
    TabSpec(Tab.Remote, "Remote", Icons.Outlined.SportsEsports, Icons.Rounded.SportsEsports),
    TabSpec(Tab.Album, "Album", Icons.Outlined.PhotoLibrary, Icons.Rounded.PhotoLibrary),
    TabSpec(Tab.Me, "Me", Icons.Outlined.Person, Icons.Rounded.Person),
    TabSpec(Tab.Awards, "Awards", Icons.Outlined.EmojiEvents, Icons.Rounded.EmojiEvents, parent = Tab.Me),
    TabSpec(Tab.Settings, "Settings", Icons.Outlined.Settings, Icons.Rounded.Settings, parent = Tab.Me),
)

/** The tabs in the bottom bar. */
private val BarTabs = Tabs.filter { it.parent == null }

/** The test tag of a tab's badge in the bottom bar. */
internal fun tabBadgeTag(tab: Tab) = "tabBadge-" + tab.name.lowercase()

/** The bottom bar's height above the system navigation bar. */
private val BarHeight = 80.dp

/** The whole app: nothing while the pairing is read, Pairing when there is none, else the tabs. */
@Composable
fun CardsApp(vm: AppViewModel) {
    val pair by vm.pairState.collectAsStateWithLifecycle()
    CardsTheme {
        Box(Modifier.fillMaxSize().background(Cards.Night)) {
            AnimatedContent(
                targetState = when (pair) {
                    PairState.Loading -> 0
                    PairState.None -> 1
                    is PairState.Paired -> 2
                },
                transitionSpec = {
                    (fadeIn(tween(320, delayMillis = 80)) + scaleIn(tween(320), initialScale = 0.97f)) togetherWith
                        (fadeOut(tween(160)) + scaleOut(tween(200), targetScale = 1.03f))
                },
                label = "pairing",
            ) { screen ->
                when (screen) {
                    0 -> Box(Modifier.fillMaxSize())
                    1 -> PairingScreen(onPaired = vm::pair)
                    else -> AppShell(vm)
                }
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun AppShell(vm: AppViewModel) {
    val pair by vm.pairState.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val usb by vm.usbStatus.collectAsStateWithLifecycle()
    val paired = (pair as? PairState.Paired)?.switch
    val nav = rememberNavController()
    val haptics = rememberHaptics()
    val snackbar = remember { SnackbarHostState() }
    val coroutines = rememberCoroutineScope()
    var barHidden by remember { mutableStateOf(false) }
    var repairing by rememberSaveable { mutableStateOf(false) }
    // The photo open in the viewer (over the whole app), by key.
    var viewing by rememberSaveable { mutableStateOf<String?>(null) }
    // The Switch's screen, full screen over the app.
    var watching by rememberSaveable { mutableStateOf(false) }
    // The Switch's SD card (Settings > Files), over the app.
    var browsing by rememberSaveable { mutableStateOf(false) }
    val newPhotos by vm.repository.newPhotos.collectAsStateWithLifecycle()

    val toast: (String) -> Unit = { text ->
        coroutines.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(text)
        }
    }
    LaunchedEffect(vm) { vm.repository.notices.collect { toast(it) } }
    LaunchedEffect(vm) { vm.updates?.errors?.collect { toast(it) } }
    LaunchedEffect(vm) { vm.files?.notices?.collect { toast(it) } }

    val entry by nav.currentBackStackEntryAsState()
    val current = Tabs.firstOrNull { spec -> entry?.destination?.hierarchy?.any { it.route == spec.route } == true } ?: Tabs[0]
    LaunchedEffect(current.tab) { vm.refresh(current.tab) }
    // A tab of the bar, as the bar opens it: each tab keeps its own back stack and scroll.
    val goTo: (Tab) -> Unit = { tab ->
        val spec = Tabs.first { it.tab == tab }
        nav.navigate(spec.route) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    val iconSource = remember(paired, link, vm.icons) {
        paired?.let { IconSource(vm.icons, (link as? LinkState.Online)?.ip ?: it.ip, it.key) }
    }
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val contentPadding = PaddingValues(bottom = barSpace() + navInset)

    // One shared-transition scope over the tabs and the photo viewer, so a photo flies between them.
    SharedTransitionLayout(Modifier.fillMaxSize()) {
    CompositionLocalProvider(LocalIconSource provides iconSource, LocalPhotoTransition provides this) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Header(
                    title = current.label,
                    link = link,
                    usb = usb,
                    onRepair = {
                        haptics.tick()
                        repairing = true
                    },
                    onBack = if (current.parent != null) {
                        {
                            haptics.tick()
                            nav.popBackStack()
                        }
                    } else {
                        null
                    },
                )
                NavHost(
                    navController = nav,
                    startDestination = Tabs[0].route,
                    modifier = Modifier.weight(1f),
                    enterTransition = { fadeIn(tween(220, delayMillis = 70)) + scaleIn(tween(260), initialScale = 0.98f) },
                    exitTransition = { fadeOut(tween(90)) },
                    popEnterTransition = { fadeIn(tween(220, delayMillis = 70)) + scaleIn(tween(260), initialScale = 0.98f) },
                    popExitTransition = { fadeOut(tween(120)) + scaleOut(tween(200), targetScale = 0.98f) },
                ) {
                    composable(Tab.Home.name.lowercase()) {
                        HomeRoute(
                            repository = vm.repository,
                            link = vm.connectionLink,
                            contentPadding = contentPadding,
                            onToast = toast,
                            onSheet = { barHidden = it },
                            onWatch = { watching = true },
                            online = vm.online?.model,
                            onOpen = { tab -> goTo(tab) },
                        )
                    }
                    composable(Tab.Online.name.lowercase()) {
                        val online = vm.online
                        if (online != null) {
                            OnlineRoute(online.model, vm.repository, online.webIcons, online.iconUrl, contentPadding = contentPadding, link = vm.connectionLink, onToast = toast)
                        } else {
                            OnlineRoute(remember { OnlineModel({ null }, coroutines) }, vm.repository, null, { "" }, contentPadding = contentPadding, link = vm.connectionLink, onToast = toast)
                        }
                    }
                    composable(Tab.Album.name.lowercase()) {
                        AlbumRoute(
                            repository = vm.repository,
                            link = vm.connectionLink,
                            contentPadding = contentPadding,
                            viewing = viewing,
                            onOpen = { viewing = it.key },
                            onToast = toast,
                        )
                    }
                    composable(Tab.Me.name.lowercase()) {
                        MeRoute(
                            repository = vm.repository,
                            link = vm.connectionLink,
                            contentPadding = contentPadding,
                            onToast = toast,
                            onAwards = { nav.navigate(Tab.Awards.name.lowercase()) { launchSingleTop = true } },
                            onSettings = { nav.navigate(Tab.Settings.name.lowercase()) { launchSingleTop = true } },
                            onFiles = vm.files?.let { { browsing = true } },
                        )
                    }
                    composable(Tab.Awards.name.lowercase()) {
                        AwardsRoute(repository = vm.repository, link = vm.connectionLink, contentPadding = contentPadding)
                    }
                    composable(Tab.Remote.name.lowercase()) {
                        RemoteRoute(repository = vm.repository, link = vm.connectionLink, contentPadding = contentPadding, onWatch = { watching = true })
                    }
                    composable(Tab.Settings.name.lowercase()) {
                        SettingsRoute(
                            repository = vm.repository,
                            link = vm.connectionLink,
                            onRepair = { repairing = true },
                            onForget = vm::forget,
                            contentPadding = contentPadding,
                            updates = vm.updates,
                            onFiles = vm.files?.let { { browsing = true } },
                            onToast = toast,
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = !barHidden && viewing == null,
                modifier = Modifier.align(Alignment.BottomCenter),
                enter = slideInVertically(tween(260)) { it } + fadeIn(tween(200)),
                exit = slideOutVertically(tween(220)) { it } + fadeOut(tween(160)),
            ) {
                BottomBar(current.parent ?: current.tab, badges = mapOf(Tab.Album to newPhotos)) { tab ->
                    if (tab != current.tab) haptics.tick()
                    // Me while on Awards or Settings: back to Me, as the arrow does.
                    if (tab == current.parent) nav.popBackStack(tab.name.lowercase(), inclusive = false) else goTo(tab)
                }
            }

            val files = vm.files
            if (browsing && files != null) {
                FilesScreen(files, onClose = { browsing = false })
            }

            PhotoViewer(
                album = vm.repository.album,
                work = vm.repository.appScope,
                viewing = viewing,
                onPage = { key -> if (viewing != null) viewing = key },
                onClose = { viewing = null },
                onToast = toast,
            )

            SnackbarHost(
                snackbar,
                Modifier.align(Alignment.BottomCenter).padding(bottom = barSpace() + navInset + 8.dp, start = 16.dp, end = 16.dp),
            ) { data ->
                Snackbar(data, shape = RoundedCornerShape(14.dp), containerColor = Cards.Panel2, contentColor = Cards.Ink)
            }

            if (watching) {
                WatchScreen(vm.connectionLink, onClose = { watching = false })
            }

            RepairOverlay(
                open = repairing,
                link = link,
                onClose = { repairing = false },
                onPaired = vm::pair,
            )
        }
    }
    }
}

/**
 * Pairing again, over the tabs. It closes itself once the link is [LinkState.Online]: the flag is
 * saved across process death, and coming back to a working link must not show the pairing screen.
 */
@Composable
internal fun RepairOverlay(
    open: Boolean,
    link: LinkState,
    onClose: () -> Unit,
    onPaired: (PairedSwitch) -> Unit,
    canScan: Boolean = rememberCanScan(),
) {
    val online = link is LinkState.Online
    LaunchedEffect(open, online) { if (open && online) onClose() }
    AnimatedVisibility(
        visible = open,
        enter = slideInVertically(tween(320)) { it / 6 } + fadeIn(tween(240)),
        exit = slideOutVertically(tween(240)) { it / 6 } + fadeOut(tween(200)),
    ) {
        BackHandler { onClose() }
        PairingScreen(
            onPaired = {
                onClose()
                onPaired(it)
            },
            canScan = canScan,
            onClose = onClose,
        )
    }
}

/** The header's side padding. */
private val HeaderStart = 20.dp
private val HeaderEnd = 18.dp

/**
 * Title and status pill. They share a row (the pill takes at most about half the space inside the
 * padding) when the header is at least [HeaderRowMin] wide, measured outside its side padding, so
 * every phone of 360 dp and up gets one row, and the pill's text fits that half in two lines.
 * Otherwise (a narrower screen, or a long text such as the WrongKey one) the pill sits under the
 * title, so its text is never cut off and the title keeps its room.
 */
@Composable
internal fun Header(title: String, link: LinkState, onRepair: () -> Unit, usb: String? = null, onBack: (() -> Unit)? = null) {
    BoxWithConstraints(Modifier.fillMaxWidth().statusBarsPadding()) {
        val pillMax = (maxWidth - HeaderStart - HeaderEnd) * 0.55f
        val measurer = rememberTextMeasurer()
        val style = pillTextStyle()
        val text = pillText(link, usb)
        val textMaxPx = with(LocalDensity.current) { (pillMax - PillChrome).roundToPx() }.coerceAtLeast(0)
        val fitsBeside = remember(text, style, textMaxPx) {
            !measurer.measure(
                text,
                style,
                maxLines = PILL_MAX_LINES,
                constraints = Constraints(maxWidth = textMaxPx),
            ).hasVisualOverflow
        }
        val stacked = maxWidth < HeaderRowMin || !fitsBeside
        val pill: @Composable (Modifier) -> Unit = { modifier ->
            StatusPill(link, modifier, usb = usb, onClick = if (link == LinkState.WrongKey) onRepair else null)
        }
        val padded = Modifier.fillMaxWidth().padding(start = HeaderStart, end = HeaderEnd, top = 6.dp, bottom = 6.dp)
        if (stacked) {
            Column(padded, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HeaderTitle(title, Modifier.fillMaxWidth(), onBack)
                pill(Modifier)
            }
        } else {
            Row(
                padded.heightIn(min = 52.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HeaderTitle(title, Modifier.weight(1f), onBack)
                pill(Modifier.widthIn(max = pillMax))
            }
        }
    }
}

/** The narrowest header (side padding included) that puts the title and the pill in one row. */
internal val HeaderRowMin = 342.dp

@Composable
private fun HeaderTitle(title: String, modifier: Modifier, onBack: (() -> Unit)? = null) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            IconButton(onClick = onBack, modifier = Modifier.padding(end = 4.dp).size(40.dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Cards.Ink)
            }
        }
        HeaderText(title, Modifier.weight(1f))
    }
}

@Composable
private fun HeaderText(title: String, modifier: Modifier) {
    AnimatedContent(
        targetState = title,
        modifier = modifier,
        transitionSpec = {
            (fadeIn(tween(200, delayMillis = 60)) + slideInVertically(tween(240)) { it / 3 }) togetherWith fadeOut(tween(100))
        },
        label = "title",
    ) { Text(it, style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** Room Paper's floating dock leaves under itself. */
private val DockGap = 10.dp

/** What the bottom bar takes from the page's bottom, above the system's navigation bar. */
internal fun barSpace(): Dp = if (Cards.Dark) BarHeight else BarHeight + DockGap

@Composable
internal fun BottomBar(current: Tab, badges: Map<Tab, Int> = emptyMap(), onSelect: (Tab) -> Unit) {
    if (Cards.Dark) {
        // Halo: a full-width bar in the night blue.
        NavigationBar(containerColor = Cards.Bar, tonalElevation = 0.dp) { BarItems(current, badges, onSelect) }
    } else {
        // Paper: a floating ink dock with a paper-coloured pill on the tab in use.
        Box(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 14.dp, end = 14.dp, bottom = DockGap),
        ) {
            NavigationBar(
                modifier = Modifier.clip(RoundedCornerShape(22.dp)),
                containerColor = Cards.Bar,
                tonalElevation = 0.dp,
                windowInsets = WindowInsets(0, 0, 0, 0),
            ) { BarItems(current, badges, onSelect) }
        }
    }
}

@Composable
private fun RowScope.BarItems(current: Tab, badges: Map<Tab, Int>, onSelect: (Tab) -> Unit) {
    val dark = Cards.Dark
    for (spec in BarTabs) {
        val selected = spec.tab == current
        val count = badges[spec.tab] ?: 0
        NavigationBarItem(
            selected = selected,
            onClick = { onSelect(spec.tab) },
            icon = {
                // The page's red count on Album: new photos since it was last open.
                BadgedBox(
                    badge = {
                        if (count > 0) {
                            Badge(
                                containerColor = Cards.Red,
                                contentColor = Cards.OnRed,
                                modifier = Modifier.testTag(tabBadgeTag(spec.tab)),
                            ) { Text(if (count > 99) "99+" else count.toString()) }
                        }
                    },
                ) { Icon(if (selected) spec.selectedIcon else spec.icon, contentDescription = null) }
            },
            label = { Text(spec.label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
            alwaysShowLabel = true,
            colors = if (dark) {
                NavigationBarItemDefaults.colors(
                    selectedIconColor = Cards.OnPill,
                    selectedTextColor = Cards.Ink,
                    indicatorColor = Cards.Pill,
                    unselectedIconColor = Cards.Muted,
                    unselectedTextColor = Cards.Muted,
                )
            } else {
                // On the ink dock: the pill is paper with an ink icon; labels are paper.
                NavigationBarItemDefaults.colors(
                    selectedIconColor = Cards.Ink,
                    selectedTextColor = Cards.OnPill,
                    indicatorColor = Cards.Night,
                    unselectedIconColor = Cards.OnPill.copy(alpha = 0.62f),
                    unselectedTextColor = Cards.OnPill.copy(alpha = 0.62f),
                )
            },
        )
    }
}
