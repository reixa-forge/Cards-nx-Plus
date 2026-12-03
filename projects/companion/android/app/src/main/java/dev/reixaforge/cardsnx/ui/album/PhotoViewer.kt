package dev.reixaforge.cardsnx.ui.album

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.reixaforge.cardsnx.data.AlbumStore
import dev.reixaforge.cardsnx.data.Photo
import dev.reixaforge.cardsnx.ui.components.pressScale
import dev.reixaforge.cardsnx.ui.components.rememberHaptics
import dev.reixaforge.cardsnx.ui.shotWhen
import dev.reixaforge.cardsnx.ui.theme.Cards
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_ZOOM = 4f
private const val DOUBLE_TAP_ZOOM = 2.5f

/** The page's confirm before deleting a photo. */
const val DELETE_TEXT = "Delete it from this phone? (It stays on your Switch.)"

/** For tests: the zoom of a photo page, and how far the viewer is dragged towards closing. */
internal val PhotoScale = SemanticsPropertyKey<Float>("PhotoScale")
internal var SemanticsPropertyReceiver.photoScale by PhotoScale
internal val ViewerDrag = SemanticsPropertyKey<Float>("ViewerDrag")
internal var SemanticsPropertyReceiver.viewerDrag by ViewerDrag

/** The viewer's caption, as the page writes it: a video says it plays on the Switch, then the game. */
internal fun viewerTitle(p: Photo): String =
    ((if (p.video) "Video (plays on your Switch) · " else "") + p.game.ifEmpty { if (p.video) "" else "Screenshot" }).removeSuffix(" · ")

