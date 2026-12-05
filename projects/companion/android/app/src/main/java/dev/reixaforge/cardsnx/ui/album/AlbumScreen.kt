package dev.reixaforge.cardsnx.ui.album

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.size.Size
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.connection.SwitchLink
import dev.reixaforge.cardsnx.data.Photo
import dev.reixaforge.cardsnx.data.SwitchRepository
import dev.reixaforge.cardsnx.ui.components.MutedText
import dev.reixaforge.cardsnx.ui.components.Panel
import dev.reixaforge.cardsnx.ui.components.Segmented
import dev.reixaforge.cardsnx.ui.components.halo
import dev.reixaforge.cardsnx.ui.components.SectionTitle
import dev.reixaforge.cardsnx.ui.components.Skeleton
import dev.reixaforge.cardsnx.ui.components.pressScale
import dev.reixaforge.cardsnx.ui.components.rememberArriving
import dev.reixaforge.cardsnx.ui.components.rememberHaptics
import dev.reixaforge.cardsnx.ui.components.rememberImageLoader
import dev.reixaforge.cardsnx.ui.shotWhen
import dev.reixaforge.cardsnx.ui.theme.Cards
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.delay

object AlbumTags {
    const val GRID = "albumGrid"
    const val TILE = "albumTile"
    const val LOAD_OLDER = "albumLoadOlder"
    const val AT_CAP = "albumAtCap"
    const val SAVE_NEW = "albumSaveNew"
    const val NEW_DOT = "albumNewDot"
    const val FRESH = "albumFresh"
    const val KIND = "albumKind-"
    const val VIEWER = "photoViewer"
    const val SAVE = "viewerSave"
    const val SHARE = "viewerShare"
    const val DELETE = "viewerDelete"
    const val DELETE_CONFIRM = "viewerDeleteConfirm"
    fun page(key: String) = "photoPage-$key"
}

/** The shared-element key of a photo (grid tile ↔ viewer). */
internal fun photoKey(key: String) = "photo-$key"

/** The scope the album grid and the photo viewer share their pictures in (the app shell's); null: no flight. */
@OptIn(ExperimentalSharedTransitionApi::class)
val LocalPhotoTransition = compositionLocalOf<SharedTransitionScope?> { null }

/** Items before the first photo in the grid: the title and the note. */
private const val HEADER_ITEMS = 2

/** Album's filter: everything, screenshots only, or videos only. */
enum class AlbumKind(val label: String) { All("All"), Screenshots("Screenshots"), Videos("Videos") }

/** How long "Load older" shows placeholders when nothing older comes. */
private const val OLDER_WAIT_MS = 8_000L

private val TileShape = RoundedCornerShape(10.dp)

/** Album bound to the repository: the photos on this phone at once, new ones as they come. */
@Composable
fun AlbumRoute(
    repository: SwitchRepository,
    link: SwitchLink,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    viewing: String? = null,
    onOpen: (Photo) -> Unit = {},
    onToast: (String) -> Unit = {},
) {
    val album = repository.album
    val linkState by link.state.collectAsStateWithLifecycle()
    val photos by album.photos.collectAsStateWithLifecycle()
    val fresh by album.fresh.collectAsStateWithLifecycle()
    val saver = rememberPhotoSaver(album, repository.appScope, onToast)
    AlbumScreen(
        linkState,
        photos,
        album.max,
        repository::loadOlderPhotos,
        modifier,
        contentPadding,
        viewing,
        onOpen = { p ->
            album.markSeen(p.key)
            onOpen(p)
        },
        fresh = fresh,
        saving = saver.busy,
        // As the page: the newest unsaved ones, up to 20 at a time.
        onSaveNew = { saver.save(photos.filter { !it.saved }.take(SAVE_NEW_MAX)) },
    )
    saver.BlockedDialog()
}

/**
 * The photos kept on this phone, newest first, three to a row; a video shows its picture with a play
 * badge. "Load older" asks the Switch for the ones before the oldest held; at [max] (all this phone
 * keeps) older ones would be dropped at once, so it gives way to a note. [viewing] is the photo open
 * in the viewer: its tile hides while the picture is over there.
 */
