package io.github.explorew.firetvhome.ui

import io.github.explorew.firetvhome.emby.EmbyItem
import io.github.explorew.firetvhome.emby.RemoteImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteArtTest {
    private fun image(url: String?, language: String? = null, width: Int? = 1920, height: Int? = 1080) =
        RemoteImage(provider = "TheMovieDb", url = url, width = width, height = height, language = language)

    @Test
    fun prefersTextlessThenChineseThenEnglish() {
        val images = listOf(
            image("https://image.tmdb.org/t/p/original/en.jpg", language = "en"),
            image("https://image.tmdb.org/t/p/original/zh.jpg", language = "zh"),
            image("https://image.tmdb.org/t/p/original/none.jpg", language = null),
        )
        assertEquals("https://image.tmdb.org/t/p/original/none.jpg", pickLandscape(images))
        assertEquals("https://image.tmdb.org/t/p/original/zh.jpg", pickLandscape(images.take(2)))
    }

    @Test
    fun keepsServerOrderWithinALanguage() {
        val images = listOf(
            image("https://image.tmdb.org/t/p/original/first.jpg"),
            image("https://image.tmdb.org/t/p/original/second.jpg"),
        )
        assertEquals("https://image.tmdb.org/t/p/original/first.jpg", pickLandscape(images))
    }

    @Test
    fun onlyTrustsTheProvidersImageHosts() {
        assertNull(pickLandscape(listOf(image("https://example.com/a.jpg"), image(null), image("file:///sdcard/a.jpg"))))
        assertEquals("https://assets.fanart.tv/fanart/movies/1/moviebackground/a.jpg",
            pickLandscape(listOf(image("http://assets.fanart.tv/fanart/movies/1/moviebackground/a.jpg"))))
        assertNull(trustedImageUrl("https://image.tmdb.org.evil.com/a.jpg"))
    }

    @Test
    fun skipsPortraitAndTinyImagesButTrustsUnknownSizes() {
        assertNull(pickLandscape(listOf(image("https://image.tmdb.org/t/p/original/p.jpg", width = 1000, height = 1500))))
        assertNull(pickLandscape(listOf(image("https://image.tmdb.org/t/p/original/s.jpg", width = 640, height = 360))))
        assertEquals("https://image.tmdb.org/t/p/original/u.jpg",
            pickLandscape(listOf(image("https://image.tmdb.org/t/p/original/u.jpg", width = null, height = null))))
    }

    @Test
    fun asksTmdbForTheSizeTheSlotNeeds() {
        val url = "https://image.tmdb.org/t/p/original/abc.jpg"
        assertEquals("https://image.tmdb.org/t/p/w780/abc.jpg", sizedArtUrl(url, 448))
        assertEquals("https://image.tmdb.org/t/p/w1280/abc.jpg", sizedArtUrl(url, 1280))
        assertEquals("https://image.tmdb.org/t/p/w300/abc.jpg", sizedArtUrl(url, 200))
        val fanart = "https://assets.fanart.tv/fanart/movies/1/moviebackground/a.jpg"
        assertEquals(fanart, sizedArtUrl(fanart, 448))
    }

    @Test
    fun episodesBorrowTheirSeriesArt() {
        assertEquals("s1", artKey(EmbyItem(id = "e1", type = "Episode", seriesId = "s1")))
        assertEquals("m1", artKey(EmbyItem(id = "m1", type = "Movie")))
    }
}