/**
 * The photo viewer, over the whole app: the picture flies in from its tile, then swipe between
 * photos, pinch or double-tap to zoom, tap to hide the bars, drag down (or back) to close. Save puts
 * it in the phone's gallery (Pictures/CardsNX), Share hands it to another app, Delete removes it from
 * this phone (a save under way finishes in [work], the app's scope, even if the viewer closes). [onPage] follows the photo on screen, so the grid can keep its tile in sight; a photo
 * shown counts as seen.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun SharedTransitionScope.PhotoViewer(
    album: AlbumStore,
    work: CoroutineScope,
    viewing: String?,
    onPage: (String) -> Unit,
    onClose: () -> Unit,
    onToast: (String) -> Unit,
) {
    val photos by album.photos.collectAsStateWithLifecycle()
    // The photo (and the list it was in) stay on screen while the viewer leaves, also after a delete.
    var last by remember { mutableStateOf(viewing) }
    var shown by remember { mutableStateOf(photos) }
    if (viewing != null) {
        last = viewing
        shown = photos
    }
    AnimatedVisibility(
        visible = viewing != null && photos.isNotEmpty(),
        enter = fadeIn(tween(220)),
        exit = fadeOut(tween(220, delayMillis = 40)),
    ) {
        ViewerBody(album, work, shown, last, this, onPage, onClose, onToast)
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun SharedTransitionScope.ViewerBody(
    album: AlbumStore,
    work: CoroutineScope,
    photos: List<Photo>,
    startKey: String?,
    visibility: AnimatedVisibilityScope,
    onPage: (String) -> Unit,
    onClose: () -> Unit,
    onToast: (String) -> Unit,
) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val saver = rememberPhotoSaver(album, work, onToast)

    val start = remember { photos.indexOfFirst { it.key == startKey }.coerceAtLeast(0) }
    val pager = rememberPagerState(initialPage = start) { photos.size }
    val photosNow by rememberUpdatedState(photos)
    val onPageNow by rememberUpdatedState(onPage)
    LaunchedEffect(pager) {
        snapshotFlow { pager.currentPage }.collect { i ->
            photosNow.getOrNull(i)?.let {
                album.markSeen(it.key)
                onPageNow(it.key)
            }
        }
    }
    val current = photos.getOrNull(pager.currentPage)

    var chrome by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var confirmDelete by rememberSaveable { mutableStateOf<String?>(null) }
    val dismissPx = with(density) { 110.dp.toPx() }
    val fadePx = with(density) { 520.dp.toPx() }

    BackHandler { onClose() }

    val drag = dragY
    Box(
        Modifier
            .fillMaxSize()
            .testTag(AlbumTags.VIEWER)
            .semantics { viewerDrag = drag },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = (1f - abs(dragY) / fadePx).coerceIn(0f, 1f) }
                .background(Color.Black),
        )
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize(),
            key = { photos.getOrNull(it)?.key ?: it },
            userScrollEnabled = !zoomed,
            pageSpacing = 16.dp,
            beyondViewportPageCount = 1,
        ) { i ->
            val p = photos.getOrNull(i) ?: return@HorizontalPager
            val isCurrent = i == pager.currentPage
            ZoomablePage(
                photo = p,
                isCurrent = isCurrent,
                // Only the photo on screen flies back to its tile.
                fly = if (isCurrent) Modifier.sharedElement(rememberSharedContentState(photoKey(p.key)), visibility) else Modifier,
                dragY = if (isCurrent) dragY else 0f,
                onDragBy = { dragY += it },
                onDragEnd = { v ->
                    if (abs(dragY) > dismissPx || abs(v) > 2500f) {
                        onClose()
                    } else {
                        animate(dragY, 0f, animationSpec = spring(stiffness = 600f)) { value, _ -> dragY = value }
                    }
                },
                onDragCancel = { animate(dragY, 0f, animationSpec = spring(stiffness = 600f)) { value, _ -> dragY = value } },
                onZoomed = { if (isCurrent) zoomed = it },
                onTap = { chrome = !chrome },
            )
        }

        val bars = chrome && dragY == 0f
        AnimatedVisibility(bars, Modifier.align(Alignment.TopCenter), enter = fadeIn(tween(160)), exit = fadeOut(tween(140))) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0xB3000000), Color.Transparent)))
                    .statusBarsPadding()
                    .padding(start = 6.dp, end = 16.dp, top = 6.dp, bottom = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White) }
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    if (current != null) {
                        Text(viewerTitle(current), style = MaterialTheme.typography.titleSmall, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val w = shotWhen(current.key)
                        if (w.isNotEmpty()) Text(w, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.7f))
                    }
                }
                if (photos.size > 1) {
                    Text("${pager.currentPage + 1} / ${photos.size}", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.7f))
                }
            }
        }
        AnimatedVisibility(bars, Modifier.align(Alignment.BottomCenter), enter = fadeIn(tween(160)), exit = fadeOut(tween(140))) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3000000))))
                    .navigationBarsPadding()
                    .padding(start = 18.dp, end = 18.dp, top = 24.dp, bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlassButton("Save", Icons.Rounded.Download, Modifier.weight(1f).testTag(AlbumTags.SAVE), enabled = !saver.busy) {
                    val p = current ?: return@GlassButton
                    haptics.tick()
                    saver.save(listOf(p))
                }
                GlassButton("Share", Icons.Rounded.Share, Modifier.weight(1f).testTag(AlbumTags.SHARE)) {
                    val p = current ?: return@GlassButton
                    haptics.tick()
                    scope.launch {
                        val uri = withContext(Dispatchers.IO) { runCatching { shareUri(context, p) }.getOrNull() }
                        if (uri == null || !startShare(context, uri)) onToast("No app on this phone can take it")
                    }
                }
                GlassButton(null, Icons.Rounded.DeleteOutline, Modifier.testTag(AlbumTags.DELETE), contentDescription = "Delete", tint = Cards.Red) {
                    val p = current ?: return@GlassButton
                    haptics.tick()
                    confirmDelete = p.key
                }
            }
        }
    }

    confirmDelete?.let { key ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = Cards.Panel2,
            shape = Cards.CardShape,
            text = { Text(DELETE_TEXT, style = MaterialTheme.typography.bodyLarge, color = Cards.Ink) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = null
                        haptics.confirm()
                        // As the page: gone from this phone, and the viewer closes.
                        onClose()
                        album.remove(key)
                    },
                    modifier = Modifier.testTag(AlbumTags.DELETE_CONFIRM),
                ) { Text("Delete", color = Cards.Red, style = MaterialTheme.typography.labelLarge) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text("Cancel", color = Cards.Muted, style = MaterialTheme.typography.labelLarge) }
            },
        )
    }
    saver.BlockedDialog()
}

/**
 * One photo: fitted, centred, zoomable from 1× to [MAX_ZOOM]×. One gesture handler decides what a
 * touch is: two fingers pinch (the point under them stays put) and pan, also when the first finger
 * had already started dragging, which then springs back; while zoomed one finger pans; otherwise a
 * vertical drag goes to [onDragBy] (to close) and a sideways one is left to the pager.
 */
