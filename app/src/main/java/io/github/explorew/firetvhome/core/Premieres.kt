package io.github.explorew.firetvhome.core

import io.github.explorew.firetvhome.MediaRow
import io.github.explorew.firetvhome.RowKind
import io.github.explorew.firetvhome.art.providerId
import io.github.explorew.firetvhome.emby.EmbyItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Emby seasons use IndexNumber for the season, episodes use ParentIndexNumber. */
object Premieres {
    const val TITLE = "近期高分剧集"
    const val DAY = 86_400_000L
    const val MIN_SCORE = 7.5
    private const val MAX_AGE = 3 * DAY
    private const val MAX_CHECKS = 12
    private const val SIZE = 8
    private val isoDate = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")

    data class Selection(val items: List<EmbyItem>, val candidates: Int, val checked: Int)
    private data class Season(val id: String, val number: Int, val aired: Long)
    private data class Candidate(val season: Season, val show: EmbyItem)

    fun due(row: MediaRow?, now: Long) = row?.matchedAt?.let { now - it !in 0 until DAY } ?: true

    private fun untouched(item: EmbyItem): Boolean {
        val data = item.userData ?: return false
        return !data.played && data.playbackPositionTicks == 0L && (data.playedPercentage ?: 0.0) == 0.0
    }

    /** Two bounded pages, a single parent lookup, then only check the best candidates. */
    suspend fun select(
        now: Long,
        hidden: Set<String>,
        recent: suspend (type: String, from: String, until: String) -> List<EmbyItem>,
        parents: suspend (List<String>) -> List<EmbyItem>,
        opening: suspend (String, Int) -> List<EmbyItem>,
    ): Selection {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
            isLenient = false
        }
        val today = now / DAY
        val from = fmt.format(Date(now - 364 * DAY))
        val until = fmt.format(Date(now))
        fun aired(item: EmbyItem): Long? {
            val date = item.premiereDate?.take(10) ?: return null
            if (!isoDate.matches(date) || date !in from..until) return null
            return runCatching { fmt.parse(date)!!.time / DAY }.getOrNull()
        }
        val page = recent("Season", from, until)
        val seasons = page.mapNotNull { item ->
            if (item.type != "Season") return@mapNotNull null
            val id = item.seriesId?.takeUnless { it.isBlank() || it in hidden } ?: return@mapNotNull null
            val number = item.episodeNumber?.takeIf { it > 0 } ?: return@mapNotNull null
            Season(id, number, aired(item) ?: return@mapNotNull null)
        }
        val series = recent("Series", from, until).filter { it.type == "Series" && it.id.isNotBlank() }
        check(page.isEmpty() || page.any { it.type == "Season" && it.seriesId != null && aired(it) != null } || series.isNotEmpty())
        val ids = seasons.map { it.id }.distinct() - series.map { it.id }.toSet()
        val info = if (ids.isEmpty()) emptyList() else parents(ids)
        // An incomplete parent response must not replace yesterday's results.
        check(info.filter { it.type == "Series" }.map { it.id }.containsAll(ids))
        val byId = (series + info).filter { it.type == "Series" }.associateBy { it.id }
        val firstSeasons = series.mapNotNull {
            Season(it.id, 1, aired(it) ?: return@mapNotNull null)
        }
        val ranked = (seasons + firstSeasons)
            .sortedWith(compareByDescending<Season> { it.aired }.thenByDescending { it.number })
            .distinctBy { it.id }
            .mapNotNull { season ->
                val show = byId[season.id] ?: return@mapNotNull null
                if (show.id in hidden || show.name.isBlank() || (show.rating ?: 0.0) !in MIN_SCORE..10.0) null
                else Candidate(season, show)
            }
            .sortedWith(compareByDescending<Candidate> { it.show.rating }.thenByDescending { it.season.aired })
        val (recentPicks, older) = ranked.partition { today - it.season.aired < 90 }
        fun mix(group: List<Candidate>): List<Candidate> {
            val (new, returning) = group.partition { it.season.number == 1 }
            return Recommender.interleave(listOf(new, returning), MAX_CHECKS, emptySet(), { it.season.id })
        }

        val picks = mutableListOf<EmbyItem>()
        val seen = mutableSetOf<String>()
        var checks = 0
        for ((season, show) in mix(recentPicks) + mix(older)) {
            val keys = listOf("Imdb", "Tmdb", "Tvdb").mapNotNull { key ->
                providerId(show.providerIds, key)?.let { "$key:$it" }
            }
            if (keys.any { it in seen }) continue
            if (checks >= MAX_CHECKS || picks.size >= SIZE) break
            checks++
            val first = opening(show.id, season.number).firstOrNull {
                it.isEpisode && it.seriesId == show.id && it.seasonNumber == season.number &&
                    it.episodeNumber == 1 && it.id.isNotBlank() && it.id !in hidden && !it.unavailable && untouched(it)
            } ?: continue
            val day = aired(first) ?: continue
            if (kotlin.math.abs(day - season.aired) > 7) continue
            val tag = show.imageTags["Primary"] ?: first.seriesPrimaryImageTag
            if (tag.isNullOrBlank()) continue
            seen.addAll(keys)
            picks += first.copy(
                seriesName = show.name, seriesPrimaryImageTag = tag,
                genres = first.genres.ifEmpty { show.genres },
                year = fmt.format(Date(day * DAY)).take(4).toInt(),
                overview = first.overview?.takeUnless { it.isBlank() } ?: show.overview,
            )
        }
        return Selection(picks, ranked.size, checks)
    }

    fun hidden(rows: List<MediaRow>, dismissed: List<String>): Set<String> = buildSet {
        addAll(dismissed)
        rows.filterNot { it.kind == RowKind.PREMIERES }.forEach { row ->
            row.items.forEach { add(it.seriesId ?: it.id) }
        }
    }

    /** Legacy "latest additions" had no timestamp. Never flash those entries on a cold start. */
    fun merge(rows: List<MediaRow>, picks: MediaRow?, dismissed: List<String>, now: Long): List<MediaRow> {
        val base = rows.filterNot { it.kind == RowKind.PREMIERES }
        val stamp = picks?.matchedAt ?: return base
        if (picks.kind != RowKind.PREMIERES || now - stamp !in 0 until MAX_AGE) return base
        val hidden = hidden(base, dismissed)
        val items = picks.items.filter {
            it.isEpisode && it.seriesId != null && it.id !in hidden && it.seriesId !in hidden &&
                !it.unavailable && untouched(it)
        }.distinctBy { it.seriesId }
        return if (items.isEmpty()) base else base + picks.copy(items = items)
    }
}
