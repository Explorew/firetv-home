package io.github.explorew.firetvhome.core

import io.github.explorew.firetvhome.art.SeriesVotes
import io.github.explorew.firetvhome.art.tmdbRefOf
import io.github.explorew.firetvhome.emby.EmbyItem

/**
 * One refresh only. All joins use the series' TMDb id, never names or episode ids.
 * The public pages supply new shows even when Emby has no rating. Details also cover
 * returning seasons, whose original series premiere may be many years ago.
 */
class TmdbPremieres(
    private val discover: suspend (String, String, Int) -> List<SeriesVotes>,
    private val library: suspend (List<Long>) -> List<EmbyItem>,
    private val details: suspend (Long) -> SeriesVotes?,
    val previous: Set<String> = emptySet(),
) {
    private val ratings = mutableMapOf<Long, SeriesVotes>()
    private var requests = 0
    private var matches = 0

    private fun id(show: EmbyItem) = tmdbRefOf(show.type, show.providerIds)?.id

    suspend fun newShows(from: String, until: String): List<EmbyItem> {
        for (page in 1..2) {
            val results = discover(from, until, page)
            for (entry in results.take(20)) {
                if (entry.id > 0) ratings[entry.id] = entry
            }
            if (results.size < 20) break
        }
        val ids = ratings.values.filter { rank(it) != null }.map { it.id }.toSet()
        if (ids.isEmpty()) return emptyList()
        // Some servers ignore provider filters. Never accept an unrelated result.
        val shows = library(ids.toList()).filter { id(it) in ids }.distinctBy { it.id }
        matches = shows.mapNotNull(::id).distinct().size
        return shows
    }

    /** Requests are sequential. A network failure aborts this refresh, preserving the last row. */
    suspend fun fill(order: List<EmbyItem>) {
        for (key in order.mapNotNull(::id).distinct()) {
            if (requests >= MAX_DETAILS) break
            if (key in ratings) continue
            requests++
            val vote = details(key) ?: continue
            if (vote.id == key) ratings[key] = vote
        }
    }

    private fun votes(show: EmbyItem) = ratings[id(show)]
    fun score(show: EmbyItem): Double? = votes(show)?.let(::rank)

    /** Test build only. Reduce a whole set of shows to two anonymous histograms.
     * The first copy of a series wins, just as in the home row. Missing is not zero. */
    fun histogram(rows: List<Pair<EmbyItem?, Int?>>): String {
        val bounds = listOf(0, 25, 100, 200, 300, 500, 1000, 2000, 5000, 10000)
        val first = IntArray(bounds.size)
        val returning = IntArray(bounds.size)
        val seen = mutableSetOf<Long>()
        var missing = 0
        var duplicates = 0
        for ((series, season) in rows) {
            val vote = series?.let(::votes)
            if (season == null || season < 1 || vote == null || vote.count < 0) {
                missing++
                continue
            }
            if (!seen.add(vote.id)) {
                duplicates++
                continue
            }
            val group = if (season == 1) first else returning
            group[bounds.indexOfLast { it <= vote.count }]++
        }
        return "total=${rows.size} missing=$missing duplicates=$duplicates " +
            "first=${first.joinToString(",")} returning=${returning.joinToString(",")}"
    }

    /** Anonymous comparison with the previous cached row. No IDs, names or per-title values. */
    fun summary(byId: Map<String, EmbyItem>, picks: List<EmbyItem>): String {
        val old = previous.mapNotNull(byId::get)
        val before = old.mapNotNull(::votes)
        val selected = picks.mapNotNull { it.seriesId }.toSet()
        val after = selected.mapNotNull(byId::get).mapNotNull(::votes)
        val close = old.count { show ->
            val emby = show.rating ?: return@count false
            val tmdb = votes(show)?.average ?: return@count false
            kotlin.math.abs(emby - tmdb) <= 0.11
        }
        return "details=$requests libraryMatches=$matches previous=${previous.size} compared=${before.size} " +
            "close=$close oldUnder25=${before.count { it.count < MIN_VOTES }} " +
            "old100plus=${before.count { it.count >= 100 }} new100plus=${after.count { it.count >= 100 }} " +
            "oldPass=${before.count { rank(it) != null }} retained=${previous.intersect(selected).size}"
    }

    companion object {
        const val MIN_VOTES = 25
        const val MAX_DETAILS = 24

        // Trial parameters, not TMDb's formula. Shrink small samples toward 7, then
        // let popularity break close calls only. A hit cannot buy its way past either gate.
        fun rank(votes: SeriesVotes): Double? {
            if (votes.adult || votes.id <= 0 || votes.count < MIN_VOTES ||
                votes.average !in Premieres.MIN_SCORE..10.0) return null
            val weighted = 7.0 + (votes.average - 7.0) * votes.count / (votes.count + 100.0)
            if (weighted < 7.2) return null
            val heat = votes.popularity.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
            return weighted + 0.08 * (heat / (heat + 20.0))
        }
    }
}