@Composable
private fun ZoomablePage(
    photo: Photo,
    isCurrent: Boolean,
    fly: Modifier,
    dragY: Float,
    onDragBy: (Float) -> Unit,
    onDragEnd: suspend (Float) -> Unit,
    onDragCancel: suspend () -> Unit,
    onZoomed: (Boolean) -> Unit,
    onTap: () -> Unit,
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var area by remember { mutableStateOf(IntSize.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val scope = rememberCoroutineScope()
    val onDragByNow by rememberUpdatedState(onDragBy)
    val onDragEndNow by rememberUpdatedState(onDragEnd)
    val onDragCancelNow by rememberUpdatedState(onDragCancel)
    val onTapNow by rememberUpdatedState(onTap)

    // A photo swiped away comes back unzoomed.
    LaunchedEffect(isCurrent) {
        if (!isCurrent) {
            scale = 1f
            offset = Offset.Zero
        }
    }
    val isZoomed = scale > 1f
    LaunchedEffect(isZoomed, isCurrent) { if (isCurrent) onZoomed(isZoomed) }

    /** Keeps the zoomed picture covering the screen: no panning past its edges. */
    fun clamp(o: Offset, s: Float): Offset {
        val maxX = max(0f, (box.width * s - area.width) / 2f)
        val maxY = max(0f, (box.height * s - area.height) / 2f)
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }

    val shownScale = scale
    Box(
        Modifier
            .fillMaxSize()
            .testTag(AlbumTags.page(photo.key))
            .semantics { photoScale = shownScale }
            .onSizeChanged { area = it }
            .pointerInput(Unit) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val velocity = VelocityTracker().apply { addPointerInputChange(down) }
                    var pinching = false
                    var dragging = false
                    var sideways = false // left to the pager
                    var travel = Offset.Zero
                    do {
                        val event = awaitPointerEvent()
                        if (!pinching && event.changes.count { it.pressed } > 1) {
                            pinching = true
                            if (dragging) {
                                // The first finger of a pinch had started a close: it springs back.
                                dragging = false
                                scope.launch { onDragCancelNow() }
                            }
                        }
                        if (pinching || scale > 1f) {
                            // A finger coming or going moves the centroid: that event zooms nothing.
                            val fingersChanged = event.changes.any { it.pressed != it.previousPressed }
                            val centroid = event.calculateCentroid(useCurrent = true)
                            if (!fingersChanged && centroid != Offset.Unspecified) {
                                val old = scale
                                val s = (old * event.calculateZoom()).coerceIn(1f, MAX_ZOOM)
                                // The point under the fingers stays under them (c: from the centre).
                                val c = centroid - Offset(area.width / 2f, area.height / 2f)
                                offset = clamp((offset - c) * (s / old) + c + event.calculatePan(), s)
                                scale = s
                            }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (!sideways) {
                            val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.first()
                            velocity.addPointerInputChange(change)
                            if (dragging) {
                                onDragByNow(change.positionChange().y)
                                change.consume()
                            } else if (!change.isConsumed) {
                                travel += change.positionChange()
                                if (abs(travel.y) > slop && abs(travel.y) > abs(travel.x)) {
                                    dragging = true
                                    onDragByNow(travel.y - sign(travel.y) * slop)
                                    change.consume()
                                } else if (abs(travel.x) > slop) {
                                    sideways = true
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                    if (dragging) {
                        val v = velocity.calculateVelocity().y
                        scope.launch { onDragEndNow(v) }
                    }
                    if (scale < 1.05f) {
                        scale = 1f
                        offset = Offset.Zero
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTapNow() },
                    onDoubleTap = { at ->
                        val target = if (scale > 1f) 1f else DOUBLE_TAP_ZOOM
                        val c = at - Offset(area.width / 2f, area.height / 2f)
                        // Zooms in around the tapped point.
                        val to = if (target == 1f) Offset.Zero else clamp(-c * (target - 1f), target)
                        val fromScale = scale
                        val fromOffset = offset
                        scope.launch {
                            animate(0f, 1f, animationSpec = tween(260, easing = FastOutSlowInEasing)) { t, _ ->
                                scale = fromScale + (target - fromScale) * t
                                offset = lerp(fromOffset, to, t)
                            }
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .offset { IntOffset(0, dragY.roundToInt()) }
                .then(fly)
                .aspectRatio(16f / 9f)
                .onSizeChanged { box = it },
        ) {
            PhotoImage(
                photo,
                Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
                full = true,
            )
        }
    }
}

/** A translucent button over the photo; icon only when [text] is null. */
@Composable
private fun GlassButton(
    text: String?,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentDescription: String? = null,
    tint: Color = Color.White,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier
            .pressScale(source)
            .alpha(if (enabled) 1f else 0.5f)
            .clip(Cards.FieldShape)
            .background(Color(0x26FFFFFF))
            .border(1.dp, Color(0x24FFFFFF), Cards.FieldShape)
            .clickable(source, ripple(), enabled = enabled, role = Role.Button, onClick = onClick)
            .defaultMinSize(minWidth = 52.dp, minHeight = 52.dp)
            .padding(horizontal = if (text == null) 14.dp else 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(20.dp))
        if (text != null) Text(text, style = MaterialTheme.typography.labelLarge, color = Color.White)
    }
}
