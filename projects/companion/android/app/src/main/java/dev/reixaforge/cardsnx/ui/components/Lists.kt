package dev.reixaforge.cardsnx.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import dev.reixaforge.cardsnx.connection.LinkState
import dev.reixaforge.cardsnx.data.Face
import dev.reixaforge.cardsnx.ui.theme.Cards
import kotlinx.coroutines.delay

/** How long, once online, missing data is shown as "on its way" before it counts as missing. */
const val ARRIVING_MS = 4_000L

/** True while data may still be on its way: connecting, or for a moment after coming online. */
@Composable
fun rememberArriving(linkState: LinkState): Boolean {
    val online = linkState is LinkState.Online
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(online) {
        settled = false
        if (online) {
            delay(ARRIVING_MS)
            settled = true
        }
    }
    return linkState == LinkState.Connecting || (online && !settled)
}

/** The app's image loader for local pictures (the icon loader when there is one, so they share a memory cache). */
@Composable
fun rememberImageLoader(): ImageLoader {
    val source = LocalIconSource.current
    val context = LocalContext.current
    return source?.loader ?: remember(context) { SingletonImageLoader.get(context) }
}

/** The corners of one row in a rounded group: only the first and last round off. */
fun groupShape(first: Boolean, last: Boolean) = RoundedCornerShape(
    topStart = if (first) 20.dp else 0.dp,
    topEnd = if (first) 20.dp else 0.dp,
    bottomStart = if (last) 20.dp else 0.dp,
    bottomEnd = if (last) 20.dp else 0.dp,
)

/**
 * One row of a grouped list (the page's `.list .item`): panel background, a hairline between rows
 * starting at [dividerStart]. The shape is drawn, not clipped (hit testing stays a plain rectangle).
 */
@Composable
fun GroupRow(
    first: Boolean,
    last: Boolean,
    modifier: Modifier = Modifier,
    dividerStart: Dp = 68.dp,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .background(Cards.Panel, groupShape(first, last))
            .drawBehind {
                if (!first) drawLine(Cards.Line, Offset(dividerStart.toPx(), 0f), Offset(size.width, 0f), 1.dp.toPx())
            }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** A grouped row's placeholder: a [leading] block and two text lines. */
@Composable
fun GroupRowSkeleton(first: Boolean, last: Boolean, leadingShape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(12.dp)) {
    GroupRow(first, last) {
        Skeleton(Modifier.size(42.dp), leadingShape)
        Column(Modifier.weight(1f)) {
            Skeleton(Modifier.fillMaxWidth(0.5f).height(14.dp), RoundedCornerShape(6.dp))
            Skeleton(Modifier.padding(top = 6.dp).fillMaxWidth(0.3f).height(11.dp), RoundedCornerShape(5.dp))
        }
    }
}

/** A number with its label (the page's `.stat`); a skeleton while [loading], "–" when unknown. */
@Composable
fun StatTile(label: String, value: String?, loading: Boolean, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier
            .background(Cards.Panel, shape)
            .border(1.dp, Cards.Line, shape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), color = Cards.Muted)
        Box(Modifier.height(36.dp), contentAlignment = Alignment.CenterStart) {
            if (loading) {
                Skeleton(Modifier.width(64.dp).height(24.dp), RoundedCornerShape(8.dp))
            } else {
                AnimatedContent(
                    value ?: "–",
                    transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) },
                    label = "stat",
                ) { Text(it, style = MaterialTheme.typography.headlineMedium.copy(fontSize = 26.sp)) }
            }
        }
    }
}

/**
 * A round profile picture: the initial at once, the picture fading in over it. [Face.version] is in
 * the request's cache key, so a picture sent again shows; the old one stays up until it has loaded.
 */
@Composable
fun FaceImage(face: Face?, name: String, modifier: Modifier = Modifier, letterSize: TextUnit = 17.sp) {
    Box(
        modifier
            .clip(CircleShape)
            .background(Cards.Panel2)
            .border(1.dp, Cards.Line, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        var loaded by remember(face?.file) { mutableStateOf(false) }
        var shown by remember(face?.file) { mutableStateOf<MemoryCache.Key?>(null) }
        val alpha by animateFloatAsState(if (loaded) 1f else 0f, tween(220), label = "face")
        if (alpha < 1f) {
            Text(
                name.trim().take(1).uppercase(),
                style = MaterialTheme.typography.titleMedium.copy(fontSize = letterSize, fontWeight = FontWeight.ExtraBold),
                color = Cards.Muted,
            )
        }
        if (face != null) {
            val context = LocalContext.current
            val request = remember(face.file, face.version) {
                ImageRequest.Builder(context)
                    .data(face.file)
                    .memoryCacheKeyExtra("version", face.version.toString())
                    .placeholderMemoryCacheKey(shown)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = null,
                imageLoader = rememberImageLoader(),
                modifier = Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha },
                contentScale = ContentScale.Crop,
                onState = {
                    if (it is AsyncImagePainter.State.Success) {
                        loaded = true
                        shown = it.result.memoryCacheKey
                    }
                },
            )
        }
    }
}

/** A muted line of text, for empty states and notes. */
@Composable
fun MutedText(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp), color = Cards.Muted, modifier = modifier.padding(horizontal = 2.dp))
}
