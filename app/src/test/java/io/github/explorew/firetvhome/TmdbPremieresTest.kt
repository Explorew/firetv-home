package io.github.explorew.firetvhome

import io.github.explorew.firetvhome.art.SeriesVotes
import io.github.explorew.firetvhome.art.TmdbClient
import io.github.explorew.firetvhome.art.TmdbException
import io.github.explorew.firetvhome.art.TmdbKey
import io.github.explorew.firetvhome.core.Premieres
import io.github.explorew.firetvhome.core.TmdbPremieres
import io.github.explorew.firetvhome.emby.EmbyClient
import io.github.explorew.firetvhome.emby.EmbyItem
import io.github.explorew.firetvhome.emby.UserData
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class TmdbPremieresTest {
    private val now = 1_735_689_600_000L
    private val aired = "2024-12-28"
    private fun show(id: Int, score: Double? = null) = EmbyItem(
        "local-$id", "剧名", "Series", premiereDate = aired, rating = score,
        providerIds = mapOf("TMDb" to "$id"), imageTags = mapOf("Primary" to "tag"),
    )
    private fun first(id: String, season: Int) = EmbyItem(
        "episode-$id", type = "Episode", seriesId = id, seasonNumber = season, episodeNumber = 1,
        premiereDate = aired, locationType = "FileSystem", userData = UserData(),
    )

    @Test fun tinySamplesAndHeatCannotBypassGates() {
        val rank = TmdbPremieres::rank
        val best = SeriesVotes(1, 8.2, 1400)
        assertNull(rank(SeriesVotes(2, 10.0, 24, 90000.0)))
        assertNull(rank(SeriesVotes(3, 7.4, 9000, 90000.0)))
        assertNull(rank(SeriesVotes(4, 7.5, 25, 90000.0)))
        assertNull(rank(best.copy(adult = true)))
        assertNull(rank(best.copy(average = 11.0)))
        assertNull(rank(best.copy(average = Double.NaN)))
        assertNull(rank(SeriesVotes(5, 10.0, 499, 50000.0)))
        assertNotNull(rank(SeriesVotes(6, 7.5, 500)))
        assertTrue(rank(best)!! > rank(best.copy(count = 500))!!)
        val bonus = rank(best.copy(popularity = 999.0))!! - rank(best)!!
        assertTrue(bonus > 0 && bonus < 0.08)
        assertEquals(rank(best), rank(best.copy(popularity = Double.NaN)))
    }

    @Test fun matchesExactSeriesIncludesUnratedAndKeepsRealSeasonOpening() = runBlocking {
        val asked = mutableListOf<Long>()
        val ranking = TmdbPremieres(
            discover = { from, until, page ->
                assertEquals("2024-07-06", from)
                assertEquals("2025-01-01", until)
                assertEquals(1, page)
                listOf(SeriesVotes(1, 8.2, 1400), SeriesVotes(7, 9.9, 4))
            },
            library = { ids ->
                assertEquals(listOf(1L), ids)
                listOf(show(1), show(99, 10.0), show(1).copy(type = "Movie", id = "movie"))
            },
            details = {
                asked.add(it)
                when (it) {
                    2L -> SeriesVotes(2, 9.7, 4)
                    3L -> SeriesVotes(3, 8.1, 512)
                    4L -> SeriesVotes(4, 9.2, 500)
                    else -> error("Unexpected lookup")
                }
            },
            previous = setOf("local-2", "local-3"),
        )
        val actual = Premieres.select(now, emptySet(), { type, _, _ ->
            if (type == "Series") listOf(show(2, 9.7), show(4, 10.0))
            else listOf(EmbyItem("season", type = "Season", seriesId = "local-3", episodeNumber = 5, premiereDate = aired))
        }, { listOf(show(3, 7.0).copy(premiereDate = "2010-06-02")) },
            { id, season -> listOf(first(id, season)) }, ranking)
        assertEquals(listOf(3L, 4L, 2L), asked)
        assertEquals(listOf("local-4", "local-1", "local-3"), actual.items.map { it.seriesId })
        assertEquals(listOf(1, 1, 5), actual.items.map { it.seasonNumber })
        assertTrue(actual.stats.contains("floor=500 qualified=3 thousandPlus=1"))
        assertTrue(actual.stats.contains("retained=1"))
        assertFalse(actual.stats.contains("local-"))
        assertFalse(actual.stats.contains("剧名"))
    }

    @Test fun noBackfillBelowFiveHundredOnEitherPath() = runBlocking {
        val openingIds = mutableListOf<String>()
        val ranking = TmdbPremieres(
            { _, _, _ -> listOf(SeriesVotes(1, 10.0, 499), SeriesVotes(2, 7.5, 500)) },
            { ids -> assertEquals(listOf(2L), ids); listOf(show(2)) },
            { id -> SeriesVotes(id, 10.0, 499, 100000.0) },
        )
        val result = Premieres.select(now, emptySet(), { type, _, _ ->
            if (type == "Series") listOf(show(1, 10.0), show(4, 10.0).copy(providerIds = emptyMap()))
            else listOf(EmbyItem("season", type = "Season", seriesId = "local-3", episodeNumber = 4, premiereDate = aired))
        }, { listOf(show(3, 10.0)) }, { id, number ->
            openingIds.add(id)
            listOf(first(id, number))
        }, ranking)
        assertEquals(listOf("local-2"), openingIds)
        assertEquals(listOf("local-2"), result.items.map { it.seriesId })
    }

    @Test fun expandedSeasonSearchBatchesParentsAndPreservesLookupLimit() = runBlocking {
        val batches = mutableListOf<Int>()
        var details = 0
        val ranking = TmdbPremieres({ _, _, _ -> emptyList() }, { emptyList() }, { id ->
            details++
            SeriesVotes(id, 8.1, if (id <= 2) 500 else 499)
        })
        val result = Premieres.select(now, emptySet(), { type, _, _ ->
            if (type == "Series") emptyList() else (1..120).map {
                EmbyItem("season-$it", type = "Season", seriesId = "local-$it", episodeNumber = 3, premiereDate = aired)
            }
        }, { ids ->
            batches.add(ids.size)
            ids.map { show(it.substringAfter("-").toInt(), 8.2) }
        }, { id, number -> listOf(first(id, number)) }, ranking)
        assertEquals(listOf(60, 60), batches)
        assertEquals(24, details)
        assertEquals(listOf(3, 3), result.items.map { it.seasonNumber })
    }

    @Test fun pageAndDetailBudgetsIgnoreDuplicatesAndNonSeries() = runBlocking {
        var pages = 0
        var lookups = 0
        val ranking = TmdbPremieres(
            { _, _, p -> pages++; (1..20).map { SeriesVotes((p - 1) * 20L + it, 8.0, 500) } },
            { ids -> assertEquals(40, ids.size); emptyList() },
            { lookups++; null },
        )
        ranking.newShows(aired, aired)
        ranking.fill(listOf(show(50).copy(type = "Episode"), show(40), show(41), show(41)) +
            (41..120).map { show(it) })
        assertEquals(2, pages)
        assertEquals(24, lookups)
        assertNull(ranking.score(show(41, 10.0)))
        assertNotNull(ranking.score(show(40)))
    }

    @Test fun lookupFailureCannotReplaceCacheWithPartialList() = runBlocking {
        val ranking = TmdbPremieres({ _, _, _ -> emptyList() }, { emptyList() }, {
            if (it == 1L) SeriesVotes(1, 8.0, 500) else error("offline")
        })
        val result = runCatching {
            Premieres.select(now, emptySet(), { type, _, _ ->
                if (type == "Series") listOf(show(1, 9.0), show(2, 8.0)) else emptyList()
            }, { emptyList() }, { _, _ -> fail("incomplete ranking"); emptyList() }, ranking)
        }
        assertEquals("offline", result.exceptionOrNull()?.message)
    }

    @Test fun migrationHidesOldRowsAndRefreshesImmediatelyWithoutMixingSources() {
        val row = MediaRow(RowKind.PREMIERES, Premieres.TITLE, listOf(first("show", 1)), matchedAt = now)
        assertTrue(Premieres.due(row, now, true))
        assertEquals(row, Premieres.merge(emptyList(), row, emptyList(), now).single())
        val legacy = row.copy(tmdbRanked = true)
        for (cached in listOf(row, legacy, legacy.copy(minTmdbVotes = 25))) {
            assertTrue(Premieres.due(cached, now, true))
            assertTrue(Premieres.merge(listOf(cached), cached, emptyList(), now, true).isEmpty())
        }
        val saved = EmbyClient.json.encodeToString(row.copy(tmdbRanked = true, minTmdbVotes = 500))
        val refreshed = EmbyClient.json.decodeFromString<MediaRow>(saved)
        assertEquals(listOf(refreshed), Premieres.merge(emptyList(), refreshed, emptyList(), now, true))
        assertFalse(Premieres.due(refreshed, now + Premieres.DAY - 1, true))
        assertTrue(Premieres.due(refreshed, now, false))
        assertTrue(Premieres.due(refreshed, now + Premieres.DAY, true))
    }

    @Test fun seriesApiReadsVotesIgnoresWrongIdsAndPropagatesThrottling() = runBlocking {
        val series = """{"id":12,"vote_count":200,"vote_average":8.1,"popularity":3.6,"name":"ignored"}"""
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            assertEquals("api.themoviedb.org", url.host)
            val path = url.encodedPath
            val body = if (path == "/3/discover/tv") {
                assertEquals("500", url.queryParameter("vote_count.gte"))
                assertEquals("7.5", url.queryParameter("vote_average.gte"))
                assertEquals(aired, url.queryParameter("first_air_date.gte"))
                """{"results":[$series]}"""
            } else {
                assertTrue(path.matches(Regex("/3/tv/[0-9]+")))
                series
            }
            val status = when (path) { "/3/tv/14" -> 404; "/3/tv/15" -> 429; else -> 200 }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("test")
                .body(body.toResponseBody()).build()
        }.build()
        val client = TmdbClient(TmdbKey.parse("a".repeat(32))!!, http)
        val tv = client.newSeries(aired, aired, 1, Premieres.MIN_SCORE, TmdbPremieres.MIN_VOTES).single()
        assertEquals(SeriesVotes(12, 8.1, 200, 3.6), tv)
        assertEquals(tv, client.seriesVotes(12))
        assertNull(client.seriesVotes(13))
        assertNull(client.seriesVotes(14))
        val failure = runCatching { client.seriesVotes(15) }.exceptionOrNull() as TmdbException
        assertEquals(TmdbException.Failure.BUSY, failure.failure)
    }
}
