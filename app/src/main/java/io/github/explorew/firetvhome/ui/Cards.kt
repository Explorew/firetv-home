package io.github.explorew.firetvhome.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyInputModifierNode
import androidx.compose.ui.input.key.NativeKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.ImageRequest
import coil.size.Size as CoilSize
import io.github.explorew.firetvhome.data.AppEntry
import kotlinx.coroutines.launch

object CardSizes {
    val PosterWidth = 110.dp
    val PosterHeight = 165.dp
    val PosterCorner = 5.dp
    val PosterGap = 16.dp
    val WideWidth = 224.dp
    val WideHeight = 126.dp
    val WideGap = 20.dp
    val AppWidth = 160.dp
    val AppHeight = 90.dp
    val AppGap = 16.dp
    val Corner = 6.dp
}

/** The focus ring: 2 dp of white, 3 dp outside the card's corners. */
private val RingWidth = 2.dp
private val RingGap = 3.dp

/**
 * Remembers the card that had focus last. Overlays such as the long-press menu take focus
 * away; when they close, focus goes back to that card.
 */
@Stable
internal class FocusMemory {
    var last: FocusRequester? = null

    /** True when there was a card to return to. */
    fun restore(): Boolean {
        val target = last ?: return false
        return runCatching { target.requestFocus() }.isSuccess
    }
}

internal val LocalFocusMemory = staticCompositionLocalOf<FocusMemory?> { null }

@Stable
private class CardMotion(focused: Boolean) {
    val focus = Animatable(if (focused) 1f else 0f)
    val press = Animatable(1f)
    var isFocused = focused
}

/**
 * The one focusable tile used everywhere. Focus is drawn by us: the card grows a little and a
 * white ring appears just outside its corners. Focus changes never recompose the card; they
 * only start two small animations that are read while drawing.
 */
@Composable
fun TvCard(
    onClick: () -> Unit,
    width: Dp,
    height: Dp,
    modifier: Modifier = Modifier,
    previewKey: String? = null,
    onLongClick: (() -> Unit)? = null,
    radius: Dp = CardSizes.Corner,
    focusedScale: Float = FOCUS_SCALE,
    container: Color = Palette.Surface,
    onFocused: () -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    val previewFocused = previewKey != null && LocalPreviewFocus.current == previewKey
    val motion = remember { CardMotion(previewFocused) }
    val scope = rememberCoroutineScope()
    val memory = LocalFocusMemory.current
    val requester = remember { FocusRequester() }
    val currentOnFocused by rememberUpdatedState(onFocused)
    val shape = remember(radius) { RoundedCornerShape(radius) }
    Box(
        modifier = modifier
            .size(width, height)
            .then(if (memory != null) Modifier.focusRequester(requester) else Modifier)
            .graphicsLayer {
                val grow = 1f + (focusedScale - 1f) * motion.focus.value
                scaleX = grow * motion.press.value
                scaleY = grow * motion.press.value
            }
            .drawWithCache {
                val stroke = Stroke(width = RingWidth.toPx())
                val inset = (RingGap + RingWidth / 2).toPx()
                val ringSize = Size(size.width + inset * 2f, size.height + inset * 2f)
                val corner = CornerRadius(radius.toPx() + inset)
                onDrawWithContent {
                    drawContent()
                    val alpha = motion.focus.value
                    if (alpha > 0.004f) {
                        drawRoundRect(
                            color = Color.White,
                            topLeft = Offset(-inset, -inset),
                            size = ringSize,
                            cornerRadius = corner,
                            style = stroke,
                            alpha = alpha.coerceAtMost(1f),
                        )
                    }
                }
            }
            .clip(shape)
            .background(container)
            .onFocusChanged { state ->
                // Screenshot tests pin the focused look; the real focus system never focuses it.
                if (previewFocused) return@onFocusChanged
                val now = state.isFocused
                if (now != motion.isFocused) {
                    motion.isFocused = now
                    if (now) {
                        memory?.last = requester
                        currentOnFocused()
                    }
                    scope.launch { motion.focus.animateTo(if (now) 1f else 0f, Motion.enter<Float>(Motion.FOCUS_MS)) }
                }
            }
            .dpadClickable(
                click = onClick,
                longClick = onLongClick,
                pressChange = { down ->
                    scope.launch {
                        if (down) {
                            motion.press.animateTo(PRESS_SCALE, Motion.exit<Float>(Motion.PRESS_MS))
                        } else {
                            motion.press.animateTo(1f, Motion.enter<Float>(Motion.RELEASE_MS))
                        }
                    }
                },
            ),
        content = content,
    )
}

/**
 * Select-key handling for our own focusables, with tv-material's rules: the press shows on
 * key down, the click fires on key up, and the remote's long press (the first key repeat)
 * fires [longClick] instead. A key up without a key down of our own is ignored, so the
 * release of the long press that opened a menu never clicks whatever has focus next.
 */
