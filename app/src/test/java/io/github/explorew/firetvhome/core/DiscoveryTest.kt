package io.github.explorew.firetvhome.core

import io.github.explorew.firetvhome.art.MovieVotes
import io.github.explorew.firetvhome.emby.EmbyClient
import io.github.explorew.firetvhome.emby.EmbyItem
import io.github.explorew.firetvhome.emby.UserData
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryTest {
    private fun movie(id: Long) = EmbyItem(
        id.toString(), "样片", "Movie", providerIds = mapOf("TmDb" to id.toString()), locationType = "FileSystem",
    )

    @Test
    fun gatesBothSourcesAndPreservesRankEvenIfTheServerIgnoresFilters() = runBlocking {
        val hit = EmbyClient.json.decodeFromString<MovieVotes>(
            """{"id":1,"vote_average":7.5,"vote_count":500,"genre_ids":[18,28],"other":true}""",
        )
        val votes = listOf(
            hit.copy(count = 499), hit.copy(average = 7.499), hit.copy(adult = true),
            hit.copy(genres = listOf(28)), hit, hit.copy(id = 2), hit.copy(id = 3),
            hit.copy(id = 4), hit.copy(id = 5), hit.copy(id = 6), hit.copy(id = 7), hit,
        )
        val results = mutableListOf<DiscoveryEntry>()
        Discovery.load(
            DiscoveryBoard.DRAMA, setOf("7"), { votes }, { ids ->
                assertEquals((1L..7L).toList(), ids)
                listOf(
                    movie(2), movie(1), movie(789), movie(4).copy(type = "Series"),
                    movie(1).copy(id = "favorite", userData = UserData(isFavorite = true)),
                    movie(3).copy(sourceCount = 0), movie(5).copy(virtual = true),
                    movie(6).copy(locationType = null), movie(7),
                )
            }, { results.addAll(it) },
        )
        assertEquals(listOf(5, 6), results.map { it.rank })
        assertEquals(listOf("favorite", "2"), results.map { it.item.id })
        assertEquals(7.5, results.first().score!!, 0.0)
    }

    @Test
    fun publishesOnlyAppendOnlyBatchesAndStopsAtOneHundred() = runBlocking {
        val sizes = mutableListOf<Int>()
        val batches = mutableListOf<List<DiscoveryEntry>>()
        Discovery.load(
            DiscoveryBoard.MOVIES, emptySet(),
            { page -> List(20) { MovieVotes((page - 1) * 20 + it + 1L, 8.1, 2000) } },
            { ids -> sizes.add(ids.size); ids.reversed().map(::movie) },
            { batches.add(it) },
        )
        assertEquals(listOf(20, 40, 40), sizes)
        assertEquals(listOf(20, 60, 100), batches.map { it.size })
        for (batch in batches) assertEquals(batches.last().take(batch.size), batch)
        assertEquals(100, batches.last().last().rank)
    }

    @Test
    fun shortPageFlushesThePreviousPageAndDoesNotRequestMore() = runBlocking {
        val seen = mutableListOf<Int>()
        Discovery.load(
            DiscoveryBoard.MOVIES, emptySet(),
            { p -> List(if (p < 3) 20 else 0) { MovieVotes((p - 1) * 20 + it + 1L, 8.0, 500) } },
            { it.map(::movie) }, { seen.add(it.size) },
        )
        assertEquals(listOf(20, 40), seen)
    }

    @Test
    fun filterKeepsTheOriginalPositionsAndRequiresKnownUnwatchedStatus() {
        val entry = DiscoveryEntry(movie(1), 42)
        assertFalse(DiscoveryFilter.UNWATCHED.includes(entry))
        val watched = entry.copy(item = movie(1).copy(userData = UserData(played = true, isFavorite = true)))
        val unwatched = entry.copy(item = movie(2).copy(userData = UserData()), rank = 67)
        val items = listOf(watched, unwatched)
        assertEquals(42, items.filter(DiscoveryFilter.FAVORITES::includes).single().rank)
        assertEquals(67, items.filter(DiscoveryFilter.UNWATCHED::includes).single().rank)
    }

    @Test
    fun viewportTracksReversalsAndIncompleteFinalRowsWithoutSkipping() {
        var top = 0
        val positions = listOf(0, 4, 8, 4, 0, 4, 8, 12, 8, 4, 0)
        assertEquals(listOf(0, 0, 1, 1, 0, 0, 1, 2, 2, 1, 0), positions.map {
            top = Discovery.firstRow(top, it, 13)
            top
        })
        for (count in 1..100) for (index in 0 until count) {
            for (from in listOf(0, 1, 23)) {
                val first = Discovery.firstRow(from, index, count)
                assertTrue(index / 4 in first..first + 1)
                assertTrue(first == 0 || (first + 1) * 4 < count)
            }
        }
        assertEquals(0, Discovery.firstRow(6, 24, 0))
    }
}
