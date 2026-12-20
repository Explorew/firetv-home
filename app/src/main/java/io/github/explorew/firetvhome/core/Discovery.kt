package io.github.explorew.firetvhome.core

import io.github.explorew.firetvhome.art.MovieVotes
import io.github.explorew.firetvhome.art.tmdbRefOf
import io.github.explorew.firetvhome.emby.EmbyItem
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class DiscoveryBoard(val title: String, val genre: Int? = null) {
    MOVIES("片库高分"), SHOWS("新剧与新季"), DRAMA("剧情", 18), ROMANCE("爱情", 10749),
    ACTION("动作", 28), SCIENCE("科幻", 878), MYSTERY("悬疑", 9648), ANIMATION("动画", 16),
}

internal data class DiscoveryEntry(val item: EmbyItem, val rank: Int, val score: Double? = null)

internal enum class DiscoveryFilter(val label: String) {
    ALL("全部"), UNWATCHED("未看"), FAVORITES("收藏");

    fun includes(entry: DiscoveryEntry): Boolean = when (this) {
        ALL -> true
        UNWATCHED -> entry.item.userData?.played == false
        FAVORITES -> entry.item.isFavorite
    }
}

internal object Discovery {
    const val COLUMNS = 4
    const val ROWS = 2
    const val LIMIT = 100

    /** Scroll only when focus leaves the two complete visible rows. */
    fun firstRow(first: Int, index: Int, count: Int): Int {
        val row = index.coerceIn(0, (count - 1).coerceAtLeast(0)) / COLUMNS
        val lastStart = ((count - 1) / COLUMNS - ROWS + 1).coerceAtLeast(0)
        return first.coerceIn(row - ROWS + 1, row).coerceIn(0, lastStart)
    }

    /**
     * First show one page, then append pairs of pages without moving existing cards.
     * Keep TMDb's positions across missing films, duplicate editions and filters.
     */
    suspend fun load(
        board: DiscoveryBoard,
        dismissed: Set<String>,
        page: suspend (Int) -> List<MovieVotes>,
        library: suspend (List<Long>) -> List<EmbyItem>,
        publish: (List<DiscoveryEntry>) -> Unit,
    ) {
        require(board != DiscoveryBoard.SHOWS)
        val seen = mutableSetOf<Long>()
        val shown = mutableSetOf<String>()
        val result = mutableListOf<DiscoveryEntry>()
        val batch = linkedMapOf<Long, Pair<Int, MovieVotes>>()
        for (number in 1..LIMIT / 20) {
            currentCoroutineContext().ensureActive()
            val hits = page(number)
            hits.take(20).forEachIndexed { index, hit ->
                if (hit.id > 0 && !hit.adult && hit.count >= TmdbPremieres.MIN_VOTES &&
                    hit.average in Premieres.MIN_SCORE..10.0 &&
                    (board.genre == null || board.genre in hit.genres) && seen.add(hit.id)
                ) {
                    batch[hit.id] = (number - 1) * 20 + index + 1 to hit
                }
            }
            val last = hits.size < 20
            if ((last || number % 2 == 1) && batch.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                val matches = library(batch.keys.toList()).filter {
                    it.type == "Movie" && it.id.isNotBlank() && it.name.isNotBlank() &&
                        !it.unavailable && it.id !in dismissed
                }.groupBy { tmdbRefOf(it.type, it.providerIds)?.id }
                currentCoroutineContext().ensureActive()
                for ((rank, hit) in batch.values) {
                    val editions = matches[hit.id] ?: continue
                    val item = editions.firstOrNull { it.isFavorite || it.userData?.played == true } ?:
                        editions.firstOrNull { it.imageTags.containsKey("Primary") } ?: editions.first()
                    if (shown.add(item.id)) result.add(DiscoveryEntry(item, rank, hit.average))
                }
                batch.clear()
                if (result.isNotEmpty()) publish(result.toList())
            }
            if (last) break
        }
    }
}
