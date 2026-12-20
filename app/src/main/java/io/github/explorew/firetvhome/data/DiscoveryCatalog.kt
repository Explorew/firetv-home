package io.github.explorew.firetvhome.data

import android.content.Context
import android.os.SystemClock
import android.util.Log
import io.github.explorew.firetvhome.art.TmdbClient
import io.github.explorew.firetvhome.art.TmdbConfig
import io.github.explorew.firetvhome.core.Discovery
import io.github.explorew.firetvhome.core.DiscoveryBoard
import io.github.explorew.firetvhome.core.DiscoveryEntry
import io.github.explorew.firetvhome.core.FilmChart
import io.github.explorew.firetvhome.core.MovieSource
import io.github.explorew.firetvhome.core.Selection
import io.github.explorew.firetvhome.core.accepts
import io.github.explorew.firetvhome.core.Premieres
import io.github.explorew.firetvhome.core.TmdbPremieres
import io.github.explorew.firetvhome.emby.EmbyClient
import io.github.explorew.firetvhome.emby.UserData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class Shelf(
    val entries: List<DiscoveryEntry> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val completed: Long? = null,
    val chartDigest: String? = null,
)

/** Inspect only the complete source shelf. A genre subset or an in-flight batch would give false gaps. */
internal fun Map<Selection, Shelf>.chartGaps(): List<String> =
    MovieSource.entries.filter { it.file != null }.map { source ->
        val shelf = this[Selection(source)]
        val ranks = shelf?.entries?.mapTo(mutableSetOf()) { it.rank }.orEmpty()
        if (shelf?.completed == null || shelf.loading || shelf.error != null || shelf.chartDigest == null ||
            ranks.size != shelf.entries.size || ranks.any { it !in 1..FilmChart.SIZE }) {
            "chart $source not-ready"
        } else {
            val gaps = (1..FilmChart.SIZE).filterNot { it in ranks }
            "chart $source digest=${shelf.chartDigest} matched=${ranks.size} missing=${gaps.joinToString(",")}"
        }
    }

internal fun Shelf.filtered(choice: Selection): Shelf =
    if (choice.key == choice) this else copy(entries = entries.filter { choice.board.accepts(it.item) })

