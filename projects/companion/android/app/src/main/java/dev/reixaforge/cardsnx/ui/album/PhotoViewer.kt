package dev.reixaforge.cardsnx.ui.album

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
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
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.reixaforge.cardsnx.data.Photo
import dev.reixaforge.cardsnx.ui.components.pressScale
import dev.reixaforge.cardsnx.ui.components.rememberHaptics
import dev.reixaforge.cardsnx.ui.shotWhen
import dev.reixaforge.cardsnx.ui.theme.Cards
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_ZOOM = 4f
private const val DOUBLE_TAP_ZOOM = 2.5f

/** The viewer's caption, as the page writes it: a video says it plays on the Switch, then the game. */
internal fun viewerTitle(p: Photo): String =
    ((if (p.video) "Video (plays on your Switch) · " else "") + p.game.ifEmpty { if (p.video) "" else "Screenshot" }).removeSuffix(" · ")

/**
 * The photo viewer, over the whole app: the picture flies in from its tile, then swipe between
 * photos, pinch or double-tap to zoom, tap to hide the bars, drag down (or back) to close. Save puts
 * it in the phone's gallery (Pictures/CardsNX), Share hands it to another app. [onPage] follows the
 * photo on screen, so the grid can keep its tile in sight.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun SharedTransitionScope.PhotoViewer(
    photos: List<Photo>,
    viewing: String?,
    onPage: (String) -> Unit,
    onClose: () -> Unit,
    onToast: (String) -> Unit,
) {
    // The photo stays on screen while the viewer leaves.
    var last by remember { mutableStateOf(viewing) }
    if (viewing != null) last = viewing
    AnimatedVisibility(
        visible = viewing != null && photos.isNotEmpty(),
        enter = fadeIn(tween(220)),
        exit = fadeOut(tween(220, delayMillis = 40)),
    ) {
        ViewerBody(photos, last, this, onPage, onClose, onToast)
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun SharedTransitionScope.ViewerBody(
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

    val start = remember { photos.indexOfFirst { it.key == startKey }.coerceAtLeast(0) }
    val pager = rememberPagerState(initialPage = start) { photos.size }
    val photosNow by rememberUpdatedState(photos)
    val onPageNow by rememberUpdatedState(onPage)
    LaunchedEffect(pager) {
        snapshotFlow { pager.currentPage }.collect { i -> photosNow.getOrNull(i)?.let { onPageNow(it.key) } }
    }
    val current = photos.getOrNull(pager.currentPage)

    var chrome by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val dismissPx = with(density) { 110.dp.toPx() }
    val fadePx = with(density) { 520.dp.toPx() }

    BackHandler { onClose() }

    // Saving: Android 8–9 asks for storage first.
    var saving by remember { mutableStateOf(false) }
    var pendingSave by remember { mutableStateOf<Photo?>(null) }
    fun save(p: Photo) {
        if (saving) return
        saving = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { savePhoto(context, p) }
            saving = false
            when (result) {
                SaveResult.Saved -> {
                    haptics.confirm()
                    onToast("Saved to Pictures/$SAVE_FOLDER")
                }
                SaveResult.AlreadySaved -> {
                    haptics.tick()
                    onToast("Already in Pictures/$SAVE_FOLDER")
                }
                SaveResult.NeedsPermission -> {
                    haptics.reject()
                    onToast("Saving needs permission to store pictures")
                }
                SaveResult.Failed -> {
                    haptics.reject()
                    onToast("Couldn't save the picture")
                }
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val p = pendingSave
        pendingSave = null
        if (granted && p != null) {
            save(p)
        } else if (!granted) {
            haptics.reject()
            onToast("Saving needs permission to store pictures")
        }
    }

    Box(Modifier.fillMaxSize().testTag(AlbumTags.VIEWER)) {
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
                onDrag = { dragY = it },
                onDragEnd = { v ->
                    if (abs(dragY) > dismissPx || abs(v) > 2500f) {
                        onClose()
                    } else {
                        animate(dragY, 0f, animationSpec = spring(stiffness = 600f)) { value, _ -> dragY = value }
                    }
                },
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
                GlassButton("Save", Icons.Rounded.Download, Modifier.weight(1f), enabled = !saving) {
                    val p = current ?: return@GlassButton
                    if (saveNeedsPermission(context)) {
                        pendingSave = p
                        permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    } else {
                        save(p)
                    }
                }
                GlassButton("Share", Icons.Rounded.Share, Modifier.weight(1f)) {
                    val p = current ?: return@GlassButton
                    haptics.tick()
                    if (!sharePhoto(context, p)) onToast("No app on this phone can take it")
                }
            }
        }
    }
}

/**
 * One photo: fitted, centred, zoomable from 1× to [MAX_ZOOM]×. Pinching (or panning while zoomed)
 * takes the gesture; otherwise a sideways swipe goes to the pager and a vertical drag to [onDrag].
 */
@Composable
private fun ZoomablePage(
    photo: Photo,
    isCurrent: Boolean,
    fly: Modifier,
    dragY: Float,
    onDrag: (Float) -> Unit,
    onDragEnd: suspend (Float) -> Unit,
    onZoomed: (Boolean) -> Unit,
    onTap: () -> Unit,
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var area by remember { mutableStateOf(IntSize.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val scope = rememberCoroutineScope()
    val dragNow by rememberUpdatedState(dragY)
    val onDragNow by rememberUpdatedState(onDrag)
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

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { area = it }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        if (fingers > 1 || scale > 1f) {
                            val s = (scale * event.calculateZoom()).coerceIn(1f, MAX_ZOOM)
                            offset = clamp(offset + event.calculatePan(), s)
                            scale = s
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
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
                        val center = Offset(area.width / 2f, area.height / 2f)
                        // Zooms in around the tapped point.
                        val to = if (target == 1f) Offset.Zero else clamp((center - at) * (target - 1f), target)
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
            }
            .draggable(
                rememberDraggableState { d -> onDragNow(dragNow + d) },
                Orientation.Vertical,
                enabled = !isZoomed,
                onDragStopped = { v -> onDragEnd(v) },
            ),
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

/** A translucent button over the photo. */
@Composable
private fun GlassButton(text: String, icon: ImageVector, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier
            .pressScale(source)
            .alpha(if (enabled) 1f else 0.5f)
            .clip(Cards.FieldShape)
            .background(Color(0x26FFFFFF))
            .border(1.dp, Color(0x24FFFFFF), Cards.FieldShape)
            .clickable(source, ripple(), enabled = enabled, role = Role.Button, onClick = onClick)
            .defaultMinSize(minHeight = 52.dp)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, color = Color.White)
    }
}
