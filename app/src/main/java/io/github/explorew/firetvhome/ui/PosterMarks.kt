package io.github.explorew.firetvhome.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp

/** One non-focusable image inside the poster's existing clip and focus animation. */
@Composable
internal fun BoxScope.PosterMarks(watched: Boolean, favorite: Boolean) {
    val mark = when {
        watched && favorite -> Mark.BOTH
        watched -> Mark.WATCHED
        favorite -> Mark.FAVORITE
        else -> return
    }
    Image(
        bitmap = mark.image,
        contentDescription = mark.label,
        modifier = Modifier.align(Alignment.BottomEnd).size(28.dp, 56.dp),
        filterQuality = FilterQuality.Medium,
    )
}

private enum class Mark(val label: String) {
    WATCHED("已看"), FAVORITE("已收藏"), BOTH("已看，已收藏");

    // Rasterize the soft contrast behind the strokes only once per state, shared by all posters.
    val image by lazy { render().asImageBitmap() }

    private fun render(): Bitmap {
        // A 56 × 112 px corner at 1080p. Supersample so the outline stays smooth under focus zoom.
        val scale = 3
        val bitmap = Bitmap.createBitmap(56 * scale, 112 * scale, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(scale.toFloat(), scale.toFloat())
        val both = this == BOTH
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // Feather into the artwork without a visible badge edge, even on pale covers.
        canvas.save()
        canvas.translate(51f, if (both) 84f else 106f)
        canvas.scale(48f, if (both) 78f else 54f)
        paint.shader = RadialGradient(
            0f, 0f, 1f, intArrayOf(0x7A000000, 0x52000000, 0),
            floatArrayOf(0f, .46f, 1f), Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(0f, 0f, 1f, paint)
        canvas.restore()

        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = 0xEDFFFFFF.toInt()
        val centerX = 37.5f
        if (this != FAVORITE) {
            val y = if (both) 66.5f else 92f
            val span = 16.3f
            val check = Path().apply {
                moveTo(centerX - .5f * span, y - .015f * span)
                lineTo(centerX - .146f * span, y + .33f * span)
                lineTo(centerX + .5f * span, y - .34f * span)
            }
            paint.strokeWidth = 3.25f
            paint.setShadowLayer(2.6f, 0f, 1.1f, 0x7D000000)
            canvas.drawPath(check, paint)
        }
        if (this != WATCHED) {
            val heart = Path().apply {
                moveTo(0f, 10.1f)
                cubicTo(-1.2f, 9.35f, -11.8f, 2f, -11.8f, -4.4f)
                cubicTo(-11.8f, -10.8f, -4.3f, -13.05f, 0f, -7.35f)
                cubicTo(4.3f, -13.05f, 11.8f, -10.8f, 11.8f, -4.4f)
                cubicTo(11.8f, 2f, 1.2f, 9.35f, 0f, 10.1f)
                close()
            }
            canvas.translate(centerX, 91.5f)
            canvas.scale(18.5f / 23f, 18.5f / 23f)
            paint.strokeWidth = 2.75f
            paint.setShadowLayer(3f, 0f, 1.2f, 0x80000000.toInt())
            canvas.drawPath(heart, paint)
        }
        return bitmap
    }
}