/** No work at startup. The visible page owns the lifetime of the request. */
internal class DiscoveryCatalog(
    context: Context,
    private val prefs: Prefs,
    private val tmdb: TmdbConfig,
    private val emby: EmbyClient,
) {
    private val files by lazy { ChartFiles(context) }
    private val chartWrites = Mutex()
    private fun account() = listOf(prefs.embyServer, prefs.embyServerId, prefs.embyUserId).joinToString("\u0000")
    val shelves = MutableStateFlow<Map<Selection, Shelf>>(emptyMap())
    val dates = MutableStateFlow<Map<MovieSource, String>>(emptyMap())

    fun chartGaps() = shelves.value.chartGaps()

    internal fun formatSample(offset: Int): List<String> {
        val choice = selection
        return shelves.value[choice.key]?.filtered(choice)?.entries.orEmpty()
            .drop(offset).take(40).map { it.item.id }
    }

    /** Only counts for the first rows of the active list. No network requests or item identifiers. */
    fun detailSources(): String {
        val choice = selection
        val shelf = shelves.value[choice.key]?.filtered(choice) ?: return "sources not-ready"
        val counts = shelf.entries.take(48).joinToString(",") { it.item.sourceCount?.toString() ?: "?" }
        return "sources ${choice.source} ${choice.board} counts=$counts"
    }

    var selection: Selection
        get() = runCatching {
            val (source, genre) = prefs.discoverySelection.orEmpty().split('/')
            Selection(MovieSource.valueOf(source), DiscoveryBoard.valueOf(genre))
        }.getOrDefault(Selection())
        set(value) { prefs.discoverySelection = "${value.source.name}/${value.board.name}" }

    suspend fun readDates() = withContext(Dispatchers.IO) {
        dates.value = MovieSource.entries.mapNotNull { source ->
            runCatching { files.chart(source) }.getOrNull()?.let { source to it.date }
        }.toMap()
        Log.i("Discovery", "snapshots=${dates.value}")
    }

    fun clear() {
        shelves.value = emptyMap()
        prefs.discoverySelection = null
    }

    suspend fun edited(id: String, change: (UserData) -> UserData) {
        chartWrites.withLock {
            updateUserData(id, change)
            val owner = account()
            withContext(Dispatchers.IO) { runCatching { files.edit(owner, id, change) } }
        }
    }

    private fun updateUserData(id: String, change: (UserData) -> UserData) {
        shelves.update { all ->
            all.mapValues { (_, shelf) ->
                shelf.copy(entries = shelf.entries.map { entry ->
                    if (entry.item.id != id) entry else {
                        entry.copy(item = entry.item.withUserData(change))
                    }
                })
            }
        }
    }

    fun hide(id: String) {
        shelves.update { all -> all.mapValues { (_, shelf) ->
            shelf.copy(entries = shelf.entries.filterNot { it.item.id == id })
        } }
    }

    suspend fun load(choice: Selection, force: Boolean) {
        if (choice.source != MovieSource.LIBRARY) {
            loadChart(choice.key, force)
            return
        }
        val board = choice.board
        val session = prefs.embyToken ?: return
        fun put(shelf: Shelf) {
            if (session == prefs.embyToken) shelves.update { it + (choice to shelf) }
        }
        if (!tmdb.enabled) {
            put(Shelf(error = "请先在设置中启用 TMDb"))
            return
        }
        val start = SystemClock.elapsedRealtime()
        val cached = shelves.value[choice]
        if (!force && cached?.completed?.let { start - it in 0 until 6 * 3_600_000L } == true) return
        var current = Shelf(loading = true)
        put(current)
        try {
            val ok = withTimeoutOrNull(25_000) {
                val client = withContext(Dispatchers.IO) { TmdbClient(checkNotNull(tmdb.key())) }
                Discovery.load(
                    board, prefs.dismissedIds.toSet(),
                    page = { client.movies(board.genre, it, Premieres.MIN_SCORE, TmdbPremieres.MIN_VOTES) },
                    library = { ids ->
                        check(session == prefs.embyToken)
                        withContext(Dispatchers.IO) { emby.moviesByTmdb(ids) }
                    },
                    publish = { entries ->
                        if (current.entries.isEmpty()) {
                            Log.i("Discovery", "first count=${entries.size} ms=${SystemClock.elapsedRealtime() - start}")
                        }
                        // Don't lose a favourite or watched edit made while later pages were in flight.
                        val previous = shelves.value[choice]?.entries.orEmpty()
                        if (previous.size <= entries.size) {
                            current = current.copy(entries = previous + entries.drop(previous.size))
                        }
                        put(current)
                    },
                )
                true
            }
            if (ok == true) {
                val end = SystemClock.elapsedRealtime()
                put((shelves.value[choice] ?: current).copy(loading = false, completed = end))
                Log.i("Discovery", "complete count=${current.entries.size} ms=${end - start}")
            } else {
                put((shelves.value[choice] ?: current).copy(loading = false, error = "片单加载超时"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            put((shelves.value[choice] ?: current).copy(loading = false, error = "片单暂时无法更新"))
        }
    }

    private suspend fun loadChart(key: Selection, force: Boolean) = withContext(Dispatchers.IO) {
        val session = prefs.embyToken ?: return@withContext
        val owner = account()
        val source = key.source
        val start = SystemClock.elapsedRealtime()
        fun valid() = session == prefs.embyToken && owner == account()
        fun put(shelf: Shelf) {
            if (valid()) shelves.update { it + (key to shelf) }
        }
        try {
            val chart = files.chart(source)
            if (chart == null) {
                put(Shelf(error = "尚未导入有效的 ${source.title} 离线榜单"))
                return@withContext
            }
            dates.update { it + (source to chart.date) }
            val dismissed = prefs.dismissedIds.toSet()
            val cached = files.load(owner, source)?.takeIf { it.digest == chart.digest }
            val old = cached?.entries.orEmpty().filterNot { it.item.id in dismissed }
            if (!force && cached?.fresh(System.currentTimeMillis()) == true) {
                put(Shelf(old, completed = start, chartDigest = chart.digest))
                Log.i("Discovery", "offline $source cached=${old.size} ms=${SystemClock.elapsedRealtime()-start}")
                return@withContext
            }
            put(Shelf(old, loading = true))
            var batches = 0
            var first = true
            val entries = withTimeoutOrNull(45_000) {
                chart.join(dismissed, query = {
                    check(valid())
                    batches++
                    emby.chartMovies(it)
                }) { batch ->
                    if (first) {
                        Log.i("Discovery", "offline $source first=${batch.size} ms=${SystemClock.elapsedRealtime()-start}")
                        first = false
                    }
                    if (old.isEmpty()) {
                        val previous = shelves.value[key]?.entries.orEmpty()
                        put(Shelf(previous + batch.drop(previous.size), loading = true))
                    }
                }
            }
            if (!valid()) return@withContext
            if (entries == null) {
                put((shelves.value[key] ?: Shelf()).copy(loading = false, error = "片单加载超时"))
                return@withContext
            }
            val end = SystemClock.elapsedRealtime()
            val joined = chartWrites.withLock {
                if (!valid()) return@withContext
                val visible = shelves.value[key]?.entries.orEmpty()
                val result = reconcileChart(entries, old, visible, prefs.dismissedIds.toSet())
                runCatching { files.save(owner, source, ChartMatches(chart.digest, System.currentTimeMillis(), result)) }
                    .onFailure { Log.w("Discovery", "offline $source cache write failed") }
                // Don't move the card under the user's finger when an expired cache changes order.
                val keepPosition = old.isNotEmpty() && visible.map { it.item.id } != result.map { it.item.id }
                put(Shelf(if (keepPosition) visible else result, completed = end, chartDigest = chart.digest))
                result
            }
            val counts = DiscoveryBoard.entries.joinToString(",") { genre -> joined.count { genre.accepts(it.item) }.toString() }
            Log.i("Discovery", "offline $source matched=${joined.size}/${chart.ids.size} genres=$counts requests=$batches ms=${end-start}")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            put((shelves.value[key] ?: Shelf()).copy(loading = false, error = "片单暂时无法更新"))
        }
    }
}

/** Keep edits made while the request was running, without preserving stale flags from yesterday. */
internal fun reconcileChart(
    fresh: List<DiscoveryEntry>, old: List<DiscoveryEntry>, visible: List<DiscoveryEntry>, dismissed: Set<String>,
): List<DiscoveryEntry> {
    val before = old.associateBy { it.item.id }
    val active = visible.associateBy { it.item.id }
    return fresh.filterNot { it.item.id in dismissed }.map { entry ->
        val id = entry.item.id
        val current = active[id]?.item?.userData
        if (current != null && current != before[id]?.item?.userData) {
            entry.copy(item = entry.item.copy(userData = current))
        } else entry
    }
}