internal fun Modifier.dpadClickable(
    click: () -> Unit,
    longClick: (() -> Unit)? = null,
    pressChange: ((Boolean) -> Unit)? = null,
): Modifier = this
    .then(DpadClickElement(click, longClick, pressChange))
    .semantics(mergeDescendants = true) {
        role = Role.Button
        onClick {
            click()
            true
        }
        if (longClick != null) {
            onLongClick {
                longClick()
                true
            }
        }
    }
    .focusable()

private val SelectKeys = intArrayOf(
    NativeKeyEvent.KEYCODE_DPAD_CENTER,
    NativeKeyEvent.KEYCODE_ENTER,
    NativeKeyEvent.KEYCODE_NUMPAD_ENTER,
)

private class DpadClickNode(
    var click: () -> Unit,
    var longClick: (() -> Unit)?,
    var pressChange: ((Boolean) -> Unit)?,
) : Modifier.Node(), KeyInputModifierNode, FocusEventModifierNode {
    private var down = false
    private var longClicked = false

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val native = event.nativeKeyEvent
        if (native.keyCode !in SelectKeys) return false
        when (native.action) {
            NativeKeyEvent.ACTION_DOWN -> when (native.repeatCount) {
                0 -> {
                    longClicked = false
                    setDown(true)
                }
                1 -> {
                    val onLong = longClick
                    if (onLong != null && down) {
                        longClicked = true
                        setDown(false)
                        onLong()
                    }
                }
            }
            NativeKeyEvent.ACTION_UP -> {
                val wasDown = down
                setDown(false)
                if (wasDown && !longClicked) click()
                longClicked = false
            }
        }
        return true
    }

    override fun onPreKeyEvent(event: KeyEvent): Boolean = false

    override fun onFocusEvent(focusState: FocusState) {
        if (!focusState.isFocused) setDown(false)
    }

    private fun setDown(value: Boolean) {
        if (down != value) {
            down = value
            pressChange?.invoke(value)
        }
    }
}

private data class DpadClickElement(
    val click: () -> Unit,
    val longClick: (() -> Unit)?,
    val pressChange: ((Boolean) -> Unit)?,
) : ModifierNodeElement<DpadClickNode>() {
    override fun create() = DpadClickNode(click, longClick, pressChange)

    override fun update(node: DpadClickNode) {
        node.click = click
        node.longClick = longClick
        node.pressChange = pressChange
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
    onFailed: (() -> Unit)? = null,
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
            .crossfade(160)
            .build()
    }
    val onError: ((AsyncImagePainter.State.Error) -> Unit)? = onFailed?.let { failed ->
        { _: AsyncImagePainter.State.Error -> failed() }
    }
    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        modifier = modifier,
        onError = onError,
        alignment = alignment,
        contentScale = contentScale,
        filterQuality = FilterQuality.Low,
    )
}

/** Portrait poster. No text on it: the title shows only when there is no artwork. */
@Composable
fun PosterCard(
    title: String,
    imageUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    previewKey: String? = null,
    onFocused: () -> Unit = {},
    width: Dp = CardSizes.PosterWidth,
    height: Dp = CardSizes.PosterHeight,
    watched: Boolean = false,
    favorite: Boolean = false,
) {
    TvCard(
        onClick = onClick,
        width = width,
        height = height,
        modifier = modifier,
        previewKey = previewKey,
        onLongClick = onLongClick,
        radius = if (width > CardSizes.PosterWidth) CardSizes.Corner else CardSizes.PosterCorner,
        onFocused = onFocused,
    ) {
        Artwork(title, imageUrl, width, height)
        if (watched || favorite) PosterMarks(watched, favorite)
    }
}