@Composable
fun AlbumScreen(
    linkState: LinkState,
    photos: List<Photo>,
    max: Int,
    onLoadOlder: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    viewing: String? = null,
    onOpen: (Photo) -> Unit = {},
    fresh: Set<String> = emptySet(),
    saving: Boolean = false,
    onSaveNew: () -> Unit = {},
) {
    val haptics = rememberHaptics()
    var kind by rememberSaveable { mutableStateOf(AlbumKind.All) }
    val all = photos
    @Suppress("NAME_SHADOWING")
    val photos = remember(all, kind) {
        when (kind) {
            AlbumKind.All -> all
            AlbumKind.Screenshots -> all.filter { !it.video }
            AlbumKind.Videos -> all.filter { it.video }
        }
    }
    val freshCount = remember(all, fresh) { all.count { it.key in fresh } }
    val unsaved = all.any { !it.saved }
    val online = linkState is LinkState.Online
    val arriving = rememberArriving(linkState)
    val grid = rememberLazyGridState()
    val atCap = all.size >= max

    // After "Load older": placeholders where the older photos land, until one has come (or a while passed).
    var askedAt by remember { mutableStateOf<Int?>(null) }
    val waiting = askedAt != null && askedAt == all.size
    LaunchedEffect(askedAt) {
        if (askedAt != null) {
            delay(OLDER_WAIT_MS)
            askedAt = null
        }
    }

    // The photo open in the viewer stays in sight behind it, so closing flies back to its tile.
    LaunchedEffect(viewing) {
        val i = photos.indexOfFirst { it.key == viewing }
        if (i < 0) return@LaunchedEffect
        val item = HEADER_ITEMS + i
        val info = grid.layoutInfo
        val inSight = info.visibleItemsInfo.any {
            it.index == item && it.offset.y >= info.viewportStartOffset && it.offset.y + it.size.height <= info.viewportEndOffset
        }
        if (!inSight) grid.scrollToItem(item)
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(108.dp),
        state = grid,
        modifier = modifier.fillMaxSize().testTag(AlbumTags.GRID),
        contentPadding = PaddingValues(
            start = 18.dp,
            end = 18.dp,
            top = contentPadding.calculateTopPadding() + 4.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        wide("title") {
            Column {
            // New ones since the album was last open, in the Halo ring.
            AnimatedVisibility(freshCount > 0, enter = fadeIn(tween(160)), exit = fadeOut(tween(140))) {
                Panel(Modifier.fillMaxWidth().padding(bottom = 6.dp).halo(Cards.CardShape).testTag(AlbumTags.FRESH), padding = 14) {
                    Text(
                        if (freshCount == 1) "1 new from your Switch" else "$freshCount new from your Switch",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text("Marked with a dot until you open them.", style = MaterialTheme.typography.bodySmall, color = Cards.Muted)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(
                    "Screenshots and videos",
                    count = if (all.isEmpty()) "" else all.size.toString(),
                    modifier = Modifier.weight(1f).padding(top = 0.dp),
                )
                AnimatedVisibility(unsaved, enter = fadeIn(tween(160)), exit = fadeOut(tween(140))) {
                    SaveNew(enabled = !saving) {
                        haptics.tick()
                        onSaveNew()
                    }
                }
            }
            }
        }
        wide("note") {
            Column {
            if (all.isNotEmpty()) {
                Segmented(
                    AlbumKind.entries,
                    kind,
                    label = { it.label },
                    modifier = Modifier.padding(bottom = 10.dp),
                    tag = { AlbumTags.KIND + it.name.lowercase() },
                ) {
                    if (it != kind) haptics.tick()
                    kind = it
                }
            }
            Text(
                "New ones come here by themselves while your Switch is online, and stay on this phone. A video comes as its picture: it plays on your Switch.",
                style = MaterialTheme.typography.bodySmall,
                color = Cards.Muted,
                modifier = Modifier.padding(start = 2.dp, end = 2.dp, bottom = 14.dp),
            )
            }
        }
        when {
            all.isNotEmpty() && photos.isEmpty() -> wide("noneOfKind") {
                MutedText(if (kind == AlbumKind.Videos) "No videos yet." else "No screenshots yet.")
            }
            photos.isNotEmpty() -> {
                items(photos, key = { it.key }, contentType = { "photo" }) { p ->
                    PhotoTile(p, hidden = p.key == viewing, isNew = p.key in fresh, modifier = Modifier.animateItem()) {
                        haptics.tick()
                        onOpen(p)
                    }
                }
                if (waiting) items(3, key = { "older-$it" }, contentType = { "photo" }) { PhotoSkeleton() }
                wide("older") {
                    if (atCap) {
                        MutedText(
                            "This phone keeps your newest $max. Older ones stay on your Switch.",
                            Modifier.fillMaxWidth().padding(top = 18.dp).testTag(AlbumTags.AT_CAP),
                        )
                    } else {
                        LoadOlder(enabled = online && !waiting) {
                            haptics.tick()
                            askedAt = all.size
                            onLoadOlder()
                        }
                    }
                }
            }
            arriving -> items(12, key = { "skeleton-$it" }, contentType = { "photo" }) { PhotoSkeleton() }
            else -> wide("empty") { EmptyAlbum() }
        }
    }
}

/** A full-width item of the grid. */
private fun LazyGridScope.wide(key: String, content: @Composable LazyGridItemScope.() -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }, content = content)

/** What a photo is, for screen readers and the viewer: kind, game, when. */
internal fun describe(p: Photo): String =
    listOf(if (p.video) "Video" else "Screenshot", p.game, shotWhen(p.key)).filter { it.isNotEmpty() }.joinToString(", ")

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun PhotoTile(photo: Photo, hidden: Boolean, isNew: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val label = describe(photo)
    Box(
        modifier
            .testTag(AlbumTags.TILE)
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .pressScale(source, 0.95f)
            .clip(TileShape)
            .background(Cards.Panel2)
            .clickable(source, ripple(), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
    ) {
        val shared = LocalPhotoTransition.current
        AnimatedVisibility(!hidden, Modifier.fillMaxSize(), enter = fadeIn(tween(150, delayMillis = 120)), exit = fadeOut(tween(90))) {
            val fly = if (shared != null) {
                with(shared) { Modifier.sharedElement(rememberSharedContentState(photoKey(photo.key)), this@AnimatedVisibility) }
            } else {
                Modifier
            }
            PhotoImage(photo, fly.fillMaxSize(), full = false)
        }
        if (photo.video) VideoBadge(Modifier.align(Alignment.Center))
        // The page's dot on a photo that came while the app ran, until it is seen or saved.
        AnimatedVisibility(isNew && !hidden, Modifier.align(Alignment.TopEnd), enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier
                    .padding(6.dp)
                    .size(8.dp)
                    .background(Cards.Teal, CircleShape)
                    .testTag(AlbumTags.NEW_DOT),
            )
        }
    }
}

@Composable
private fun SaveNew(enabled: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Row(
        Modifier
            .padding(start = 8.dp, top = 8.dp)
            .testTag(AlbumTags.SAVE_NEW)
            .pressScale(source)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(CircleShape)
            .background(Cards.Teal.copy(alpha = 0.12f))
            .clickable(source, ripple(), enabled = enabled, role = Role.Button, onClickLabel = "Save new photos to the gallery", onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(Icons.Rounded.Download, contentDescription = null, tint = Cards.Teal, modifier = Modifier.size(16.dp))
        Text("Save new", style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp), color = Cards.Teal)
    }
}

@Composable
private fun PhotoSkeleton() {
    Skeleton(Modifier.fillMaxWidth().aspectRatio(16f / 9f), TileShape)
}

@Composable
private fun VideoBadge(modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(30.dp)
            .background(Color(0x8C000000), CircleShape)
            .border(1.dp, Color(0x33FFFFFF), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun LoadOlder(enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(top = 18.dp), contentAlignment = Alignment.Center) {
        val source = remember { MutableInteractionSource() }
        Row(
            Modifier
                .testTag(AlbumTags.LOAD_OLDER)
                .pressScale(source)
                .alpha(if (enabled) 1f else 0.45f)
                .clip(CircleShape)
                .border(1.dp, Color(0x2EFFFFFF), CircleShape)
                .clickable(source, ripple(), enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = 22.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Rounded.History, contentDescription = null, tint = Cards.Muted, modifier = Modifier.size(18.dp))
            Text("Load older", style = MaterialTheme.typography.labelLarge, color = Cards.Ink)
        }
    }
}

@Composable
private fun EmptyAlbum() {
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(56.dp).background(Cards.Panel2, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, tint = Cards.Teal, modifier = Modifier.size(28.dp))
            }
            Text(
                "No screenshots yet. Take one on your Switch and it shows up here.",
                style = MaterialTheme.typography.bodyMedium,
                color = Cards.Muted,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 14.dp, start = 8.dp, end = 8.dp),
            )
        }
    }
}

