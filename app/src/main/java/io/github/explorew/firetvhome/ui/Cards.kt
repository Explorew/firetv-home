package io.github.explorew.firetvhome.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import io.github.explorew.firetvhome.data.AppEntry

object CardSizes {
    val PosterWidth = 116.dp
    val PosterHeight = 174.dp
    val WideWidth = 228.dp
    val WideHeight = 128.dp
    val AppWidth = 160.dp
    val AppHeight = 90.dp
    val Corner = 12.dp
}

private val cardShape = RoundedCornerShape(CardSizes.Corner)

/**
 * The single focusable tile used everywhere. Focus is drawn by us (lift, white
 * outline, soft shadow, z-order above neighbours) so it looks identical in the
 * app and in the screenshot tests.
 */
@Composable
fun TvCard(
    onClick: () -> Unit,
    width: Dp,
    height: Dp,
    modifier: Modifier = Modifier,
    previewKey: String? = null,
    onLongClick: (() -> Unit)? = null,
    focusedScale: Float = 1.06f,
    containerColor: Color = Palette.Surface,
    focusedContainerColor: Color = containerColor,
    shape: Shape = cardShape,
    onFocused: () -> Unit = {},
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    var hasFocus by remember { mutableStateOf(false) }
    val focused = hasFocus || (previewKey != null && LocalPreviewFocus.current == previewKey)
    val scale by animateFloatAsState(if (focused) focusedScale else 1f, tween(130), label = "cardScale")
    Card(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier
            .zIndex(if (focused) 1f else 0f)
            .size(width, height)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(if (focused) 22.dp else 0.dp, shape, clip = false)
            .border(
                width = if (focused) 3.dp else 1.dp,
                color = if (focused) Palette.FocusBorder else Color.White.copy(alpha = 0.06f),
                shape = shape,
            )
            .onFocusChanged {
                val now = it.isFocused || it.hasFocus
                if (now && !hasFocus) onFocused()
                hasFocus = now
            },
        shape = CardDefaults.shape(shape),
        scale = CardDefaults.scale(scale = 1f, focusedScale = 1f, pressedScale = 0.97f),
        border = CardDefaults.border(border = Border.None, focusedBorder = Border.None, pressedBorder = Border.None),
        colors = CardDefaults.colors(
            containerColor = containerColor,
            focusedContainerColor = focusedContainerColor,
            pressedContainerColor = focusedContainerColor,
        ),
    ) {
        Box(Modifier.fillMaxSize()) { content(focused) }
    }
}

/** Remote image sized exactly to its slot, so decoding never exceeds what is drawn. */
@Composable
fun RemoteImage(
    url: String?,
    contentDescription: String?,
    width: Dp,
    height: Dp,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    alignment: Alignment = Alignment.Center,
) {
    if (url == null) return
    val preview: ImageBitmap? = LocalPreviewImages.current?.get(url)
    if (preview != null) {
        Image(preview, contentDescription, modifier, alignment = alignment, contentScale = contentScale)
        return
    }
    val context = LocalContext.current
    val density = LocalDensity.current
    val request = remember(url, width, height) {
        ImageRequest.Builder(context)
            .data(url)
            .size(with(density) { width.roundToPx() }, with(density) { height.roundToPx() })
            .crossfade(200)
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        contentScale = contentScale,
        alignment = alignment,
        filterQuality = FilterQuality.Low,
        modifier = modifier,
    )
}

/** Portrait poster; the title shows only when there is no artwork. */
@Composable
fun PosterCard(
    title: String,
    imageUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    favorite: Boolean = false,
    previewKey: String? = null,
    onFocused: () -> Unit = {},
) {
    TvCard(
        onClick = onClick,
        onLongClick = onLongClick,
        width = CardSizes.PosterWidth,
        height = CardSizes.PosterHeight,
        modifier = modifier,
        previewKey = previewKey,
        onFocused = onFocused,
    ) {
        ArtworkPlaceholder(title)
        RemoteImage(imageUrl, title, CardSizes.PosterWidth, CardSizes.PosterHeight, Modifier.fillMaxSize())
        if (favorite) FavoriteBadge(Modifier.align(Alignment.TopEnd))
    }
}