/** One non-focusable overlay. Its paths scale with the poster in the same graphics layer. */
@Composable
private fun BoxScope.PosterMarks(watched: Boolean, favorite: Boolean) {
    val label = when {
        watched && favorite -> "已看，已收藏"
        watched -> "已看"
        else -> "已收藏"
    }
    Spacer(
        Modifier.align(Alignment.TopEnd).padding(6.dp)
            .size(22.dp, if (watched && favorite) 40.dp else 22.dp)
            .semantics { contentDescription = label }
            .drawWithCache {
                val radius = CornerRadius(size.width / 2)
                val surface = Brush.verticalGradient(listOf(Color(0xD21D2027), Color(0xCF080A10)))
                val edge = Brush.verticalGradient(listOf(Color(0x52FFFFFF), Color(0x1FFFFFFF)))
                val rim = Stroke(.6.dp.toPx())
                val pen = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                // Coordinates in a 22-unit disc, anchored at either end of the capsule.
                val unit = size.width / 22f
                val check = if (watched) Path().apply {
                    moveTo(5.9f * unit, 11.2f * unit)
                    lineTo(9.3f * unit, 14.5f * unit)
                    lineTo(16.2f * unit, 7.5f * unit)
                } else null
                val y = size.height - size.width
                val heart = if (favorite) Path().apply {
                    moveTo(11f * unit, y + 16.6f * unit)
                    cubicTo(9.8f * unit, y + 15.7f * unit, 4.9f * unit, y + 12.3f * unit, 4.9f * unit, y + 8.9f * unit)
                    cubicTo(4.9f * unit, y + 5.5f * unit, 9f * unit, y + 4.4f * unit, 11f * unit, y + 7.1f * unit)
                    cubicTo(13f * unit, y + 4.4f * unit, 17.1f * unit, y + 5.5f * unit, 17.1f * unit, y + 8.9f * unit)
                    cubicTo(17.1f * unit, y + 12.3f * unit, 12.2f * unit, y + 15.7f * unit, 11f * unit, y + 16.6f * unit)
                    close()
                } else null
                onDrawBehind {
                    drawRoundRect(surface, cornerRadius = radius)
                    drawRoundRect(edge, cornerRadius = radius, style = rim)
                    if (check != null) drawPath(check, Color.White, style = pen)
                    if (heart != null) drawPath(heart, Palette.Favorite)
                }
            },
    )
}

/**
 * Landscape still for "接着看". The only extra is a thin progress line. A title with no
 * landscape still shows its poster on a field of its own colours ([posterUrl]).
 */
@Composable
fun WideCard(
    title: String,
    imageUrl: String?,
    progress: Float?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    previewKey: String? = null,
    onFocused: () -> Unit = {},
    posterUrl: String? = null,
) {
    TvCard(
        onClick = onClick,
        width = CardSizes.WideWidth,
        height = CardSizes.WideHeight,
        modifier = modifier,
        previewKey = previewKey,
        onLongClick = onLongClick,
        onFocused = onFocused,
    ) {
        WideArtwork(title, imageUrl, posterUrl, CardSizes.WideWidth, CardSizes.WideHeight)
        if (progress != null) ProgressLine(progress, Modifier.align(Alignment.BottomStart))
    }
}

@Composable
private fun BoxScope.Artwork(title: String, url: String?, width: Dp, height: Dp) {
    var failed by remember(url) { mutableStateOf(false) }
    if (url == null || failed) {
        TitleTile(title, large = false)
    } else {
        RemoteImage(url, title, width, height, Modifier.fillMaxSize(), onFailed = { failed = true })
    }
}

/** When wrapping, keep a Latin name on its own line ahead of a CJK subtitle. */
internal fun splitMixedTitle(title: String): String {
    val gap = title.lastIndexOf(' ')
    if (gap <= 0 || title.length <= 7) return title
    val name = title.substring(0, gap)
    val subtitle = title.substring(gap + 1)
    return if (!name.hasCjk() && subtitle.hasCjk()) "$name\n$subtitle" else title
}

/** Keep a title visible even when a cover or a poster fails to load. */
@Composable
private fun BoxScope.WideArtwork(title: String, cover: String?, poster: String?, width: Dp, height: Dp) {
    var stage by remember(cover, poster) {
        mutableIntStateOf(
            when {
                cover != null -> 0
                poster != null -> 1
                else -> 2
            },
        )
    }
    when (stage) {
        0 -> RemoteImage(
            cover, title, width, height, Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
            onFailed = { stage = if (poster != null) 1 else 2 },
        )
        1 -> {
            PosterStill(poster, null, width, height, Modifier.fillMaxSize(), besideTitle = true, onFailed = { stage = 2 })
            Text(
                text = remember(title) { splitMixedTitle(title) },
                style = (if (title.length <= 6) TvType.TileTitleLarge else TvType.TileTitle).copy(lineBreak = LineBreak.Heading),
                color = Palette.Text,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxWidth()
                    .padding(start = height * (2f / 3f) + 7.dp, end = 7.dp),
            )
        }
        else -> TitleTile(title, large = true)
    }
}

/**
 * A landscape tile built from a portrait poster (see [bakePosterStill]): one bitmap, made off
 * the main thread at the slot's exact size and cached by Coil.
 */
