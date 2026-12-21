package io.github.explorew.firetvhome.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.unit.IntSize
import app.cash.paparazzi.Paparazzi
import io.github.explorew.firetvhome.ui.BackdropSize.FULL_HD
import io.github.explorew.firetvhome.ui.BackdropSize.HD
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BackdropTest {
    @get:Rule val paparazzi = Paparazzi()

    @Test fun detailArtKeepsTheLowerThirdAndShadesTheWords() {
        val src = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        src.eraseColor(Color.WHITE)
        val detail = bakeDetailArt(src, FULL_HD, false)
        assertEquals(1920, detail.width)
        assertEquals(1080, detail.height)
        assertTrue(Color.red(detail.getPixel(1510, 760)) > 80)
        assertTrue(Color.red(detail.getPixel(130, 760)) < 45)
        assertTrue(Color.red(detail.getPixel(1510, 1050)) < 40)
        assertEquals(1280, bakeDetailArt(src, HD, false).width)
    }

    @Test fun surfaceAndMemoryLimitTheRequest() {
        assertEquals(HD, backdropSize(IntSize(1280, 720), lowRam = false))
        assertEquals(HD, backdropSize(IntSize(1920, 1080), lowRam = true))
        assertEquals(FULL_HD, backdropSize(IntSize(1920, 1080), lowRam = false))
        assertEquals(FULL_HD, backdropSize(IntSize(3840, 2160), lowRam = false))
    }

    @Test fun sharpDetailSurvivesOnAFullHdSurface() {
        // A fine pattern at the right of the picture. Going through 720p first
        // would merge adjacent columns. Sample far from the clock and fades.
        val src = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        src.eraseColor(Color.BLACK)
        for (x in 1200 until 1250) {
            for (y in 400 until 420) {
                if (x % 5 < 2) src.setPixel(x, y, Color.WHITE)
            }
        }
        val frame = bakeBackdrop(src, FULL_HD, colorField = false)
        assertEquals(Bitmap.Config.ARGB_8888, frame.config)
        assertEquals(1536, frame.width)
        assertEquals(720, frame.height)
        assertTrue(frame.byteCount <= 1536 * 720 * 4)
        for (x in 960 until 1000 step 4) {
            assertTrue(Color.red(frame.getPixel(x, 270)) > 210)
            assertTrue(Color.red(frame.getPixel(x + 2, 270)) < 45)
        }
    }

    @Test fun compactFrameKeepsItsDetailAndFadesToBlackBeforeTheEdges() {
        val src = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        src.eraseColor(Color.WHITE)
        val frame = bakeBackdrop(src, FULL_HD, colorField = false)
        assertEquals(1280, frame.width)
        assertEquals(600, frame.height)
        assertTrue(Color.red(frame.getPixel(0, 260)) < 3)
        assertTrue(Color.red(frame.getPixel(250, 260)) < 110)
        assertTrue(Color.red(frame.getPixel(900, 260)) > 245)
        assertEquals(Color.BLACK, frame.getPixel(900, frame.height - 1))
        assertEquals(1024, bakeBackdrop(src, HD, colorField = false).width)
        assertEquals(1024, bakeBackdrop(src, FULL_HD, colorField = true).width)
    }
}
