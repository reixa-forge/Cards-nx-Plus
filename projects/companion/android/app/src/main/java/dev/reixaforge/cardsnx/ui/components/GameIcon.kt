package dev.reixaforge.cardsnx.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.CachePolicy
import dev.reixaforge.cardsnx.data.IconLoader
import dev.reixaforge.cardsnx.ui.theme.Cards

/**
 * Where game icons come from: the app's icon [loader] and the paired Switch ([ip] may be the last
 * known one while offline; the caches are keyed by title id, so cached icons still show).
 */
class IconSource(val loader: ImageLoader, val ip: String?, val key: String)

/** Null (tests, previews): icons show the game's initial only. */
val LocalIconSource = compositionLocalOf<IconSource?> { null }

/**
 * A game's icon tile: the initial on panel-2 at once, the picture fading in over it once loaded,
 * so the tile never changes size.
 */
@Composable
fun GameIcon(
    tid: String?,
    name: String,
    modifier: Modifier = Modifier,
    shape: Shape = Cards.TileShape,
    letterSize: TextUnit = 28.sp,
) {
    val source = LocalIconSource.current
    val context = LocalContext.current
    Box(
        modifier
            .clip(shape)
            .background(Cards.Panel2)
            .border(1.dp, Cards.Line, shape),
        contentAlignment = Alignment.Center,
    ) {
        var loaded by remember(tid) { mutableStateOf(false) }
        val alpha by animateFloatAsState(if (loaded) 1f else 0f, tween(220), label = "icon")
        if (alpha < 1f) {
            Text(
                name.trim().take(1).uppercase(),
                style = MaterialTheme.typography.headlineMedium.copy(fontSize = letterSize, fontWeight = FontWeight.ExtraBold),
                color = Cards.Muted,
            )
        }
        if (source != null && tid != null) {
            val request = remember(source.ip, source.key, tid) {
                val ip = source.ip
                if (ip != null) {
                    IconLoader.request(context, ip, source.key, tid)
                } else {
                    // No address yet: only what the caches hold, never the network.
                    IconLoader.request(context, "0.0.0.0", source.key, tid).newBuilder()
                        .networkCachePolicy(CachePolicy.DISABLED)
                        .build()
                }
            }
            AsyncImage(
                model = request,
                contentDescription = null,
                imageLoader = source.loader,
                modifier = Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha },
                contentScale = ContentScale.Crop,
                onState = { loaded = it is AsyncImagePainter.State.Success },
            )
        }
    }
}
