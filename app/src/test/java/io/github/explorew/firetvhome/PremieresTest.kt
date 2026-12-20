package io.github.explorew.firetvhome

import io.github.explorew.firetvhome.core.Premieres
import io.github.explorew.firetvhome.emby.EmbyClient
import io.github.explorew.firetvhome.emby.EmbyItem
import io.github.explorew.firetvhome.emby.UserData
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class PremieresTest {
    private val now = 1_735_689_600_000L // 2025-01-01 UTC
    private val show = EmbyItem("s", "剧名", "Series", year = 2015, imageTags = mapOf("Primary" to "p"),
        rating = 8.3, premiereDate = "2015-08-25", genres = listOf("剧情"), userData = UserData(played = true))
    private val season = EmbyItem("season", type = "Season", seriesId = "s", episodeNumber = 3,
        premiereDate = "2024-12-28T00:00:00.0000000Z")
    private val first = EmbyItem("e", "开篇", "Episode", seriesId = "s", seasonNumber = 3, episodeNumber = 1,
        locationType = "FileSystem", userData = UserData(), premiereDate = "2024-12-28T00:00:00Z")
    private val fresh = show.copy(id = "new", premiereDate = "2024-12-29", rating = 7.5)

    private suspend fun pick(
        seasons: List<EmbyItem> = listOf(season),
        shows: List<EmbyItem> = emptyList(),
        hidden: Set<String> = emptySet(),
        parent: suspend (List<String>) -> List<EmbyItem> = { ids -> ids.map { show.copy(id = it) } },
        firsts: suspend (String, Int) -> List<EmbyItem> = { id, number ->
            listOf(first.copy(id = "ep-$id", seriesId = id, seasonNumber = number))
        },
    ) = Premieres.select(now, hidden, { type, start, end ->
        assertEquals("2024-01-03", start)
        assertEquals("2025-01-01", end)
        if (type == "Season") seasons else shows
    }, parent, firsts)

    @Test fun ratedParentCanReturnAfterWatchedOlderSeason() = runBlocking {
        val actual = pick(shows = listOf(fresh)).items
        assertEquals(listOf("s", "new"), actual.map { it.seriesId })
        assertEquals(listOf(3, 1), actual.map { it.seasonNumber })
        assertEquals("ep-s", actual.first().id)
        assertEquals(2024, actual.first().year)
        assertEquals("p", actual.first().seriesPrimaryImageTag)
        assertEquals(show.genres, actual.first().genres)
    }

    @Test fun skipSpecialsFutureOldReuploadsAndUnratedBeforeOpening() = runBlocking {
        val invalid = listOf(
            season.copy(episodeNumber = 0), season.copy(type = "Episode"),
            season.copy(premiereDate = "2025-01-02"), season.copy(premiereDate = "2023-10-10"),
            season.copy(premiereDate = "2024-02-31"), season.copy(premiereDate = null),
        )
        assertTrue(pick(invalid, listOf(show, fresh.copy(rating = 7.4))).items.isEmpty())
        assertEquals(0, pick(hidden = setOf("s")).checked)
        assertEquals(0, pick(parent = { listOf(show.copy(rating = null)) }).checked)
        assertTrue(pick(parent = { listOf(show.copy(rating = 7.1)) }).items.isEmpty())
    }

    @Test fun requireCorrectUnstartedPlayableFirstEpisode() = runBlocking {
        val invalid = listOf(
            first.copy(missing = true), first.copy(virtual = true), first.copy(placeholder = true),
            first.copy(locationType = "Offline"), first.copy(locationType = null), first.copy(sourceCount = 0),
            first.copy(userData = null), first.copy(userData = UserData(played = true)),
            first.copy(userData = UserData(playedPercentage = 0.2)),
            first.copy(userData = UserData(playbackPositionTicks = 1L)),
            first.copy(id = ""), first.copy(seriesId = "x"), first.copy(episodeNumber = 2),
            first.copy(seasonNumber = 1), first.copy(premiereDate = "2023-04-01"), first.copy(premiereDate = null),
            first.copy(premiereDate = "2024-12-18"), first.copy(premiereDate = "2025-01-02"),
        )
        for (bad in invalid) assertTrue(pick { _, _ -> listOf(bad) }.items.isEmpty())
        assertTrue(pick(hidden = setOf("e")) { _, _ -> listOf(first) }.items.isEmpty())
        assertEquals(1, pick { _, _ -> listOf(first.copy(locationType = null, sourceCount = 1)) }.items.size)
    }

    @Test fun boundCallsAndDeduplicateEditions() = runBlocking {
        val all = (1..20).map { season.copy(seriesId = "s$it") }
        var batches = 0
        val selected = pick(all, parent = { ids ->
            batches++
            ids.map { show.copy(id = it) }
        })
        assertEquals(1, batches)
        assertEquals(8, selected.items.size)
        assertEquals(8, selected.checked)
        assertEquals(12, pick(all) { _, _ -> emptyList() }.checked)
        val editions = pick(all, parent = { ids ->
            ids.map { show.copy(id = it, providerIds = mapOf("imdb" to "tt1234567")) }
        })
        assertEquals(1, editions.items.size)
        assertEquals(1, editions.checked)
    }

    @Test fun preferRecentBeforeHigherScoredOlderShowAndUseLatestSeason() = runBlocking {
        val older = fresh.copy(id = "old", premiereDate = "2024-04-26", rating = 9.9)
        val picked = pick(listOf(season.copy(episodeNumber = 2, premiereDate = "2024-05-12"), season),
            listOf(older, fresh)) { id, number ->
            listOf(first.copy(id = "ep-$id", seriesId = id, seasonNumber = number,
                premiereDate = if (id == "old") older.premiereDate else first.premiereDate))
        }
        assertEquals(listOf("s", "new", "old"), picked.items.map { it.seriesId })
        assertEquals(3, picked.items.first().seasonNumber)
    }

    @Test fun missingParentsOrNetworkFailureIsNotASuccessfulEmptyRefresh() = runBlocking {
        assertTrue(runCatching { pick(parent = { emptyList() }) }.isFailure)
        assertTrue(runCatching { pick { _, _ -> error("offline") } }.isFailure)
        assertTrue(pick(seasons = emptyList()).items.isEmpty())
    }

    @Test fun cacheRoundTripAndDailyInterval() {
        val row = MediaRow(RowKind.PREMIERES, Premieres.TITLE, listOf(first), matchedAt = now)
        val copy = EmbyClient.json.decodeFromString<MediaRow>(EmbyClient.json.encodeToString(row))
        assertEquals(row, copy)
        assertFalse(Premieres.due(copy, now + Premieres.DAY - 1))
        assertFalse(Premieres.due(row.copy(items = emptyList()), now + 1))
        assertTrue(Premieres.due(copy, now + Premieres.DAY))
        assertTrue(Premieres.due(copy, now - 1))
        assertTrue(Premieres.due(null, now))
        assertEquals(copy, Premieres.merge(emptyList(), copy, emptyList(), now + 2 * Premieres.DAY).single())
    }

    @Test fun oldCacheDoesNotFlashAndNewRowsRespectQueueAndDismissals() {
        val legacy = """[{"kind":"LATEST","title":"最近添加","items":[{"Id":"m"}]}]"""
        val old = EmbyClient.json.decodeFromString<List<MediaRow>>(legacy)
        assertTrue(Premieres.merge(old, old.first(), emptyList(), now).isEmpty())
        val row = MediaRow(RowKind.PREMIERES, Premieres.TITLE, listOf(first, first), matchedAt = now)
        assertEquals(listOf(first), Premieres.merge(old, row, emptyList(), now).single().items)
        val queue = listOf(MediaRow(RowKind.QUEUE, "待看", listOf(show)))
        assertEquals(queue, Premieres.merge(queue, row, emptyList(), now))
        assertTrue(Premieres.merge(old, row, listOf("s"), now).isEmpty())
        assertTrue(Premieres.merge(old, row, emptyList(), now + 3 * Premieres.DAY).isEmpty())
        assertTrue(RowEdits.dismiss(listOf(row), show).isEmpty())
        assertTrue(RowEdits.setPlayed(listOf(row), first, true).isEmpty())
    }
}
