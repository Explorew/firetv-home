package io.github.explorew.firetvhome.ui

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import coil.size.Scale
import coil.transform.Transformation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt
import coil.size.Size as CoilSize

internal enum class BackdropLayout { HOME, PANEL, DETAIL }

internal enum class BackdropSize(val width: Int, val height: Int) {
    HD(1280, 720), FULL_HD(1920, 1080),
}

/** The actual app surface can be much smaller than the panel. Keep two frames affordable. */
internal fun backdropSize(surface: IntSize, lowRam: Boolean): BackdropSize =
    if (!lowRam && surface.width > 1280 && surface.height > 720) BackdropSize.FULL_HD else BackdropSize.HD

@Immutable
internal data class BackdropSource(val url: String, val size: BackdropSize, val colorField: Boolean = false)

/** A poster this small is plenty for a blurred colour field, and costs nothing to decode. */
internal const val FIELD_POSTER_HEIGHT_PX = 60

@Stable
private class BackdropFrames(initial: ImageBitmap?) {
    var front by mutableStateOf(initial)
    var back by mutableStateOf<ImageBitmap?>(null)
    val fade = Animatable(1f)
}

/**
 * The full-screen picture behind the home screen.
 *
 * The scrims (left, bottom, top and the corner behind the clock) are baked into each bitmap
 * on a background thread, so a still screen costs a single bitmap draw. A change waits until
 * the new picture is fully decoded, then fades it in over the old one: two bitmap draws for
 * [Motion.BACKDROP_MS], never a dip to black and never a blank frame.
 *
 * [sources] is read only here, so a new backdrop never recomposes the screen around it.
 */
@Composable
internal fun BackdropLayer(
    sources: (BackdropSize) -> List<BackdropSource>,
    modifier: Modifier = Modifier,
    layout: BackdropLayout = BackdropLayout.HOME,
) {
    val context = LocalContext.current
    val previews = LocalPreviewImages.current
    val lowRam = remember(context) {
        previews == null && context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true
    }
    var target by remember { mutableStateOf<BackdropSize?>(null) }
    val frames = remember {
        val preview = if (previews == null) null else Snapshot.withoutReadObservation {
            sources(BackdropSize.FULL_HD).firstNotNullOfOrNull { s ->
                previews[s.url]?.let {
                    layout.bake(it.asAndroidBitmap(), s.size, s.colorField).asImageBitmap()
                }
            }
        }
        BackdropFrames(preview)
    }
    val currentSources by rememberUpdatedState(sources)
    if (previews == null) {
        LaunchedEffect(frames) {
            val ready = Channel<ImageBitmap?>(Channel.CONFLATED)
            launch {
                snapshotFlow { target?.let(currentSources).orEmpty() }
                    .distinctUntilChanged()
                    .collectLatest { candidates ->
                        // A missing still must not leave the previous movie behind the new title.
                        ready.send(candidates.firstNotNullOfOrNull { loadBackdrop(context, it, layout) })
                    }
            }
            for (next in ready) {
                if (sameBitmap(next, frames.front)) continue
                frames.back = frames.front
                frames.front = next
                frames.fade.snapTo(0f)
                frames.fade.animateTo(1f, tween(Motion.BACKDROP_MS, easing = LinearEasing))
                frames.back = null
            }
        }
    }
    Spacer(
        modifier
            .fillMaxSize()
            .onSizeChanged {
                target = if (layout == BackdropLayout.PANEL && !lowRam && it.height > 540) BackdropSize.FULL_HD else backdropSize(it, lowRam)
            }
            .drawBehind {
                val t = frames.fade.value
                val front = frames.front
                val back = frames.back
                // Black margins cost no texture storage or upload.
                val bottom = if (layout != BackdropLayout.HOME) size.height.roundToInt() else (size.height * VISIBLE_FRACTION).roundToInt()
                val left = if (layout != BackdropLayout.HOME) 0 else (size.width * ART_INSET).roundToInt()
                if (front == null || (t < 1f && back == null)) {
                    drawRect(Color.Black)
                } else {
                    drawRect(Color.Black, size = Size(left.toFloat(), bottom.toFloat()))
                    drawRect(Color.Black, Offset(0f, bottom.toFloat()), Size(size.width, size.height - bottom))
                }
                if (back != null && t < 1f) drawStill(back, left, bottom, if (front == null) 1f - t else 1f)
                if (front != null) drawStill(front, left, bottom, t)
            },
    )
}

private fun sameBitmap(a: ImageBitmap?, b: ImageBitmap?): Boolean =
    if (a == null || b == null) a == null && b == null else a.asAndroidBitmap() === b.asAndroidBitmap()

