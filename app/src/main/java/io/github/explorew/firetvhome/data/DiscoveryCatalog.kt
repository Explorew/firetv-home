package io.github.explorew.firetvhome.data

import android.os.SystemClock
import android.util.Log
import io.github.explorew.firetvhome.art.TmdbClient
import io.github.explorew.firetvhome.art.TmdbConfig
import io.github.explorew.firetvhome.core.Discovery
import io.github.explorew.firetvhome.core.DiscoveryBoard
import io.github.explorew.firetvhome.core.DiscoveryEntry
import io.github.explorew.firetvhome.core.Premieres
import io.github.explorew.firetvhome.core.TmdbPremieres
import io.github.explorew.firetvhome.emby.EmbyClient
import io.github.explorew.firetvhome.emby.UserData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class Shelf(
    val entries: List<DiscoveryEntry> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val completed: Long? = null,
)

/** Memory only. No work at startup. The visible page owns the lifetime of the request. */
internal class DiscoveryCatalog(
    private val prefs: Prefs,
    private val tmdb: TmdbConfig,
    private val emby: EmbyClient,
) {
    val shelves = MutableStateFlow<Map<DiscoveryBoard, Shelf>>(emptyMap())

    fun clear() {
        shelves.value = emptyMap()
    }

    fun edited(id: String, change: (UserData) -> UserData) {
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

    suspend fun load(board: DiscoveryBoard, force: Boolean) {
        if (board == DiscoveryBoard.SHOWS) return
        val session = prefs.embyToken ?: return
        fun put(shelf: Shelf) {
            if (session == prefs.embyToken) shelves.update { it + (board to shelf) }
        }
        if (!tmdb.enabled) {
            put(Shelf(error = "请先在设置中启用 TMDb"))
            return
        }
        val start = SystemClock.elapsedRealtime()
        val cached = shelves.value[board]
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
                        val previous = shelves.value[board]?.entries.orEmpty()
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
                put((shelves.value[board] ?: current).copy(loading = false, completed = end))
                Log.i("Discovery", "complete count=${current.entries.size} ms=${end - start}")
            } else {
                put((shelves.value[board] ?: current).copy(loading = false, error = "片单加载超时"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            put((shelves.value[board] ?: current).copy(loading = false, error = "片单暂时无法更新"))
        }
    }
}
