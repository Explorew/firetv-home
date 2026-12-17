package io.github.explorew.firetvhome

import android.app.Application
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.explorew.firetvhome.core.IndexedTitle
import io.github.explorew.firetvhome.core.SearchMatcher
import io.github.explorew.firetvhome.data.Diagnostics
import io.github.explorew.firetvhome.data.Prefs
import io.github.explorew.firetvhome.data.SearchIndex
import io.github.explorew.firetvhome.emby.EmbyClient
import io.github.explorew.firetvhome.emby.EmbyItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class InputMode { INITIALS, PHONE }

@Immutable
sealed interface IndexStatus {
    data object NotLoggedIn : IndexStatus
    data object Building : IndexStatus
    data class Ready(val count: Int, val updatedAt: Long) : IndexStatus
    data class Failed(val message: String) : IndexStatus
}

@Immutable
data class SearchState(
    val query: String = "",
    val mode: InputMode = InputMode.INITIALS,
    val results: List<EmbyItem> = emptyList(),
    val people: List<EmbyItem> = emptyList(),
    val person: EmbyItem? = null,
    val personTitles: List<EmbyItem> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val index: IndexStatus = IndexStatus.NotLoggedIn,
    val recent: List<String> = emptyList(),
)

class SearchViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)
    private val emby = EmbyClient(prefs)
    private val index = SearchIndex(app, emby)

    private val _state = MutableStateFlow(SearchState(recent = prefs.recentSearches))
    val state: StateFlow<SearchState> = _state.asStateFlow()

    private var searchJob: Job? = null
    private var personJob: Job? = null

    init {
        viewModelScope.launch { prepareIndex(force = false) }
    }

    /** Called whenever the search screen is shown. */
    fun onShown() {
        _state.update { it.copy(recent = prefs.recentSearches) }
        if (index.isStale() && _state.value.index !is IndexStatus.Building) {
            viewModelScope.launch { prepareIndex(force = false) }
        }
    }

    fun type(char: Char) = setQuery(_state.value.query + char)

    fun backspace() = setQuery(_state.value.query.dropLast(1))

    fun clear() = setQuery("")

    fun setMode(mode: InputMode) = _state.update { it.copy(mode = mode) }

    /** Also called from the phone keyboard's background thread. */
    fun setQuery(text: String) {
        val query = text.take(60)
        _state.update { it.copy(query = query, person = null, personTitles = emptyList(), error = null) }
        searchJob?.cancel()
        if (SearchMatcher.normalize(query).isEmpty()) {
            _state.update { it.copy(results = emptyList(), people = emptyList(), loading = false) }
            return
        }
        searchJob = viewModelScope.launch { runSearch(query) }
    }

    /** From the phone keyboard's server thread: hop to the main thread first. */
    fun setQueryFromPhone(text: String) {
        viewModelScope.launch { if (text != _state.value.query) setQuery(text) }
    }

    fun openPerson(person: EmbyItem) {
        remember(_state.value.query)
        _state.update { it.copy(person = person, personTitles = emptyList(), loading = true) }
        personJob?.cancel()
        personJob = viewModelScope.launch {
            try {
                val titles = emby.titlesWithPerson(person.id)
                _state.update { it.copy(personTitles = titles, loading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = e.message) }
            }
        }
    }

    fun closePerson() = _state.update { it.copy(person = null, personTitles = emptyList()) }

    fun onResultOpened() = remember(_state.value.query)

    fun retryIndex() {
        viewModelScope.launch { prepareIndex(force = true) }
    }

    // ---- internals ----------------------------------------------------------------------

    private suspend fun prepareIndex(force: Boolean) {
        if (!prefs.isLoggedIn) {
            _state.update { it.copy(index = IndexStatus.NotLoggedIn) }
            return
        }
        index.loadFromDisk()
        if (index.entries.isNotEmpty()) {
            _state.update { it.copy(index = IndexStatus.Ready(index.entries.size, index.updatedAt)) }
        }
        if (!force && !index.isStale()) return
        if (index.entries.isEmpty()) _state.update { it.copy(index = IndexStatus.Building) }
        try {
            val count = index.rebuild()
            _state.update { it.copy(index = IndexStatus.Ready(count, index.updatedAt)) }
            // Re-run the current query against the fresh index.
            if (_state.value.query.isNotBlank()) setQuery(_state.value.query)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diagnostics.log("搜索索引更新失败：${e.message}")
            if (index.entries.isEmpty()) _state.update { it.copy(index = IndexStatus.Failed(e.message ?: "未知错误")) }
        }
    }

    private suspend fun runSearch(query: String) {
        // 1. Instant: the on-device index (initials, or text for Chinese).
        val local = withContext(Dispatchers.Default) { SearchMatcher.match(index.entries, query) }
        _state.update { it.copy(results = local.map(::placeholder), people = emptyList(), loading = true) }

        // 2. After a short pause in typing: the server, for details, people and anything the index missed.
        delay(SERVER_DEBOUNCE_MS)
        if (!prefs.isLoggedIn) {
            _state.update { it.copy(loading = false) }
            return
        }
        val normalized = SearchMatcher.normalize(query)
        val textQuery = SearchMatcher.hasHan(normalized) || normalized.length >= 3
        try {
            val term = query.trim()
            val (details, serverTitles, people) = coroutineScope {
                val d = async { attempt { emby.itemsByIds(local.take(DETAIL_COUNT).map { it.id }) } }
                val t = if (textQuery) async { attempt { emby.searchTitles(term) } } else null
                val p = if (textQuery) async { attempt { emby.searchPeople(term) } } else null
                Triple(d.await(), t?.await(), p?.await())
            }
            val detailed = details.getOrDefault(emptyList()).associateBy { it.id }
            val merged = LinkedHashMap<String, EmbyItem>()
            for (hit in local) merged[hit.id] = detailed[hit.id] ?: placeholder(hit)
            serverTitles?.getOrNull()?.forEach { if (it.id !in merged) merged[it.id] = it }
            _state.update {
                it.copy(
                    results = merged.values.toList(),
                    people = people?.getOrNull().orEmpty(),
                    loading = false,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(loading = false, error = e.message) }
        }
    }

    private suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun remember(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        prefs.recentSearches = listOf(q) + prefs.recentSearches.filterNot { it == q }
        _state.update { it.copy(recent = prefs.recentSearches) }
    }

    private fun placeholder(hit: IndexedTitle) = EmbyItem(
        id = hit.id,
        name = hit.name,
        type = hit.type,
        year = hit.year,
        imageTags = hit.primaryTag?.let { mapOf("Primary" to it) } ?: emptyMap(),
    )

    private companion object {
        const val SERVER_DEBOUNCE_MS = 380L
        const val DETAIL_COUNT = 30
    }
}
