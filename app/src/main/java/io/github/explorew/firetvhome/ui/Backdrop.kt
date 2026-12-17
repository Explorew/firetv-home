package io.github.explorew.firetvhome.ui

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import coil.transform.Transformation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt
import coil.size.Size as CoilSize

/** What the full-screen background shows: a backdrop still, or a poster melted into a colour field. */
@Immutable
internal data class BackdropSource(val url: String, val colorField: Boolean)

internal const val BACKDROP_WIDTH_PX = 1280
internal const val BACKDROP_HEIGHT_PX = 720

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
 * [source] is read only here, so a new backdrop never recomposes the screen around it.
 */
@Composable
internal fun BackdropLayer(source: () -> BackdropSource?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val previews = LocalPreviewImages.current
    val frames = remember {
        val first = Snapshot.withoutReadObservation(source)
        val preview = first?.let { s -> previews?.get(s.url)?.let { bakePreview(it, s.colorField) } }
        BackdropFrames(preview)
    }
    val currentSource by rememberUpdatedState(source)
    if (previews == null) {
        LaunchedEffect(frames) {
            val ready = Channel<ImageBitmap?>(Channel.CONFLATED)
            launch {
                snapshotFlow { currentSource() }
                    .distinctUntilChanged()
                    .collectLatest { s ->
                        if (s == null) {
                            ready.send(null)
                        } else {
                            // A failed load keeps whatever is showing.
                            loadBackdrop(context, s)?.let { ready.send(it) }
                        }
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
            .drawBehind {
                val t = frames.fade.value
                val front = frames.front
                val back = frames.back
                if (front == null) {
                    drawRect(Color.Black)
                    if (back != null && t < 1f) drawFull(back, 1f - t)
                } else {
                    if (t < 1f) {
                        if (back != null) drawFull(back, 1f) else drawRect(Color.Black)
                    }
                    drawFull(front, t)
                }
            },
    )
}

private fun sameBitmap(a: ImageBitmap?, b: ImageBitmap?): Boolean =
    if (a == null || b == null) a == null && b == null else a.asAndroidBitmap() === b.asAndroidBitmap()

private fun DrawScope.drawFull(image: ImageBitmap, alpha: Float) {
    drawImage(
        image = image,
        dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
        alpha = alpha.coerceIn(0f, 1f),
        filterQuality = FilterQuality.Low,
    )
}

private suspend fun loadBackdrop(context: Context, source: BackdropSource): ImageBitmap? {
    val builder = ImageRequest.Builder(context)
        .data(source.url)
        .precision(Precision.INEXACT)
        .transformations(BackdropTransformation(source.colorField))
    if (source.colorField) builder.size(CoilSize.ORIGINAL) else builder.size(BACKDROP_WIDTH_PX, BACKDROP_HEIGHT_PX)
    val result = context.imageLoader.execute(builder.build()) as? SuccessResult ?: return null
    val bitmap = (result.drawable as? BitmapDrawable)?.bitmap ?: return null
    return bitmap.asImageBitmap()
}

/** Bakes the scrims in (see [bakeBackdrop]); Coil keeps the result in its memory cache. */
private class BackdropTransformation(private val colorField: Boolean) : Transformation {
    override val cacheKey: String = if (colorField) "home-field-1" else "home-backdrop-1"

    override suspend fun transform(input: Bitmap, size: CoilSize): Bitmap = bakeBackdrop(input, colorField).toHardware()

    override fun equals(other: Any?): Boolean = other is BackdropTransformation && other.colorField == colorField

    override fun hashCode(): Int = colorField.hashCode()
}

private fun bakePreview(image: ImageBitmap, colorField: Boolean): ImageBitmap =
    bakeBackdrop(image.asAndroidBitmap(), colorField).asImageBitmap()

/**
 * Draws [src] at backdrop size (a still: cropped to fill, top aligned; a poster: blurred into
 * a soft field of its colours) and paints the home screen's scrims over it, as one opaque
 * bitmap. The scrim geometry is the 1920x1080 design board's, scaled.
 */
internal fun bakeBackdrop(src: Bitmap, colorField: Boolean): Bitmap {
    val w = BACKDROP_WIDTH_PX
    val h = BACKDROP_HEIGHT_PX
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.drawColor(android.graphics.Color.BLACK)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    if (colorField) {
        val field = softField(src)
        canvas.drawBitmap(field, null, Rect(0, 0, w, h), paint)
        field.recycle()
        // Darker than a still: a colour field should read as light, not as a picture.
        canvas.drawColor(0x70000000)
    } else {
        canvas.drawBitmap(src, fillRect(src.width, src.height, w, h, topAligned = true), Rect(0, 0, w, h), paint)
    }
    drawScrims(canvas, w.toFloat(), h.toFloat())
    return out
}

/**
 * A landscape tile made from a portrait poster, for titles that have no landscape still:
 * the poster's colours, blurred, fill the frame, and the poster itself stands sharp in the
 * middle at full height with a soft shadow either side.
 */
internal fun bakePosterStill(poster: Bitmap, w: Int, h: Int): Bitmap {
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    val field = softField(poster)
    canvas.drawBitmap(field, null, Rect(0, 0, w, h), paint)
    field.recycle()
    // Dark enough that the poster, not its echo, is what you look at.
    canvas.drawColor(0x73000000)
    val pw = (h * poster.width / poster.height.toFloat()).roundToInt().coerceIn(1, w)
    val left = (w - pw) / 2
    val right = left + pw
    val shadow = h * 0.12f
    val shade = Paint(Paint.DITHER_FLAG)
    shade.shader = LinearGradient(left - shadow, 0f, left.toFloat(), 0f, 0x00000000, 0x73000000, Shader.TileMode.CLAMP)
    canvas.drawRect(left - shadow, 0f, left.toFloat(), h.toFloat(), shade)
    shade.shader = LinearGradient(right.toFloat(), 0f, right + shadow, 0f, 0x73000000, 0x00000000, Shader.TileMode.CLAMP)
    canvas.drawRect(right.toFloat(), 0f, right + shadow, h.toFloat(), shade)
    canvas.drawBitmap(poster, null, Rect(left, 0, right, h), paint)
    return out
}

/** Builds a [bakePosterStill] tile of [width]x[height] px off the main thread; Coil caches it. */
internal class PosterStillTransformation(private val width: Int, private val height: Int) : Transformation {
    override val cacheKey: String = "poster-still-1-${width}x$height"

    override suspend fun transform(input: Bitmap, size: CoilSize): Bitmap = bakePosterStill(input, width, height).toHardware()

    override fun equals(other: Any?): Boolean = other is PosterStillTransformation && other.width == width && other.height == height

    override fun hashCode(): Int = 31 * width + height
}

private fun drawScrims(canvas: Canvas, w: Float, h: Float) {
    val sx = w / 1920f
    val sy = h / 1080f
    val paint = Paint(Paint.DITHER_FLAG)
    // Left: the title and synopsis sit here.
    paint.shader = LinearGradient(
        0f, 0f, w, 0f,
        intArrayOf(black(0.88f), black(0.66f), black(0.16f), black(0f)),
        floatArrayOf(0f, 0.30f, 0.56f, 0.72f),
        Shader.TileMode.CLAMP,
    )
    canvas.drawRect(0f, 0f, w, h, paint)
    // Bottom: the rows stand on black.
    paint.shader = LinearGradient(
        0f, 0f, 0f, h,
        intArrayOf(black(0f), black(0.62f), black(1f), black(1f)),
        floatArrayOf(0.36f, 0.52f, 0.64f, 1f),
        Shader.TileMode.CLAMP,
    )
    canvas.drawRect(0f, 0f, w, h, paint)
    // Top-right corner, behind the clock: an ellipse through the corner of a 900x420 box.
    val corner = RadialGradient(0f, 0f, 1f, intArrayOf(black(0.6f), black(0f)), floatArrayOf(0f, 0.7f), Shader.TileMode.CLAMP)
    corner.setLocalMatrix(
        Matrix().apply {
            setScale(900f * sx * SQRT2, 420f * sy * SQRT2)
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