/** The grid's memory-cache keys by photo key: the viewer shows the thumbnail while the full picture loads. */
internal object Thumbs {
    private val keys = ConcurrentHashMap<String, MemoryCache.Key>()
    fun put(photo: String, key: MemoryCache.Key?) {
        if (key != null) keys[photo] = key
    }
    fun get(photo: String): MemoryCache.Key? = keys[photo]
}

/**
 * A photo from its file: tile-sized in the grid, [full] size (and fitted) in the viewer, where it
 * starts from the grid's thumbnail. It fades in once loaded; the box never changes size.
 */
@Composable
internal fun PhotoImage(photo: Photo, modifier: Modifier, full: Boolean) {
    val context = LocalContext.current
    val placeholder = if (full) Thumbs.get(photo.key) else null
    var loaded by remember(photo.key) { mutableStateOf(placeholder != null) }
    val alpha by animateFloatAsState(if (loaded) 1f else 0f, tween(180), label = "photo")
    // Full size, but never more than about twice the screen (zoom needs the detail, memory doesn't).
    val config = LocalConfiguration.current
    val density = LocalDensity.current.density
    val cap = (maxOf(config.screenWidthDp, config.screenHeightDp) * density * 2).toInt().coerceAtLeast(1)
    val request = remember(photo.file, full, cap) {
        ImageRequest.Builder(context)
            .data(photo.file)
            .apply {
                if (full) {
                    size(Size(cap, cap))
                    precision(Precision.INEXACT)
                    placeholderMemoryCacheKey(placeholder)
                } else {
                    listener(onSuccess = { _, result -> Thumbs.put(photo.key, result.memoryCacheKey) })
                }
            }
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        imageLoader = rememberImageLoader(),
        modifier = modifier.graphicsLayer { this.alpha = alpha },
        contentScale = if (full) ContentScale.Fit else ContentScale.Crop,
        onState = { if (it is AsyncImagePainter.State.Success) loaded = true },
    )
}
