package io.github.explorew.firetvhome.core

import io.github.explorew.firetvhome.data.ChartFiles
import io.github.explorew.firetvhome.data.ChartMatches
import io.github.explorew.firetvhome.data.Shelf
import io.github.explorew.firetvhome.data.chartGaps
import io.github.explorew.firetvhome.data.filtered
import io.github.explorew.firetvhome.data.reconcileChart
import io.github.explorew.firetvhome.emby.EmbyItem
import io.github.explorew.firetvhome.emby.UserData
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FilmChartTest {
    @get:Rule val temp = TemporaryFolder()
    private val ids = (1..250).map { FilmId("tt" + it.toString().padStart(7, '0'), it.toLong()) }
    private fun snapshot(date: String, keys: List<FilmId> = ids): String {
        val body = "charts-v1,imdb,$date,250\n" + keys.joinToString("\n", postfix = "\n") { "${it.imdb},${it.tmdb}" }
        return body + sha256(body) + "\n"
    }

    private fun movie(key: FilmId) = EmbyItem(
        key.tmdb.toString(), "样片", "Movie", locationType = "FileSystem",
        providerIds = mapOf("TMDb" to key.tmdb.toString(), "imdb" to key.imdb),
    )

    @Test fun datesAndRankAreBoundToTheContents() {
        val text = snapshot("2025-08-20")
        val chart = FilmChart.parse(MovieSource.IMDB, text)
        assertEquals(ids, chart.ids)
        assertEquals("2025-08-20", chart.date)
        for (bad in listOf(text.replace("2025", "2026"), text.dropLast(5), text + "extra",
            snapshot("2026-02-30"), snapshot("2025-08-20", ids.drop(1)),
            snapshot("2025-08-20", ids.drop(1) + ids[1]),
            snapshot("2025-08-20", ids.drop(1) + FilmId("https://invalid", 1)))) {
            assertTrue(runCatching { FilmChart.parse(MovieSource.IMDB, bad) }.isFailure)
        }
        assertTrue(runCatching { FilmChart.parse(MovieSource.DOUBAN, text) }.isFailure)
    }

    @Test fun importsSurviveRestartsDamagedTransfersAndDowngrades() {
        val src = temp.newFolder()
        val dest = temp.newFolder()
        val input = File(src, "imdb-v1.csv")
        val files = ChartFiles(dest, src)
        assertNull(files.chart(MovieSource.IMDB))
        input.writeText(snapshot("2025-08-20"))
        assertEquals(ids, files.chart(MovieSource.IMDB)?.ids)
        input.writeText(snapshot("2026-03-21", ids.reversed()))
        val updated = files.chart(MovieSource.IMDB)
        assertEquals(ids.last(), updated?.ids?.first())
        input.writeText(snapshot("2025-08-20"))
        assertEquals(updated, files.chart(MovieSource.IMDB))
        input.writeText("partial")
        assertEquals(updated, ChartFiles(dest, src).chart(MovieSource.IMDB))
        assertEquals(updated, ChartFiles(dest, null).chart(MovieSource.IMDB))
    }

    @Test fun batchesPreservePositionsAcrossGapsDuplicatesAndContradictions() = runBlocking {
        val chart = FilmChart.parse(MovieSource.IMDB, snapshot("2025-08-20"))
        val requests = mutableListOf<Int>()
        val updates = mutableListOf<List<DiscoveryEntry>>()
        val entries = chart.join(setOf("6"), query = { batch ->
            requests.add(batch.size)
            if (batch.first().tmdb != 1L) batch.reversed().map(::movie)
            else listOf(
                movie(ids[8]).copy(providerIds = mapOf("IMDB" to ids[8].imdb)),
                movie(ids[7]).copy(providerIds = mapOf("tmdb" to "8")),
                movie(ids[6]).copy(providerIds = mapOf("tmdb" to "7", "imdb" to ids[4].imdb)),
                movie(ids[5]), movie(ids[4]).copy(virtual = true), movie(ids[3]).copy(type = "Series"),
                movie(ids[2]).copy(providerIds = emptyMap()), movie(ids[1]).copy(sourceCount = 0),
                movie(ids[0]), movie(ids[0]).copy(id = "other", userData = UserData(isFavorite = true)),
            )
        }) { updates.add(it) }
        assertEquals(listOf(1, 8, 9), updates.first().map { it.rank })
        assertEquals("other", entries.first().item.id)
        assertEquals(250, entries.last().rank)
        assertEquals(233, entries.size)
        assertEquals(List(12) { 20 } + 10, requests)
        updates.forEach { assertEquals(it, entries.take(it.size)) }
    }

    @Test fun cappedProviderResponseSplitsAndRechecks() = runBlocking {
        val chart = FilmChart("unused","unused",ids.take(20))
        val batches = mutableListOf<Int>()
        val entries = chart.join(emptySet(), { page ->
            batches.add(page.size)
            if (page.size == 20) List(60) { movie(ids.first()) } else page.map(::movie)
        }) {}
        assertEquals(listOf(20,10,10), batches)
        assertEquals((1..20).toList(), entries.map { it.rank })
    }

    @Test fun genresKeepOrderAndUseOneShelfPerSource() {
        val shelf = Shelf(listOf("爱情", "剧情", "Romance", "愛情", "Science Fiction").mapIndexed { i, tag ->
            DiscoveryEntry(movie(ids[i]).copy(genres = listOf(tag)), i + 1)
        })
        val choice = Selection(MovieSource.DOUBAN, DiscoveryBoard.ROMANCE)
        assertEquals(Selection(MovieSource.DOUBAN), choice.key)
        assertEquals(listOf(1,3,4), shelf.filtered(choice).entries.map { it.rank })
        assertEquals(listOf(5), shelf.filtered(choice.copy(board = DiscoveryBoard.SCIENCE)).entries.map { it.rank })
        assertEquals(MovieSource.DOUBAN, MovieSource.LIBRARY.step(-1))
        assertEquals(MovieSource.LIBRARY, MovieSource.DOUBAN.step(1))
    }

    @Test fun chartGapsUseOnlyCompletedFullShelvesAndReturnOriginalPositions() {
        val all = Selection(MovieSource.IMDB)
        val omitted = setOf(1, 20, 21, 127, 250)
        val rows = ids.mapIndexed { i, key -> DiscoveryEntry(movie(key), i + 1) }.filterNot { it.rank in omitted }
        val done = Shelf(rows, completed = 100, chartDigest = "version")
        val shelves = mapOf(all to done, all.copy(board = DiscoveryBoard.ANIMATION) to done.copy(entries = rows.take(1)))
        assertEquals(listOf("chart IMDB digest=version matched=245 missing=1,20,21,127,250", "chart DOUBAN not-ready"),
            shelves.chartGaps())
        for (invalid in listOf(done.copy(loading = true), done.copy(error = "timeout"), done.copy(completed = null),
            done.copy(entries = rows + rows.first()), done.copy(entries = rows + rows.first().copy(rank = 251)))) {
            assertEquals("chart IMDB not-ready", mapOf(all to invalid).chartGaps().first())
        }
    }

    @Test fun refreshKeepsLiveEditsAndNewServerFlagsAndDropsHiddenMovies() {
        val old = ids.take(3).mapIndexed { i, key -> DiscoveryEntry(movie(key), i + 1) }
        val visible = old.map { if (it.rank == 1) it.copy(item = it.item.withUserData { it.copy(isFavorite = true) }) else it }
        val fresh = old.reversed().map { it.copy(item = it.item.withUserData { it.copy(played = true) }) }
        val result = reconcileChart(fresh, old, visible, setOf("3"))
        assertEquals(listOf(2, 1), result.map { it.rank })
        assertTrue(result.first().showWatched)
        assertTrue(result.last().item.isFavorite)
    }

    @Test fun matchesArePrivateToTheAccountAndEditsDoNotExtendExpiry() {
        val dir = temp.newFolder()
        val files = ChartFiles(dir, null)
        val matches = ChartMatches("a", 500, listOf(DiscoveryEntry(movie(ids.first()), 1)))
        for (src in listOf(MovieSource.DOUBAN, MovieSource.IMDB)) files.save("one",src,matches)
        files.edit("one", "1") { it.copy(played = true) }
        for (src in listOf(MovieSource.DOUBAN, MovieSource.IMDB)) {
            val saved = ChartFiles(dir, null).load("one",src)!!
            assertTrue(saved.entries.single().showWatched)
            assertTrue(saved.fresh(500))
            assertFalse(saved.fresh(500 + 86_400_000))
            assertFalse(saved.fresh(499))
            assertNull(files.load("two",src))
        }
    }
}
