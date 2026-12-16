package io.github.explorew.firetvhome.ui

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.palette.graphics.Palette as ColorPalette
import io.github.explorew.firetvhome.ui.Palette as AppPalette

/** The glow used when nothing with artwork is focused. */
val DefaultAmbient = Color(0xFF1B3A5C)

/**
 * Picks a tasteful dark accent colour from a piece of artwork. Works on a tiny
 * (48×27) software bitmap, so it costs well under a millisecond on a TV stick.
 */
@Composable
fun rememberAmbientColor(url: String?): State<Color> {
    val context = LocalContext.current
    val preview = url?.let { LocalPreviewImages.current?.get(it) }
    val previewColor = remember(preview) { preview?.let { ambientFrom(it.asAndroidBitmap()) } }
    var loaded by remember { mutableStateOf<Color?>(null) }

    LaunchedEffect(url, preview) {
        if (url == null || preview != null) {
            loaded = null
            return@LaunchedEffect
        }
        val request = ImageRequest.Builder(context)
            .data(url)
            .size(48, 27)
            .allowHardware(false)
            .memoryCacheKey("ambient:$url")
            .build()
        val result = context.imageLoader.execute(request) as? SuccessResult ?: return@LaunchedEffect
        val bitmap = (result.drawable as? BitmapDrawable)?.bitmap ?: return@LaunchedEffect
        loaded = withContext(Dispatchers.Default) { ambientFrom(bitmap) }
    }

    val target = previewColor ?: loaded ?: DefaultAmbient
    // Returned as State and read only inside drawBehind, so the 700 ms fade redraws the
    // background layer alone instead of recomposing the whole home screen every frame.
    return animateColorAsState(target, tween(700), label = "ambient")
}

private fun ambientFrom(bitmap: Bitmap): Color? = runCatching {
    val palette = ColorPalette.from(bitmap).maximumColorCount(12).generate()
    val swatch = palette.vibrantSwatch ?: palette.darkVibrantSwatch ?: palette.mutedSwatch ?: palette.dominantSwatch
    swatch?.rgb?.let(::tame)
}.getOrNull()

/** Clamps saturation and brightness so the glow never overpowers text. */
private fun tame(argb: Int): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(argb, hsv)
    hsv[1] = hsv[1].coerceIn(0.35f, 0.75f)
    hsv[2] = hsv[2].coerceIn(0.30f, 0.52f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

@Composable
fun AmbientBackground(color: Color, modifier: Modifier = Modifier) =
    AmbientBackground(rememberUpdatedState(color), modifier)

/** Dark base with a soft glow of [ambientState] from the top right and a faint echo bottom left. */
@Composable
fun AmbientBackground(ambientState: State<Color>, modifier: Modifier = Modifier) {
    Box(
        modifier.drawBehind {
            val ambient = ambientState.value
            drawRect(AppPalette.Background)
            drawRect(
                Brush.radialGradient(
                    colors = listOf(ambient.copy(alpha = 0.55f), ambient.copy(alpha = 0.18f), Color.Transparent),
                    center = Offset(size.width * 0.78f, size.height * 0.08f),
                    radius = size.width * 0.75f,
                ),
            )
            drawRect(
                Brush.radialGradient(
                    colors = listOf(ambient.copy(alpha = 0.16f), Color.Transparent),
                    center = Offset(size.width * 0.05f, size.height * 1.05f),
                    radius = size.width * 0.55f,
                ),
            )
        },
    )
}
