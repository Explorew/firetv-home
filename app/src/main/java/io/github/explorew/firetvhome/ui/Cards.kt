package io.github.explorew.firetvhome.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import io.github.explorew.firetvhome.data.AppEntry

object CardSizes {
    val PosterWidth = 124.dp
    val PosterHeight = 186.dp
    val WideWidth = 248.dp
    val WideHeight = 140.dp
    val AppWidth = 176.dp
    val AppHeight = 99.dp
    val Corner = 10.dp
}

private val cardShape = RoundedCornerShape(CardSizes.Corner)

@Composable
private fun focusBorder() = CardDefaults.border(
    focusedBorder = Border(
        border = BorderStroke(3.dp, Palette.FocusBorder),
        shape = cardShape,
    ),
)

@Composable
private fun cardColors() = CardDefaults.colors(
    containerColor = Palette.Surface,
    focusedContainerColor = Palette.SurfaceRaised,
)

/** Remote image sized exactly to its slot, so decoding never exceeds what is drawn. */
@Composable
fun RemoteImage(
    url: String?,
    contentDescription: String?,
    width: Dp,
    height: Dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val request = remember(url, width, height) {
        val w = with(density) { width.roundToPx() }
        val h = with(density) { height.roundToPx() }
        ImageRequest.Builder(context)
            .data(url)
            .size(w, h)
            .crossfade(180)
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        filterQuality = FilterQuality.Low,
        modifier = modifier,
    )
}

@Composable
fun MediaCard(
    title: String,
    imageUrl: String?,
    width: Dp,
    height: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: String? = null,
    progress: Float? = null,
) {
    Card(
        onClick = onClick,
        modifier = modifier.size(width, height),
        shape = CardDefaults.shape(cardShape),
        scale = CardDefaults.scale(focusedScale = 1.07f),
        border = focusBorder(),
        colors = cardColors(),
    ) {
        Box(Modifier.fillMaxSize()) {
            // Title placeholder sits underneath and shows while loading or when there is no artwork.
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
            if (imageUrl != null) {
                RemoteImage(imageUrl, title, width, height, Modifier.fillMaxSize())
            }
            if (badge != null) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                        .padding(start = 10.dp, end = 10.dp, top = 18.dp, bottom = if (progress != null) 12.dp else 8.dp),
                ) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (progress != null) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(4.dp)
                        .background(Color(0x66FFFFFF)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(progress.coerceIn(0f, 1f))
                            .fillMaxHeight()
                            .background(Palette.Accent),
                    )
                }
            }
        }
    }
}

@Composable
fun AppCard(
    app: AppEntry,
    pinned: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.size(CardSizes.AppWidth, CardSizes.AppHeight),
        shape = CardDefaults.shape(cardShape),
        scale = CardDefaults.scale(focusedScale = 1.08f),
        border = focusBorder(),
        colors = cardColors(),
    ) {
        Box(Modifier.fillMaxSize()) {
            val banner = app.banner
            val icon = app.icon
            when {
                banner != null -> Image(
                    bitmap = banner,
                    contentDescription = app.label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                else -> Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (icon != null) {
                        Image(
                            bitmap = icon,
                            contentDescription = null,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(8.dp)),
                        )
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
                        .padding(6.dp)
                        .size(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Palette.Accent),
                )
            }
        }
    }
}

/** A text-only action tile that sits in a row next to posters (connect, retry, settings…). */
@Composable
fun ActionCard(
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = CardSizes.WideWidth,
    height: Dp = CardSizes.WideHeight,
    accent: Boolean = false,
) {
    Card(
        onClick = onClick,
        modifier = modifier.size(width, height),
        shape = CardDefaults.shape(cardShape),
        scale = CardDefaults.scale(focusedScale = 1.06f),
        border = focusBorder(),
        colors = CardDefaults.colors(
            containerColor = if (accent) Color(0xFF17324A) else Palette.Surface,
            focusedContainerColor = if (accent) Color(0xFF1F4566) else Palette.SurfaceRaised,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = Palette.Text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.TextMuted,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = Palette.Text,
        modifier = modifier,
    )
}