@Composable
fun PosterStill(
    url: String?,
    contentDescription: String?,
    width: Dp,
    height: Dp,
    modifier: Modifier = Modifier,
    besideTitle: Boolean = false,
    onFailed: (() -> Unit)? = null,
) {
    if (url == null) return
    val density = LocalDensity.current
    val widthPx = with(density) { width.roundToPx() }
    val heightPx = with(density) { height.roundToPx() }
    val preview: ImageBitmap? = LocalPreviewImages.current?.get(url)
    if (preview != null) {
        val baked = remember(url, widthPx, heightPx, besideTitle) {
            bakePosterStill(preview.asAndroidBitmap(), widthPx, heightPx, besideTitle).asImageBitmap()
        }
        Image(baked, contentDescription, modifier, contentScale = ContentScale.Crop)
        return
    }
    val context = LocalContext.current
    val request = remember(url, widthPx, heightPx, besideTitle) {
        ImageRequest.Builder(context)
            .data(url)
            // The poster URL already asks the server for the slot's height.
            .size(CoilSize.ORIGINAL)
            .transformations(PosterStillTransformation(widthPx, heightPx, besideTitle))
            .crossfade(160)
            .build()
    }
    val onError: ((AsyncImagePainter.State.Error) -> Unit)? = onFailed?.let { failed ->
        { _: AsyncImagePainter.State.Error -> failed() }
    }
    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        modifier = modifier,
        onError = onError,
        contentScale = ContentScale.Crop,
        filterQuality = FilterQuality.Low,
    )
}

/**
 * No artwork at all (a pushed title that isn't in the library yet, a broken image): the title,
 * set large and bold on a dark wash whose hue comes from the title, so each one looks its own.
 */
@Composable
private fun BoxScope.TitleTile(title: String, large: Boolean) {
    val wash = remember(title) { titleWash(title) }
    Spacer(
        Modifier
            .fillMaxSize()
            .background(wash),
    )
    Text(
        text = title,
        style = if (large) TvType.TileTitleLarge else TvType.TileTitle,
        color = Palette.Text,
        maxLines = if (large) 2 else 4,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .align(Alignment.BottomStart)
            .padding(if (large) 14.dp else 10.dp),
    )
}

private fun titleWash(title: String): Brush {
    val hue = (((title.hashCode() % 360) + 360) % 360).toFloat()
    return Brush.linearGradient(
        listOf(Color.hsv(hue, 0.32f, 0.26f), Color.hsv((hue + 28f) % 360f, 0.36f, 0.11f)),
    )
}

@Composable
private fun ProgressLine(progress: Float, modifier: Modifier = Modifier) {
    val done = progress.coerceIn(0.02f, 1f)
    Spacer(
        modifier
            .fillMaxWidth()
            .height(3.dp)
            .drawBehind {
                drawRect(Color.Black.copy(alpha = 0.5f))
                drawRect(Color.White, size = Size(size.width * done, size.height))
            },
    )
}

/** Small heart in a dark disc, top-right of a search result. */
@Composable
fun FavoriteBadge(modifier: Modifier = Modifier) {
    Box(
        modifier
            .padding(7.dp)
            .size(24.dp)
            .background(Color(0xB3000000), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.Favorite, contentDescription = "已收藏", tint = Palette.Favorite, modifier = Modifier.size(14.dp))
    }
}

/** An app's TV banner, or its icon and name when it has no banner. */
@Composable
fun AppCard(
    app: AppEntry,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit = {},
) {
    TvCard(
        onClick = onClick,
        width = CardSizes.AppWidth,
        height = CardSizes.AppHeight,
        modifier = modifier,
        previewKey = "app:${app.packageName}",
        onLongClick = onLongClick,
        onFocused = onFocused,
    ) {
        val banner = app.banner
        val icon = app.icon
        if (banner != null) {
            Image(banner, app.label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, filterQuality = FilterQuality.Low)
        } else {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (icon != null) {
                    Image(icon, null, Modifier.size(36.dp), filterQuality = FilterQuality.Low)
                }
                Text(
                    text = app.label,
                    style = TvType.CardLabel,
                    color = Palette.Text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Text tile for actions that sit in a row (sign in, retry, system settings…). */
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
        container = if (accent) Palette.SurfaceRaised else Palette.Surface,
        onFocused = onFocused,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = Palette.Text, modifier = Modifier.size(20.dp))
                Spacer(Modifier.height(8.dp))
            }
            Text(
                text = title,
                style = TvType.CardTitle,
                color = Palette.Text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    style = TvType.CardNote,
                    color = Palette.TextMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A still tile where a card will be once the row has loaded. Nothing animates. */
@Composable
fun PlaceholderCard(width: Dp, height: Dp, radius: Dp = CardSizes.Corner) {
    Spacer(
        Modifier
            .size(width, height)
            .background(Palette.Surface, RoundedCornerShape(radius)),
    )
}

@Composable
fun RowHeader(title: String, subtitle: String?, modifier: Modifier = Modifier) {
    Row(modifier) {
        Text(
            text = title,
            style = TvType.RowTitle,
            color = Palette.Text,
            maxLines = 1,
            modifier = Modifier.alignByBaseline(),
        )
        if (subtitle != null) {
            Spacer(Modifier.width(10.dp))
            Text(
                text = subtitle,
                style = TvType.RowSubtitle,
                color = Palette.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.alignByBaseline(),
            )
        }
    }
}