private fun DrawScope.drawStill(image: ImageBitmap, left: Int, bottom: Int, alpha: Float) {
    drawImage(
        image = image,
        dstOffset = IntOffset(left, 0),
        dstSize = IntSize(size.width.roundToInt() - left, bottom),
        alpha = alpha.coerceIn(0f, 1f),
        filterQuality = FilterQuality.Low,
    )
}

private suspend fun loadBackdrop(context: Context, source: BackdropSource, layout: BackdropLayout): ImageBitmap? {
    val builder = ImageRequest.Builder(context)
        .data(source.url)
        .allowRgb565(false)
        .scale(Scale.FILL)
        .precision(Precision.INEXACT)
        .transformations(BackdropTransformation(source.size, source.colorField, layout))
    if (source.colorField) builder.size(40, FIELD_POSTER_HEIGHT_PX) else builder.size(source.size.width, source.size.height)
    val result = context.imageLoader.execute(builder.build()) as? SuccessResult ?: return null
    val bitmap = (result.drawable as? BitmapDrawable)?.bitmap ?: return null
    return bitmap.asImageBitmap()
}

/** Bakes the scrims in (see [bakeBackdrop]); Coil keeps the result in its memory cache. */
private data class BackdropTransformation(
    val target: BackdropSize, val colorField: Boolean, val layout: BackdropLayout,
) : Transformation {
    override val cacheKey = "backdrop-3-$layout-${target.width}-$colorField"
    override suspend fun transform(input: Bitmap, size: CoilSize): Bitmap =
        layout.bake(input, target, colorField).toHardware()
}

private fun BackdropLayout.bake(src: Bitmap, target: BackdropSize, field: Boolean): Bitmap = when (this) {
    BackdropLayout.HOME -> bakeBackdrop(src, target, field)
    BackdropLayout.PANEL -> bakeDiscoveryArt(src, target, field)
    BackdropLayout.DETAIL -> bakeDetailArt(src, target, field)
}

/** The full-height detail scene has no black shelves. Bake its masks once on Coil's worker. */
internal fun bakeDetailArt(src: Bitmap, target: BackdropSize, field: Boolean): Bitmap {
    val width = if (field) 640 else src.width.coerceIn(BackdropSize.HD.width, target.width)
    val height = width * 9 / 16
    val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    val still = if (field) softField(src) else src
    canvas.drawColor(android.graphics.Color.BLACK)
    canvas.drawBitmap(still, fillRect(still.width, still.height, width, height, false), Rect(0, 0, width, height), paint)
    if (still !== src) still.recycle()
    val w = width.toFloat()
    val h = height.toFloat()
    paint.shader = LinearGradient(0f, 0f, w, 0f,
        intArrayOf(black(.93f), black(.77f), black(.56f), black(.08f), black(.02f)),
        floatArrayOf(0f, .24f, .43f, .63f, 1f), Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, w, h, paint)
    paint.shader = LinearGradient(0f, 0f, 0f, h,
        intArrayOf(black(.64f), black(.03f), black(0f), black(.55f), black(.97f)),
        floatArrayOf(0f, .21f, .43f, .75f, 1f), Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, w, h, paint)
    return out
}

/** Crop once on Coil's worker. Retain the centre of the still, not the home screen's right edge. */
private fun bakeDiscoveryArt(src: Bitmap, target: BackdropSize, colorField: Boolean): Bitmap {
    val scale = if (colorField) 0.5f else minOf(1f, target.height / 1080f, src.height / 796f).coerceAtLeast(0.5f)
    val w = (900 * scale).roundToInt()
    val h = (796 * scale).roundToInt()
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    val image = if (colorField) softField(src) else src
    canvas.drawColor(android.graphics.Color.BLACK)
    canvas.drawBitmap(image, fillRect(image.width, image.height, w, h, false), Rect(0, 0, w, h), paint)
    if (image !== src) image.recycle()
    paint.shader = LinearGradient(
        0f, 0f, 0f, h.toFloat(),
        intArrayOf(black(.88f), black(.50f), black(.02f), black(.06f), black(.85f), black(1f)),
        floatArrayOf(0f, .16f, .34f, .52f, .79f, .97f), Shader.TileMode.CLAMP,
    )
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
    paint.shader = LinearGradient(
        0f, 0f, w.toFloat(), 0f,
        intArrayOf(black(.38f), black(0f), black(0f), black(.55f), black(1f)),
        floatArrayOf(0f, .42f, .60f, .79f, .93f), Shader.TileMode.CLAMP,
    )
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
    return out
}

