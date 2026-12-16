package io.github.explorew.firetvhome

import io.github.explorew.firetvhome.emby.EmbyItem
import io.github.explorew.firetvhome.emby.UserData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RowEditsTest {
    private fun item(id: String, series: String? = null, fav: Boolean = false) =
        EmbyItem(id = id, name = id, type = if (series != null) "Episode" else "Movie", seriesId = series, userData = UserData(isFavorite = fav))

    private val rows = listOf(
        MediaRow(RowKind.RESUME, "继续观看", listOf(item("a"), item("e1", series = "s1"))),
        MediaRow(RowKind.NEXT_UP, "下一集", listOf(item("e2", series = "s2"))),
        MediaRow(RowKind.RECOMMENDED, "推荐", listOf(item("r1"), item("e3", series = "s1"), item("s1"))),
        MediaRow(RowKind.LATEST, "最新", listOf(item("l1"), item("a"))),
    )

    @Test
    fun favoritingCreatesTheRowAfterResumeAndNextUp() {
        val out = RowEdits.setFavorite(rows, item("r1"), favorite = true)
        assertEquals(listOf(RowKind.RESUME, RowKind.NEXT_UP, RowKind.FAVORITES, RowKind.RECOMMENDED, RowKind.LATEST), out.map { it.kind })
        assertEquals(listOf("r1"), out[2].items.map { it.id })
        assertTrue(out.first { it.kind == RowKind.RECOMMENDED }.items.first { it.id == "r1" }.isFavorite)
    }

    @Test
    fun favoritingAgainMovesToFrontWithoutDuplicates() {
        val once = RowEdits.setFavorite(RowEdits.setFavorite(rows, item("a"), true), item("l1"), true)
        val twice = RowEdits.setFavorite(once, item("a"), true)
        assertEquals(listOf("a", "l1"), twice.first { it.kind == RowKind.FAVORITES }.items.map { it.id })
        // Every copy of "a" is marked, in every row.
        assertTrue(twice.flatMap { it.items }.filter { it.id == "a" }.all { it.isFavorite })
    }

    @Test
    fun unfavoritingTheLastItemRemovesTheRow() {
        val withFav = RowEdits.setFavorite(rows, item("a"), true)
        val out = RowEdits.setFavorite(withFav, item("a"), false)
        assertFalse(out.any { it.kind == RowKind.FAVORITES })
        assertFalse(out.flatMap { it.items }.any { it.isFavorite })
    }

    @Test
    fun markingPlayedLeavesContinueNextUpAndRecommended() {
        val out = RowEdits.setPlayed(rows, item("a"), played = true)
        assertEquals(listOf("e1"), out.first { it.kind == RowKind.RESUME }.items.map { it.id })
        // Still listed under "latest", now marked watched.
        assertTrue(out.first { it.kind == RowKind.LATEST }.items.first { it.id == "a" }.userData!!.played)
        val nextUpGone = RowEdits.setPlayed(rows, item("e2", series = "s2"), played = true)
        assertFalse(nextUpGone.any { it.kind == RowKind.NEXT_UP })
    }

    @Test
    fun dismissingAnEpisodeHidesTheWholeShowFromDiscoveryOnly() {
        val out = RowEdits.dismiss(rows, item("e3", series = "s1"))
        assertEquals(listOf("r1"), out.first { it.kind == RowKind.RECOMMENDED }.items.map { it.id })
        // "Continue watching" keeps the user's own episode of that show.
        assertEquals(listOf("a", "e1"), out.first { it.kind == RowKind.RESUME }.items.map { it.id })
    }
}
