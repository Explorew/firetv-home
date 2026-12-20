package io.github.explorew.firetvhome.core

import io.github.explorew.firetvhome.emby.EmbyItem
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class MovieSource(val title: String, val file: String? = null) {
    LIBRARY("片库推荐"), IMDB("IMDb", "imdb-v1.csv"), DOUBAN("豆瓣", "douban-v1.csv");

    fun step(delta: Int) = entries[(ordinal + entries.size + delta) % entries.size]
}

internal data class Selection(
    val source: MovieSource = MovieSource.LIBRARY,
    val board: DiscoveryBoard = DiscoveryBoard.MOVIES,
) : java.io.Serializable {
    // One Emby join per chart, not per genre.
    val key get() = if (source == MovieSource.LIBRARY) this else Selection(source)
}

internal data class FilmId(val imdb: String, val tmdb: Long) {
    fun matches(item: EmbyItem): Boolean {
        val ids = item.providerIds
        val i = ids.entries.firstOrNull { it.key.equals("imdb", true) }?.value?.trim()?.ifBlank { null }
        val t = ids.entries.firstOrNull { it.key.equals("tmdb", true) }?.value?.trim()?.ifBlank { null }
        return (i != null || t != null) && (i == null || i.equals(imdb, true)) &&
            (t == null || t.toLongOrNull() == tmdb)
    }
}

internal fun sha256(text: String) = MessageDigest.getInstance("SHA-256")
    .digest(text.toByteArray()).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

/**
 * Initial community snapshots (source, cutoff and v1 payload SHA-256 for future comparisons)
 * IMDb   2025-08-20 c851484cb643080c8a44aca15c8eb0c570c3c42cf6df4ea78eb9f332b2c5b732
 * Douban 2026-03-21 7d465689d54938de0ad8ec225364270b2c4a9b3866e11cabbc84c7a7d2172721
 * The UI always reads the imported date, never a build date or Emby refresh time.
 * v1: charts-v1,source,yyyy-MM-dd,250 LF; ordered IMDb,TMDb rows LF; SHA-256 of
 * all preceding UTF-8 bytes including the last LF. No titles, URLs or credentials.
 */
internal data class FilmChart(val date: String, val digest: String, val ids: List<FilmId>) {
    companion object {
        const val SIZE = 250
        private val line = Regex("""(tt[0-9]{7,10}),([1-9][0-9]{0,9})""")

        fun parse(source: MovieSource, text: String): FilmChart {
            require(source.file != null && text.length <= 16_384)
            val lines = text.removeSuffix("\n").split('\n')
            require(lines.size == SIZE + 2)
            val header = lines.first().split(',')
            require(header.size == 4 && header[0] == "charts-v1" && header[1] == source.name.lowercase() &&
                header[3] == SIZE.toString())
            val date = header[2]
            require(date.matches(Regex("""20[0-9]{2}-[0-9]{2}-[0-9]{2}""")))
            SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }.parse(date)
            val digest = sha256(lines.dropLast(1).joinToString("\n", postfix = "\n"))
            require(digest == lines.last())
            val ids = lines.subList(1, SIZE + 1).map {
                val (imdb, tmdb) = requireNotNull(line.matchEntire(it)).destructured
                FilmId(imdb, tmdb.toLong())
            }
            require(ids.distinctBy { it.imdb }.size == SIZE && ids.distinctBy { it.tmdb }.size == SIZE)
            return FilmChart(date, digest, ids)
        }
    }

    /** The provider filter is an OR query. Require agreement for every comparable ID. */
    suspend fun join(
        dismissed: Set<String>,
        query: suspend (List<FilmId>) -> List<EmbyItem>,
        publish: (List<DiscoveryEntry>) -> Unit,
    ): List<DiscoveryEntry> {
        val seen = mutableSetOf<String>()
        val result = mutableListOf<DiscoveryEntry>()
        suspend fun batch(keys: List<FilmId>, offset: Int) {
            currentCoroutineContext().ensureActive()
            val response = query(keys)
            currentCoroutineContext().ensureActive()
            // Multiple editions can fill the server limit. Never mark a truncated batch complete.
            if (response.size >= 60 && keys.size > 1) {
                check(response.any { item -> keys.any { it.matches(item) } })
                val middle = keys.size / 2
                batch(keys.take(middle), offset)
                batch(keys.drop(middle), offset + middle)
                return
            }
            val films = response.filter {
                it.type == "Movie" && it.id.isNotBlank() && it.name.isNotBlank() &&
                    !it.unavailable && it.id !in dismissed
            }
            keys.forEachIndexed { index, key ->
                val copies = films.filter { key.matches(it) }
                val item = copies.firstOrNull { it.isFavorite || it.userData?.played == true }
                    ?: copies.firstOrNull { "Primary" in it.imageTags } ?: copies.firstOrNull()
                if (item != null && seen.add(item.id)) result.add(DiscoveryEntry(item, offset + index + 1))
            }
        }
        for (offset in ids.indices step 20) {
            val count = result.size
            batch(ids.subList(offset, minOf(offset + 20, ids.size)), offset)
            if (result.size > count) publish(result.toList())
        }
        return result
    }
}

internal fun DiscoveryBoard.accepts(item: EmbyItem): Boolean =
    this == DiscoveryBoard.MOVIES || item.genres.any {
        when (it.trim().lowercase()) {
            "剧情", "劇情", "剧情片", "drama" -> this == DiscoveryBoard.DRAMA
            "爱情", "愛情", "爱情片", "romance" -> this == DiscoveryBoard.ROMANCE
            "动作", "動作", "动作片", "action" -> this == DiscoveryBoard.ACTION
            "科幻", "科幻片", "科學幻想", "science fiction", "sci-fi" -> this == DiscoveryBoard.SCIENCE
            "悬疑", "懸疑", "悬疑片", "mystery" -> this == DiscoveryBoard.MYSTERY
            "动画", "動畫", "动漫", "動漫", "动画片", "animation", "anime" -> this == DiscoveryBoard.ANIMATION
            else -> false
        }
    }
