package io.github.explorew.firetvhome.art

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtRulesTest {
    private fun image(path: String?, language: String? = null, width: Int = 1920, height: Int = 1080, votes: Double = 5.0) =
        TmdbImage(path = path, width = width, height = height, language = language, voteAverage = votes, voteCount = 10)

    // ---- matching ---------------------------------------------------------------------------

    @Test
    fun usesEmbysTmdbIdForMoviesAndShows() {
        assertEquals(TmdbRef(TmdbRef.Kind.MOVIE, 603), tmdbRefOf("Movie", mapOf("Tmdb" to "603", "Imdb" to "tt0133093")))
        assertEquals(TmdbRef(TmdbRef.Kind.TV, 1399), tmdbRefOf("Series", mapOf("tmdb" to " 1399 ")))
        // An episode's own TMDb id is an episode id, not the show's.
        assertNull(tmdbRefOf("Episode", mapOf("Tmdb" to "63056")))
        assertNull(tmdbRefOf("Movie", mapOf("Tmdb" to "abc")))
        assertNull(tmdbRefOf("Movie", emptyMap()))
    }

    @Test
    fun externalIdsAreCheckedBeforeUse() {
        assertEquals(listOf("tt0133093" to "imdb_id"), externalIdsOf(TmdbRef.Kind.MOVIE, mapOf("Imdb" to "tt0133093", "Tvdb" to "1")))
        assertEquals(
            listOf("tt0944947" to "imdb_id", "121361" to "tvdb_id"),
            externalIdsOf(TmdbRef.Kind.TV, mapOf("IMDB" to "tt0944947", "Tvdb" to "121361")),
        )
        assertEquals(emptyList<Pair<String, String>>(), externalIdsOf(TmdbRef.Kind.TV, mapOf("Imdb" to "../x", "Tvdb" to "12a")))
    }

    @Test
    fun findFallsBackToAnEpisodesShow() {
        val episodeOnly = TmdbFindResult(episodes = listOf(TmdbTitle(id = 63056, showId = 1399)))
        assertEquals(TmdbRef(TmdbRef.Kind.TV, 1399), refFromFind(TmdbRef.Kind.TV, episodeOnly))
        assertNull(refFromFind(TmdbRef.Kind.MOVIE, episodeOnly))
    }

    @Test
    fun searchTakesOnlyAClearMatch() {
        val hits = listOf(
            TmdbTitle(id = 1, title = "奥德赛", originalTitle = "The Odyssey", releaseDate = "2026-07-17"),
            TmdbTitle(id = 2, title = "奥德赛", originalTitle = "Odyssey", releaseDate = "1997-05-18"),
        )
        // Same name, year within one.
        assertEquals(TmdbRef(TmdbRef.Kind.MOVIE, 1), pickSearchHit(TmdbRef.Kind.MOVIE, hits, "奥德赛", 2025))
        assertEquals(TmdbRef(TmdbRef.Kind.MOVIE, 2), pickSearchHit(TmdbRef.Kind.MOVIE, hits, "奥德赛", 1997))
        // Matching an original title, ignoring case and punctuation.
        assertEquals(TmdbRef(TmdbRef.Kind.MOVIE, 1), pickSearchHit(TmdbRef.Kind.MOVIE, hits, "the odyssey!", 2026))
        // No year: the name must match, and the first such hit wins.
        assertEquals(TmdbRef(TmdbRef.Kind.MOVIE, 1), pickSearchHit(TmdbRef.Kind.MOVIE, hits, "奥德赛", null))
        // A different name is taken only when it's the one hit in that year.
        val one = listOf(TmdbTitle(id = 9, name = "Yes, Minister", firstAirDate = "1980-02-25"))
        assertEquals(TmdbRef(TmdbRef.Kind.TV, 9), pickSearchHit(TmdbRef.Kind.TV, one, "是，大臣", 1980))
        assertNull(pickSearchHit(TmdbRef.Kind.TV, one, "是，大臣", null))
        assertNull(pickSearchHit(TmdbRef.Kind.TV, one, "是，大臣", 1990))
        assertNull(pickSearchHit(TmdbRef.Kind.MOVIE, hits, "   ", 2026))
    }

    // ---- choosing a backdrop ------------------------------------------------------------------

    @Test
    fun reservesTextlessArtForTheHeroAndPrefersChineseCovers() {
        val images = listOf(image("/en.jpg", "en"), image("/zh.jpg", "zh"), image("/none.jpg", null), image("/ja.jpg", "ja"))
        assertEquals("/none.jpg", pickBackdrop(images)?.path)
        assertNull(pickBackdrop(images.filter { it.path != "/none.jpg" }))
        assertEquals("/zh.jpg", pickCardCover(images, "/none.jpg"))
        assertEquals("/en.jpg", pickCardCover(images.filter { it.language != "zh" }, null))
        assertEquals("/ja.jpg", pickCardCover(images.takeLast(1), null))
        assertEquals("/none.jpg", pickBackdrop(listOf(image("/en.jpg", "en"), image("/none.jpg", "xx")))?.path)
    }

    @Test
    fun bigEnoughBeatsVotesAndVotesBreakTies() {
        val images = listOf(
            image("/small.jpg", width = 1000, height = 562, votes = 9.0),
            image("/big.jpg", width = 3840, height = 2160, votes = 5.0),
            image("/better.jpg", width = 1920, height = 1080, votes = 6.0),
        )
        assertEquals("/better.jpg", pickBackdrop(images)?.path)
    }

    @Test
    fun prefersUsableFullHdWithoutSacrificingTextlessArt() {
        val hd = image("/hd.jpg", width = 1280, height = 720, votes = 9.0)
        val uhd = image("/uhd.jpg", width = 3840, height = 2160, votes = 10.0)
        val full = image("/full.jpg", votes = 8.0)
        assertEquals(full, pickBackdrop(listOf(hd, uhd, full)))
        assertEquals(hd, pickBackdrop(listOf(hd, full.copy(language = "zh"))))
    }

    @Test
    fun originalsAreBoundedAndOnlyForLargeSurfaces() {
        assertEquals("original", tmdbSize(1920, 1920))
        assertEquals("original", tmdbSize(1920, 2560))
        assertEquals("w1280", tmdbSize(1920, 3840))
        assertEquals("w1280", tmdbSize(1920, 1280))
        assertEquals("w1280", tmdbSize(1280, 1920))
        assertEquals("w780", tmdbSize(448, 1920))
        val legacy = ArtEntry.decode("F|1|movie:1|/f.jpg")!!
        assertEquals(0, legacy.sourceWidth)
        val updated = legacy.copy(sourceWidth = 1920)
        assertEquals(updated, ArtEntry.decode(updated.encode()))
        assertEquals(legacy, ArtEntry.decode(legacy.encode() + "|invalid"))
    }

    @Test
    fun coverExcludesTheHeroAndRejectsUnlabelledStillsEvenWithBetterVotes() {
        val hero = image("/hero.jpg", votes = 10.0)
        val other = image("/scene.jpg", width = 1280, height = 720, votes = 8.0)
        val choices = listOf(
            hero, hero.copy(language = "zh"), image("/text.jpg", "zh", votes = 9.0),
            image("/portrait.jpg", "zh", width = 1080, height = 1920, votes = 10.0),
            image("/../bad.jpg", "zh", votes = 10.0), image("/less.jpg", "zh", votes = 5.0), other,
        )
        assertEquals(hero, pickBackdrop(choices))
        assertEquals("/text.jpg", pickCardCover(choices, "/hero.jpg"))
        assertEquals("/text.jpg", pickCardCover(choices.reversed(), "/hero.jpg"))
        assertNull(pickCardCover(listOf(hero, other, image("/blank.jpg", "xx")), "/hero.jpg"))
    }

    @Test
    fun smallerTitledArtCanStandAloneWithoutBeingStretchedOverTheHero() {
        val ref = TmdbRef(TmdbRef.Kind.MOVIE, 1)
        val cover = image("/cover.jpg", "ja", 640, 360)
        val entry = ArtEntry.fromImages(42, ref, listOf(cover))!!
        assertNull(entry.path)
        assertEquals(cover.path, entry.cardPath)
        assertEquals(entry, ArtEntry.decode(entry.encode()))
        assertNull(ArtEntry.fromImages(42, ref, listOf(cover.copy(width = 639), cover.copy(height = 300))))
        assertNull(ArtEntry.decode("F|42|movie:1|-|0|cover:-"))
        assertNull(ArtEntry.decode("F|42|movie:1|-|0|cover:/../bad.jpg"))
    }

    @Test
    fun aLegacyHeroWithLetteringCanMoveToTheCard() {
        val ref = TmdbRef(TmdbRef.Kind.MOVIE, 1)
        val old = ArtEntry.found(1, ref, "/title.jpg", 1920)
        val images = listOf(image("/title.jpg", "en"), image("/new.jpg", width = 1280, height = 720))
        val entry = ArtEntry.fromImages(42, ref, images, old)!!
        assertEquals("/new.jpg", entry.path)
        assertEquals(1280, entry.sourceWidth)
        assertEquals("/title.jpg", entry.cardPath)
        assertEquals(1L, entry.at)
        assertEquals(old.copy(cardChecked = true), ArtEntry.fromImages(42, ref, emptyList(), old))
    }

    @Test
    fun onlyVisibleWideCardsUpgradeOldRecordsAndKeepTheHero() {
        val legacy = ArtEntry.decode("F|123|movie:1|/hero.jpg|1920")!!
        assertEquals(CacheUse.SHOW, cacheUse(legacy, 456))
        assertEquals(CacheUse.ADD_CARD, cacheUse(legacy, 456, visibleWideCard = true))
        for (oldCard in listOf("/scene.jpg", "-", "cover:/hero.jpg", "cover:https://example.com/a.jpg")) {
            assertEquals(legacy, ArtEntry.decode(legacy.encode() + "|" + oldCard))
        }
        val upgraded = ArtEntry.fromImages(456, legacy.ref!!, listOf(image("/new.jpg", "zh"), image("/hero.jpg")), legacy)!!
        assertEquals(legacy.copy(cardPath = "/new.jpg", cardChecked = true), upgraded)
        assertEquals(upgraded, ArtEntry.decode(upgraded.encode()))
        assertEquals(CacheUse.SHOW, cacheUse(upgraded, 456, visibleWideCard = true))
        assertEquals(CacheUse.SHOW_AND_REFRESH, cacheUse(upgraded, 123 + ArtCachePolicy.FRESH_MS, true))
        assertEquals(legacy, ArtEntry.decode(legacy.encode() + "|/hero.jpg"))
        assertEquals(legacy, ArtEntry.decode(legacy.encode() + "|https://example.com/other.jpg"))
    }

    @Test
    fun oneStillNeedsNoRepeatLookupEvenOnAnOlderCacheWithoutWidth() {
        val old = ArtEntry.decode("F|1|tv:1|/only.jpg")!!
        val entry = ArtEntry.fromImages(2, old.ref!!, listOf(image("/only.jpg")), old)!!
        assertNull(entry.cardPath)
        assertTrue(entry.cardChecked)
        assertEquals(entry, ArtEntry.decode(entry.encode()))
        assertEquals(CacheUse.SHOW, cacheUse(entry, 2, visibleWideCard = true))
    }

    @Test
    fun refusesOddShapesTinyImagesAndUnsafePaths() {
        assertNull(pickBackdrop(listOf(image("/tall.jpg", width = 1000, height = 1500), image("/tiny.jpg", width = 780, height = 439))))
        assertNull(pickBackdrop(listOf(image("https://evil.example/a.jpg"), image("/../a.jpg"), image(null), image("/a.svg"))))
        assertTrue(isSafeImagePath("/kqjL17yufvn9OVLyXYpvtyrFfak.jpg"))
        assertFalse(isSafeImagePath("/a.jpg?x=1"))
    }

    @Test
    fun asksForTheSmallestSizeThatCovers() {
        assertEquals("https://image.tmdb.org/t/p/w300/a.jpg", tmdbImageUrl("/a.jpg", 280))
        assertEquals("https://image.tmdb.org/t/p/w780/a.jpg", tmdbImageUrl("/a.jpg", 552))
        assertEquals("https://image.tmdb.org/t/p/w1280/a.jpg", tmdbImageUrl("/a.jpg", 1280))
        assertEquals("https://image.tmdb.org/t/p/w1280/a.jpg", tmdbImageUrl("/a.jpg", 1920))
    }

    // ---- keys ----------------------------------------------------------------------------------

    @Test
    fun acceptsBothKeyFormsAndNothingElse() {
        val token = "eyJhbGciOiJIUzI1NiJ9." + "a".repeat(120) + ".signature_part-1"
        val v4 = TmdbKey.parse("Bearer $token\n")
        assertEquals(true, v4?.bearer)
        assertEquals(token, v4?.value)
        val v3 = TmdbKey.parse("  0123456789abcdef0123456789ABCDEF ")
        assertEquals(false, v3?.bearer)
        assertNull(TmdbKey.parse("API 密钥"))
        assertNull(TmdbKey.parse("eyJhbGciOiJIUzI1NiJ9.short"))
        assertNull(TmdbKey.parse("0123456789abcdef"))
        assertFalse(v4.toString().contains("eyJ"))
    }

    // ---- keeping answers -----------------------------------------------------------------------

    @Test
    fun entriesSurviveARoundTrip() {
        val found = ArtEntry.found(1_000L, TmdbRef(TmdbRef.Kind.TV, 1399), "/a.jpg")
        assertEquals("F|1000|tv:1399|/a.jpg", found.encode())
        assertEquals(found, ArtEntry.decode(found.encode()))
        val noArt = ArtEntry.noArt(5L, TmdbRef(TmdbRef.Kind.MOVIE, 1))
        assertEquals(noArt, ArtEntry.decode(noArt.encode()))
        assertEquals(ArtEntry.unmatched(7L), ArtEntry.decode("U|7"))
        assertNull(ArtEntry.decode("F|1|tv:1|https://evil.example/a.jpg"))
        assertNull(ArtEntry.decode("F|x|tv:1|/a.jpg"))
        assertNull(ArtEntry.decode("garbage"))
    }

    @Test
    fun legacyMissesAreRetriedOnceWhenNeededForACover() {
        val old = ArtEntry.decode("N|5|movie:1")!!
        assertEquals(CacheUse.SKIP, cacheUse(old, 6))
        assertEquals(CacheUse.LOOK_UP, cacheUse(old, 6, visibleWideCard = true))
        val updated = ArtEntry.noArt(6, old.ref!!)
        assertEquals(CacheUse.SKIP, cacheUse(ArtEntry.decode(updated.encode()), 7, visibleWideCard = true))
    }

    @Test
    fun cachePolicy() {
        val day = 24L * 3600 * 1000
        val now = 1_000 * day
        val ref = TmdbRef(TmdbRef.Kind.MOVIE, 1)
        assertEquals(CacheUse.LOOK_UP, cacheUse(null, now))
        assertEquals(CacheUse.SHOW, cacheUse(ArtEntry.found(now - 29 * day, ref, "/a.jpg"), now))
        assertEquals(CacheUse.SHOW_AND_REFRESH, cacheUse(ArtEntry.found(now - 31 * day, ref, "/a.jpg"), now))
        assertEquals(CacheUse.LOOK_UP, cacheUse(ArtEntry.found(now - 181 * day, ref, "/a.jpg"), now))
        assertEquals(CacheUse.SKIP, cacheUse(ArtEntry.noArt(now - 2 * day, ref), now))
        assertEquals(CacheUse.LOOK_UP, cacheUse(ArtEntry.noArt(now - 4 * day, ref), now))
        assertEquals(CacheUse.SKIP, cacheUse(ArtEntry.unmatched(now - 6 * day), now))
        assertEquals(CacheUse.LOOK_UP, cacheUse(ArtEntry.unmatched(now - 8 * day), now))
        // The clock went backwards.
        assertEquals(CacheUse.LOOK_UP, cacheUse(ArtEntry.found(now + day, ref, "/a.jpg"), now))
    }
}