// The bottom gradient reaches opaque black by 64%. Keep the original 16:9 coordinates
// throughout cropping and shading, and let Canvas clip the fully black margins.
private const val VISIBLE_FRACTION = 2f / 3f
private const val ART_INSET = 0.20f

/**
 * Draws [src] at backdrop size (a still: framed right, a poster: blurred into
 * a soft field of its colours) and paints the home screen's scrims over it, as one opaque
 * bitmap. The scrim geometry is the 1920x1080 design board's, scaled.
 */
internal fun bakeBackdrop(src: Bitmap, target: BackdropSize, colorField: Boolean): Bitmap {
    // Preserve all 1280 columns of a w1280 still on a large screen. Avoid
    // downscaling it to 1024 before the GPU stretches it back out to 1536.
    val w = if (colorField) BackdropSize.HD.width else
        (src.width / (1f - ART_INSET)).roundToInt().coerceIn(BackdropSize.HD.width, target.width)
    val h = (w * 9f / 16f).roundToInt()
    val left = (w * ART_INSET).roundToInt()
    val out = Bitmap.createBitmap(w - left, (h * VISIBLE_FRACTION).roundToInt(), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.translate(-left.toFloat(), 0f)
    canvas.drawColor(android.graphics.Color.BLACK)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    if (colorField) {
        val field = softField(src)
        canvas.drawBitmap(field, null, Rect(0, 0, w, h), paint)
        field.recycle()
        // Darker than a still: a colour field should read as light, not as a picture.
        canvas.drawColor(0x70000000)
    } else {
        // A centred subject lands at 60% across and 35% down, clear of the
        // synopsis and first row. Preserve aspect ratio and most of the headroom.
        val top = -(h * 0.05f).roundToInt()
        val frame = Rect(left, top, w, top + (h * (1f - ART_INSET)).roundToInt())
        val crop = fillRect(src.width, src.height, frame.width(), frame.height(), topAligned = true)
        canvas.drawBitmap(src, crop, frame, paint)
    }
    drawScrims(canvas, w.toFloat(), h.toFloat())
    return out
}

/** Reserve a 2:3 column for a poster beside the title. The menu keeps its centred poster. */
internal fun bakePosterStill(poster: Bitmap, w: Int, h: Int, besideTitle: Boolean): Bitmap {
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    val field = softField(poster)
    canvas.drawBitmap(field, null, Rect(0, 0, w, h), paint)
    field.recycle()
    // Dark enough that the poster, not its echo, is what you look at.
    canvas.drawColor(if (besideTitle) 0x99000000.toInt() else 0x73000000)
    val slot = if (besideTitle) (h * 2 / 3).coerceIn(1, w) else w
    val scale = minOf(slot.toFloat() / poster.width, h.toFloat() / poster.height)
    val pw = (poster.width * scale).roundToInt().coerceIn(1, slot)
    val ph = (poster.height * scale).roundToInt().coerceIn(1, h)
    val left = (slot - pw) / 2
    val top = (h - ph) / 2
    val right = left + pw
    val shadow = h * 0.12f
    val shade = Paint(Paint.DITHER_FLAG)
    shade.shader = LinearGradient(left - shadow, 0f, left.toFloat(), 0f, 0x00000000, 0x73000000, Shader.TileMode.CLAMP)
    canvas.drawRect(left - shadow, 0f, left.toFloat(), h.toFloat(), shade)
    shade.shader = LinearGradient(right.toFloat(), 0f, right + shadow, 0f, 0x73000000, 0x00000000, Shader.TileMode.CLAMP)
    canvas.drawRect(right.toFloat(), 0f, right + shadow, h.toFloat(), shade)
    canvas.drawBitmap(poster, null, Rect(left, top, right, top + ph), paint)
    return out
}

/** Builds a [bakePosterStill] tile of [width]x[height] px off the main thread; Coil caches it. */
internal data class PosterStillTransformation(
    private val width: Int,
    private val height: Int,
    private val besideTitle: Boolean,
) : Transformation {
    override val cacheKey: String = "poster-still-2-${width}x$height-$besideTitle"

    override suspend fun transform(input: Bitmap, size: CoilSize): Bitmap =
        bakePosterStill(input, width, height, besideTitle).toHardware()
}

private fun drawScrims(canvas: Canvas, w: Float, h: Float) {
    val sx = w / 1920f
    val sy = h / 1080f
    val paint = Paint(Paint.DITHER_FLAG)
    // Left: the title and synopsis sit here.
    paint.shader = LinearGradient(
        0f, 0f, w, 0f,
        intArrayOf(black(1f), black(0.82f), black(0.57f), black(0.08f), black(0f)),
        floatArrayOf(ART_INSET, 0.31f, 0.41f, 0.56f, 0.66f),
        Shader.TileMode.CLAMP,
    )
    canvas.drawRect(0f, 0f, w, h, paint)
    // Bottom: the rows stand on black.
    paint.shader = LinearGradient(
        0f, 0f, 0f, h,
        intArrayOf(black(0f), black(0.10f), black(0.42f), black(0.90f), black(1f)),
        floatArrayOf(0.39f, 0.45f, 0.52f, 0.61f, 0.64f),
        Shader.TileMode.CLAMP,
    )
    canvas.drawRect(0f, 0f, w, h, paint)
    // Top-right corner, behind the clock: an ellipse through the corner of a 900x420 box.
    val corner = RadialGradient(0f, 0f, 1f, intArrayOf(black(0.6f), black(0f)), floatArrayOf(0f, 0.7f), Shader.TileMode.CLAMP)
    corner.setLocalMatrix(
        Matrix().apply {
            setScale(650f * sx * SQRT2, 380f * sy * SQRT2)
            postTranslate(w, 0f)
        },
    )
    paint.shader = corner
    canvas.drawRect(w - 900f * sx, 0f, w, 420f * sy, paint)
    // Top: behind the header.
    paint.shader = LinearGradient(
        0f, 0f, 0f, 260f * sy,
        intArrayOf(black(0.72f), black(0.35f), black(0f)),
        floatArrayOf(0f, 0.45f, 1f),
        Shader.TileMode.CLAMP,
    )
    canvas.drawRect(0f, 0f, w, 260f * sy, paint)
}

private const val SQRT2 = 1.4142135f

private fun black(alpha: Float): Int = (alpha * 255f + 0.5f).toInt().coerceIn(0, 255) shl 24

/** The part of a [sw]x[sh] image that fills a [dw]x[dh] frame without distortion. */
private fun fillRect(sw: Int, sh: Int, dw: Int, dh: Int, topAligned: Boolean): Rect {
    val scale = max(dw.toFloat() / sw, dh.toFloat() / sh)
    val cw = (dw / scale).roundToInt().coerceIn(1, sw)
    val ch = (dh / scale).roundToInt().coerceIn(1, sh)
    val left = (sw - cw) / 2
    val top = if (topAligned) 0 else (sh - ch) / 2
    return Rect(left, top, left + cw, top + ch)
}

/** The poster's middle, shrunk, blurred, enlarged and blurred again: only its colours remain. */
private fun softField(src: Bitmap): Bitmap {
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    val small = Bitmap.createBitmap(48, 27, Bitmap.Config.ARGB_8888)
    Canvas(small).drawBitmap(src, fillRect(src.width, src.height, 48, 27, topAligned = false), Rect(0, 0, 48, 27), paint)
    boxBlur(small, radius = 2, passes = 2)
    val mid = Bitmap.createBitmap(192, 108, Bitmap.Config.ARGB_8888)
    Canvas(mid).drawBitmap(small, null, Rect(0, 0, 192, 108), paint)
    small.recycle()
    boxBlur(mid, radius = 6, passes = 2)
    return mid
}

private fun boxBlur(bitmap: Bitmap, radius: Int, passes: Int) {
    val w = bitmap.width
    val h = bitmap.height
    val a = IntArray(w * h)
    val b = IntArray(w * h)
    bitmap.getPixels(a, 0, w, 0, 0, w, h)
    repeat(passes) {
        blurLine(a, b, w, h, radius, horizontal = true)
        blurLine(b, a, w, h, radius, horizontal = false)
    }
    bitmap.setPixels(a, 0, w, 0, 0, w, h)
}

private fun blurLine(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
    val n = 2 * r + 1
    for (y in 0 until h) {
        for (x in 0 until w) {
            var red = 0
            var green = 0
            var blue = 0
            for (k in -r..r) {
                val c = if (horizontal) src[y * w + (x + k).coerceIn(0, w - 1)] else src[(y + k).coerceIn(0, h - 1) * w + x]
                red += (c shr 16) and 0xFF
                green += (c shr 8) and 0xFF
                blue += c and 0xFF
            }
            dst[y * w + x] = (0xFF shl 24) or ((red / n) shl 16) or ((green / n) shl 8) or (blue / n)
        }
    }
}

/** Uploads the pixels now, on this background thread, instead of on the first frame that draws them. */
private fun Bitmap.toHardware(): Bitmap {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return this
    val hardware = runCatching { copy(Bitmap.Config.HARDWARE, false) }.getOrNull() ?: return this
    recycle()
    return hardware
}