/** Landscape tile for "continue watching" / "next up": still, two-line label, progress. */
@Composable
fun WideCard(
    title: String,
    subtitle: String?,
    trailing: String?,
    imageUrl: String?,
    progress: Float?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    favorite: Boolean = false,
    previewKey: String? = null,
    onFocused: () -> Unit = {},
) {
    TvCard(
        onClick = onClick,
        onLongClick = onLongClick,
        width = CardSizes.WideWidth,
        height = CardSizes.WideHeight,
        modifier = modifier,
        previewKey = previewKey,
        onFocused = onFocused,
        focusedScale = 1.05f,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.linearGradient(listOf(Palette.SurfaceRaised, Palette.Surface))),
        )
        RemoteImage(imageUrl, title, CardSizes.WideWidth, CardSizes.WideHeight, Modifier.fillMaxSize())
        if (favorite) FavoriteBadge(Modifier.align(Alignment.TopEnd))
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
                .padding(start = 12.dp, end = 12.dp, top = 26.dp, bottom = if (progress != null) 13.dp else 10.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null || trailing != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = subtitle.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (trailing != null) {
                        Text(trailing, style = MaterialTheme.typography.labelSmall, color = Palette.Accent)
                    }
                }
            }
        }
        if (progress != null) {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.28f)),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(progress.coerceIn(0.02f, 1f))
                        .fillMaxHeight()
                        .background(Palette.Accent),
                )
            }
        }
    }
}

/** Small heart in a dark disc, top-right of a card. */
@Composable
fun FavoriteBadge(modifier: Modifier = Modifier) {
    Box(
        modifier
            .padding(7.dp)
            .size(24.dp)
            .clip(CircleShape)
            .background(Color(0xB3000000)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.Favorite, contentDescription = "已收藏", tint = Palette.Favorite, modifier = Modifier.size(14.dp))
    }
}

@Composable
private fun BoxScope.ArtworkPlaceholder(title: String) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Palette.SurfaceRaised, Palette.Surface))),
    )
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = Palette.TextMuted,
        textAlign = TextAlign.Center,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .align(Alignment.Center)
            .padding(12.dp),
    )
}

@Composable
fun AppCard(
    app: AppEntry,
    pinned: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit = {},
) {
    TvCard(
        onClick = onClick,
        onLongClick = onLongClick,
        width = CardSizes.AppWidth,
        height = CardSizes.AppHeight,
        modifier = modifier,
        previewKey = "app:${app.packageName}",
        onFocused = onFocused,
        focusedScale = 1.07f,
    ) {
        val banner = app.banner
        val icon = app.icon
        if (banner != null) {
            Image(banner, app.label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.linearGradient(listOf(Palette.SurfaceRaised, Palette.Surface)))
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (icon != null) {
                    Image(icon, null, Modifier.size(40.dp).clip(RoundedCornerShape(9.dp)))
                }
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = Palette.Text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (pinned) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(7.dp)
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(Palette.Accent),
            )
        }
    }
}

/** Text tile for actions that sit in a row (connect, retry, system settings…). */
@Composable
fun ActionCard(
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = CardSizes.WideWidth,
    height: Dp = CardSizes.WideHeight,
    accent: Boolean = false,
    icon: ImageVector? = null,
    previewKey: String? = null,
    onFocused: () -> Unit = {},
) {
    TvCard(
        onClick = onClick,
        width = width,
        height = height,
        modifier = modifier,
        previewKey = previewKey,
        onFocused = onFocused,
        focusedScale = 1.06f,
        containerColor = if (accent) Color(0xFF173350) else Palette.Surface,
        focusedContainerColor = if (accent) Color(0xFF1E4469) else Palette.SurfaceRaised,
    ) {
        if (accent) {
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        drawRect(
                            Brush.radialGradient(
                                listOf(Palette.Accent.copy(alpha = 0.22f), Color.Transparent),
                                center = Offset(size.width, 0f),
                                radius = size.width * 0.9f,
                            ),
                        )
                    },
            )
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = Palette.Accent, modifier = Modifier.size(24.dp))
                Spacer(Modifier.height(10.dp))
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = Palette.Text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.TextMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Skeleton tile with a slow sheen, shown while a row loads. */
@Composable
fun ShimmerCard(width: Dp, height: Dp) {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val shift by transition.animateFloat(
        initialValue = -1f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
        label = "shimmerShift",
    )
    Box(
        Modifier
            .size(width, height)
            .clip(cardShape)
            .drawBehind {
                drawRect(Palette.Surface)
                val x = size.width * shift
                drawRect(
                    Brush.linearGradient(
                        listOf(Color.Transparent, Color.White.copy(alpha = 0.06f), Color.Transparent),
                        start = Offset(x - size.width * 0.6f, 0f),
                        end = Offset(x, size.height),
                    ),
                )
            },
    )
}

@Composable
fun RowHeader(title: String, subtitle: String?, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = Palette.Text,
        )
        if (subtitle != null) {
            Spacer(Modifier.width(12.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
