package io.github.explorew.firetvhome

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import io.github.explorew.firetvhome.art.TmdbClient
import io.github.explorew.firetvhome.art.TmdbConfig
import io.github.explorew.firetvhome.data.DiscoveryCatalog
import io.github.explorew.firetvhome.core.TmdbPremieres
import io.github.explorew.firetvhome.ui.CardSizes
import kotlin.math.roundToInt
import kotlinx.coroutines.ensureActive
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.explorew.firetvhome.data.AppEntry
import io.github.explorew.firetvhome.data.AppsRepository
import io.github.explorew.firetvhome.data.Diagnostics
import io.github.explorew.firetvhome.data.Prefs
import io.github.explorew.firetvhome.data.SearchIndex
import io.github.explorew.firetvhome.emby.EmbyClient
import io.github.explorew.firetvhome.emby.EmbyException
import io.github.explorew.firetvhome.emby.EmbyItem
import io.github.explorew.firetvhome.emby.Recommendations
import io.github.explorew.firetvhome.core.PushQueue
import io.github.explorew.firetvhome.core.BrowsePosition
import io.github.explorew.firetvhome.core.DetailReturn
import io.github.explorew.firetvhome.core.sha256
import io.github.explorew.firetvhome.core.Premieres
import io.github.explorew.firetvhome.push.HubClient
import io.github.explorew.firetvhome.push.HubConfig
import io.github.explorew.firetvhome.push.PushRepository
import io.github.explorew.firetvhome.update.InstallResult
import io.github.explorew.firetvhome.update.UpdateInfo
import io.github.explorew.firetvhome.update.Updater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

enum class RowKind {
    QUEUE, RESUME, NEXT_UP, FAVORITES, RECOMMENDED,
    @SerialName("LATEST") PREMIERES, // Read old caches without discarding the other rows.
}

@Immutable
@Serializable
data class MediaRow(
    val kind: RowKind,
    val title: String,
    val items: List<EmbyItem>,
    val subtitle: String? = null,
    val matchedAt: Long? = null,
    val tmdbRanked: Boolean = false,
    /** Legacy rows have no verified vote floor, so they cannot satisfy a stricter policy. */
    val minTmdbVotes: Int = 0,
)

@Immutable
data class HomeState(
    val loggedIn: Boolean = false,
    val userName: String? = null,
    val serverLabel: String? = null,
    val rows: List<MediaRow> = emptyList(),
    val loadingRows: Boolean = false,
    val rowsError: String? = null,
    val apps: List<AppEntry> = emptyList(),
    val appsLoaded: Boolean = false,
    val showBackdrops: Boolean = true,
    val rememberRowFocus: Boolean = false,
    val update: UpdateInfo? = null,
    val updateProgress: Float? = null,
    val updateMessage: String? = null,
    val checkingUpdate: Boolean = false,
    val loginCount: Int = 0,
    /** Bumped when push pairing changes, so screens can react. */
    val pushPairCount: Int = 0,
)

class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)
    private val tmdbConfig = TmdbConfig(app)
    val emby = EmbyClient(prefs)
    internal val discovery = DiscoveryCatalog(app, prefs, tmdbConfig, emby)
    val push = PushRepository(app, emby)

    private var prepared = if (prefs.isLoggedIn) loadPrepared() else null
    private var resumed = false
    private var onHome = false
    private var rowsReady = false
    internal var returningFromDetails = false
        private set
    @Volatile private var lastInteraction = 0L

    private val _state = MutableStateFlow(
        HomeState(
            loggedIn = prefs.isLoggedIn,
            userName = prefs.embyUserName,
            serverLabel = prefs.embyServer?.let(::hostOf),
            rows = if (prefs.isLoggedIn) loadCachedRows() else emptyList(),
            showBackdrops = prefs.showBackdrops,
            rememberRowFocus = prefs.rememberRowFocus,
        ),
    )
    val state: StateFlow<HomeState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** Short confirmations ("已收藏") and errors, shown as toasts. */
    val messages: SharedFlow<String> = _messages

    private var rowsJob: Job? = null
    private var premieresJob: Job? = null
    private var nextPremieresAttempt = 0L
    private val cacheWrite = Mutex()
    private var pushJob: Job? = null
    private var updateJob: Job? = null
    private var lastRowsRefresh = 0L
    private var lastAppsRefresh = 0L
    private var lastUpdateCheck = 0L

    init {
        refreshApps(force = true)
        checkForUpdate(force = true)
    }

    /** Called every time the home screen comes back to the front. */
    fun onResume() {
        resumed = true
        if (!returningFromDetails) enterHome()
        returningFromDetails = false
        if (prefs.detailReturn != null) prefs.detailReturn = null
        val now = SystemClock.elapsedRealtime()
        if (now - lastAppsRefresh > APPS_TTL_MS) refreshApps(force = false)
        if (now - lastRowsRefresh > ROWS_TTL_MS) refreshRows()
        if (now - lastUpdateCheck > UPDATE_TTL_MS) checkForUpdate(force = false)
        syncPush()
        schedulePremieres()
    }

    // ---- apps -------------------------------------------------------------------------

    fun refreshApps(force: Boolean) {
        lastAppsRefresh = SystemClock.elapsedRealtime()
        viewModelScope.launch {
            val apps = withContext(Dispatchers.IO) { AppsRepository.load(getApplication()) }
            _state.update { it.copy(apps = orderApps(apps), appsLoaded = true) }
            if (force) Diagnostics.log("已载入 ${apps.size} 个应用")
        }
    }

    fun togglePinned(packageName: String) {
        val favorites = prefs.favoriteApps.toMutableList()
        if (!favorites.remove(packageName)) favorites.add(0, packageName)
        prefs.favoriteApps = favorites
        _state.update { it.copy(apps = orderApps(it.apps)) }
    }

    fun isPinned(packageName: String) = packageName in prefs.favoriteApps

    private fun orderApps(apps: List<AppEntry>): List<AppEntry> {
        val favorites = prefs.favoriteApps
        val pinned = favorites.mapNotNull { pkg -> apps.firstOrNull { it.packageName == pkg } }
        val rest = apps.filter { it.packageName !in favorites }.sortedBy { it.label.lowercase() }
        return pinned + rest
    }

    // ---- Emby -------------------------------------------------------------------------

    fun refreshRows(forceRecommendations: Boolean = false) {
        if (!prefs.isLoggedIn) {
            _state.update { it.copy(loggedIn = false, rows = emptyList(), rowsError = null, loadingRows = false) }
            return
        }
        lastRowsRefresh = SystemClock.elapsedRealtime()
        rowsJob?.cancel()
        rowsJob = viewModelScope.launch {
            _state.update { it.copy(loggedIn = true, loadingRows = true) }
            val resume = async { attempt { emby.resume() } }
            val nextUp = async { attempt { emby.nextUp() } }
            val favorites = async { attempt { emby.favorites() } }
            val recommended = async { attempt { cachedRecommendations(forceRecommendations) } }
            val queue = async { attempt { push.rowItems() to push.subtitle() } }
            val dismissed = prefs.dismissedIds.toSet()

            val resumeItems = resume.await()
            val resumeIds = resumeItems.getOrNull().orEmpty().map { it.id }.toSet()
            val rec = recommended.await()
            val becauseOf = rec.getOrNull()?.basedOn.orEmpty()
            val results = listOf(
                Triple(RowKind.RESUME, "继续观看", resumeItems),
                Triple(RowKind.NEXT_UP, "接着看下一集", nextUp.await().map { list -> list.filter { it.id !in resumeIds } }),
                Triple(RowKind.FAVORITES, RowEdits.FAVORITES_TITLE, favorites.await()),
                Triple(RowKind.RECOMMENDED, "为你推荐", rec.map { r -> r.items.filterNot { it.id in dismissed } }),
            )
            val rows = results.mapNotNull { (kind, title, result) ->
                result.getOrNull()?.distinctBy { it.id }?.takeIf { it.isNotEmpty() }?.let { items ->
                    val subtitle = if (kind == RowKind.RECOMMENDED && becauseOf.isNotEmpty()) {
                        "因为你看过 " + becauseOf.joinToString("、") { "《$it》" }
                    } else {
                        null
                    }
                    MediaRow(kind, title, items, subtitle)
                }
            }
            val firstError = results.firstNotNullOfOrNull { it.third.exceptionOrNull()?.message }
            val allFailed = results.all { it.third.isFailure }
            val queueRow = queue.await().getOrNull()?.let { (items, subtitle) -> queueRow(items, subtitle) }
            _state.update { current ->
                current.copy(
                    loadingRows = false,
                    // Keep the last good rows on screen if everything failed (e.g. network blip).
                    rows = withCachedPremieres(if (allFailed) current.rows else listOfNotNull(queueRow) + rows, current.rows),
                    rowsError = if (allFailed || rows.isEmpty()) firstError else null,
                )
            }
            if (!allFailed) {
                rowsReady = true
                saveCachedRows(_state.value.rows)
                schedulePremieres()
            }
            if (firstError != null) Diagnostics.log("Emby：$firstError")
        }
    }

    /** Re-entering home adopts the last complete selection. A normal detail Back keeps its place. */
    fun enterHome() {
        returningFromDetails = false
        val ready = prepared ?: return
        val before = _state.value.rows
        _state.update { state ->
            val rows = mergePremieres(state.rows, ready)
            if (rows == state.rows) state else state.copy(rows = rows)
        }
        if (before !== _state.value.rows) {
            val count = _state.value.rows.firstOrNull { it.kind == RowKind.PREMIERES }?.items?.size ?: 0
            android.util.Log.i("PremiereStats", "shown=$count")
        }
        schedulePremieres()
    }

    private fun returnOwner() =
        sha256(listOf(prefs.embyServer, prefs.embyServerId, prefs.embyUserId).joinToString("\u0000"))

    private fun boot() = android.provider.Settings.Global.getInt(
        getApplication<Application>().contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1,
    )

    internal fun openingDetails(position: BrowsePosition? = null) {
        returningFromDetails = true
        // apply() schedules the small write once, never during navigation or playback.
        prefs.detailReturn = position?.let {
            EmbyClient.json.encodeToString(DetailReturn(it, returnOwner(), boot(), prefs.discoverySelection))
        }
    }

    internal fun recoverDetails(): BrowsePosition? {
        val text = prefs.detailReturn ?: return null
        if (!prefs.isLoggedIn) return null
        return runCatching {
            EmbyClient.json.decodeFromString<DetailReturn>(text)
                .restore(returnOwner(), boot(), prefs.discoverySelection)
        }.getOrNull()?.also { returningFromDetails = true }
    }

    fun recordInteraction() { lastInteraction = SystemClock.elapsedRealtime() }

    fun homeVisible(visible: Boolean) {
        onHome = visible
        if (visible) schedulePremieres() else premieresJob?.cancel()
    }

    fun onPause() {
        resumed = false
        premieresJob?.cancel()
    }

    private fun mergePremieres(base: List<MediaRow>, picks: MediaRow?): List<MediaRow> =
        Premieres.merge(base, picks, prefs.dismissedIds, System.currentTimeMillis(), tmdbConfig.enabled)

    private fun withCachedPremieres(base: List<MediaRow>, cached: List<MediaRow>): List<MediaRow> =
        mergePremieres(base, cached.firstOrNull { it.kind == RowKind.PREMIERES })

    private fun loadPrepared(): MediaRow? = runCatching {
        prefs.premieresJson?.let { EmbyClient.json.decodeFromString<MediaRow>(it) }
    }.getOrNull()

    private fun prepare(row: MediaRow) {
        prepared = row
        prefs.premieresJson = EmbyClient.json.encodeToString(row)
    }

    private suspend fun awaitIdle() {
        while (true) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val remaining = lastInteraction + 2500L - SystemClock.elapsedRealtime()
            if (remaining <= 0L) return
            delay(remaining)
        }
    }

    private fun schedulePremieres() {
        if (!resumed || !onHome || !prefs.isLoggedIn || _state.value.loadingRows || !rowsReady ||
            premieresJob?.isActive == true || SystemClock.elapsedRealtime() < nextPremieresAttempt ||
            !Premieres.due(prepared, System.currentTimeMillis(), tmdbConfig.enabled)) return
        val session = prefs.embyToken
        premieresJob = viewModelScope.launch {
            delay(2500)
            awaitIdle()
            if (session != prefs.embyToken || _state.value.loadingRows) return@launch
            val start = SystemClock.elapsedRealtime()
            nextPremieresAttempt = start + 60_000L
            val hidden = Premieres.hidden(_state.value.rows, prefs.dismissedIds)
            val useTmdb = tmdbConfig.enabled
            val previous = prepared?.items?.mapNotNull { it.seriesId }?.toSet().orEmpty()
            val result = attempt {
                kotlinx.coroutines.withTimeoutOrNull(45_000L) {
                    withContext(Dispatchers.IO) {
                        suspend fun ready() {
                            awaitIdle()
                            check(session == prefs.embyToken && useTmdb == tmdbConfig.enabled)
                        }
                        val ranking = if (useTmdb) {
                            val client = TmdbClient(checkNotNull(tmdbConfig.key()))
                            TmdbPremieres(
                                discover = { from, until, page ->
                                    ready()
                                    client.newSeries(from, until, page, Premieres.MIN_SCORE, TmdbPremieres.MIN_VOTES)
                                },
                                library = { ids -> ready(); emby.seriesByTmdb(ids) },
                                details = { id -> delay(100); ready(); client.seriesVotes(id) },
                                previous = previous,
                            )
                        } else null
                        Premieres.select(
                            System.currentTimeMillis(), hidden,
                            recent = { type, from, until -> ready(); emby.recentPremieres(type, from, until, useTmdb) },
                            parents = { ids -> ready(); emby.itemsByIds(ids) },
                            opening = { id, season -> ready(); emby.seasonOpening(id, season) },
                            tmdb = ranking,
                        )
                    }
                } ?: error("timeout")
            }.getOrElse {
                nextPremieresAttempt = SystemClock.elapsedRealtime() + 30 * 60_000L
                Diagnostics.log("近期剧集暂不可用，保留有效缓存")
                android.util.Log.i("PremiereStats", "refreshFailed=1")
                return@launch
            }
            if (session != prefs.embyToken || useTmdb != tmdbConfig.enabled) return@launch
            val now = System.currentTimeMillis()
            val blocked = prefs.dismissedIds.toSet()
            val picks = result.items.filterNot { it.id in blocked || it.seriesId in blocked }
            val row = MediaRow(
                RowKind.PREMIERES, Premieres.TITLE, picks, matchedAt = now, tmdbRanked = useTmdb,
                minTmdbVotes = if (useTmdb) TmdbPremieres.MIN_VOTES else 0,
            )
            prepare(row)
            val elapsed = SystemClock.elapsedRealtime() - start
            Diagnostics.log("近期剧集已准备 ${picks.size} 部，用时 ${elapsed}ms")
            android.util.Log.i("PremiereStats", "candidates=${result.candidates} checked=${result.checked} " +
                "new=${picks.count { it.seasonNumber == 1 }} returning=${picks.count { (it.seasonNumber ?: 0) > 1 }} " +
                "ms=$elapsed tmdb=$useTmdb ${result.stats}")
            warmPosters(picks)
        }
    }

    private suspend fun warmPosters(items: List<EmbyItem>) {
        val app = getApplication<Application>()
        val density = app.resources.displayMetrics.density
        val height = (CardSizes.PosterHeight.value * density).roundToInt()
        val width = (CardSizes.PosterWidth.value * density).roundToInt()
        var ready = 0
        val start = SystemClock.elapsedRealtime()
        for (item in items.take(4)) {
            awaitIdle()
            if (item.seriesPrimaryImageTag.isNullOrBlank()) continue
            val url = emby.posterUrl(item, height) ?: continue
            val request = ImageRequest.Builder(app).data(url).size(width, height).build()
            if (attempt { app.imageLoader.execute(request) }.getOrNull() is SuccessResult) ready++
        }
        android.util.Log.i("PremiereStats", "posters=$ready ms=${SystemClock.elapsedRealtime()-start}")
    }

    private fun clearPremieres() {
        premieresJob?.cancel()
        nextPremieresAttempt = 0L
        prepared = null
        rowsReady = false
        _state.update { state -> state.copy(rows = state.rows.filterNot { it.kind == RowKind.PREMIERES }) }
    }

    private suspend fun cachedRecommendations(force: Boolean): Recommendations {
        val age = System.currentTimeMillis() - prefs.recommendationsTime
        val cached = prefs.recommendationsJson
        if (!force && cached != null && age in 0 until RECOMMENDATIONS_TTL_MS) {
            runCatching { return EmbyClient.json.decodeFromString<Recommendations>(cached) }
        }
        val fresh = emby.recommendations(dismissed = prefs.dismissedIds.toSet())
        prefs.recommendationsJson = EmbyClient.json.encodeToString(fresh)
        prefs.recommendationsTime = System.currentTimeMillis()
        return fresh
    }

    // ---- item actions (optimistic: the screen changes first, the server follows) ---------

    fun setFavorite(item: EmbyItem, favorite: Boolean) {
        val before = _state.value.rows
        _state.update { it.copy(rows = RowEdits.setFavorite(it.rows, item, favorite)) }
        _messages.tryEmit(if (favorite) "已收藏《${item.displayTitle}》" else "已取消收藏")
        viewModelScope.launch {
            try {
                emby.setFavorite(item.id, favorite)
                discovery.edited(item.id) { it.copy(isFavorite = favorite) }
                saveCachedRows(_state.value.rows)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(rows = before) }
                _messages.tryEmit("收藏没成功：${e.message}")
                Diagnostics.log("收藏失败：${e.message}")
            }
        }
    }

    fun setPlayed(item: EmbyItem, played: Boolean) {
        val before = _state.value.rows
        _state.update { it.copy(rows = RowEdits.setPlayed(it.rows, item, played)) }
        _messages.tryEmit(if (played) "已标记为看过" else "已标记为没看过")
        viewModelScope.launch {
            try {
                emby.setPlayed(item.id, played)
                discovery.edited(item.id) { it.copy(played = played) }
                if (played) prepared?.let { row ->
                    val remaining = row.items.filterNot { it.id == item.id || it.seriesId == item.id }
                    if (remaining.size < row.items.size) prepare(row.copy(items = remaining))
                }
                // Give the server a moment, then pick up the new "next episode".
                delay(1500)
                refreshRows()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(rows = before) }
                _messages.tryEmit("标记没成功：${e.message}")
                Diagnostics.log("标记已看失败：${e.message}")
            }
        }
    }

    /** "Not interested": remembered on this TV and used to filter discovery rows. */
    fun dismiss(item: EmbyItem) {
        discovery.hide(item.id)
        prefs.dismissedIds = listOfNotNull(item.id, item.seriesId) + prefs.dismissedIds
        _state.update { it.copy(rows = RowEdits.dismiss(it.rows, item)) }
        _messages.tryEmit("以后不再推荐《${item.displayTitle}》")
        viewModelScope.launch { saveCachedRows(_state.value.rows) }
    }

    // ---- push (待看) --------------------------------------------------------------------

    /** Pulls new pushes from the home hub; cheap, and a no-op until the TV is paired. */
    fun syncPush() {
        if (!push.isPaired || pushJob?.isActive == true) return
        pushJob = viewModelScope.launch {
            val result = push.sync()
            if (result is PushRepository.SyncResult.Done && result.added.isNotEmpty()) {
                PushQueue.toast(result.added)?.let { _messages.tryEmit(it) }
                refreshQueueRow()
            }
        }
    }

    fun removeFromQueue(item: EmbyItem) {
        viewModelScope.launch {
            if (push.remove(item)) {
                _messages.tryEmit("已从“待看”移除")
                refreshQueueRow()
            }
        }
    }

    /** A 待看 card that isn't a library item: open its link, or say it isn't in the library. */
    fun openPlaceholder(item: EmbyItem) {
        push.openPlaceholder(item)?.let { _messages.tryEmit(it) }
    }

    /** Pairing from the phone page (background thread). Returns an error message or null. */
    fun pairPushBlocking(code: String): String? = runBlocking { pairPush(code) }

    suspend fun pairPush(code: String): String? {
        val connection = HubConfig.parse(code) ?: return "连接码格式不对：应该是 https://…#密钥"
        HubClient.check(connection)?.let { return it }
        HubConfig(getApplication()).save(connection)
        Diagnostics.log("推送已配对")
        _state.update { it.copy(pushPairCount = it.pushPairCount + 1) }
        syncPush()
        return null
    }

    fun unpairPush() {
        HubConfig(getApplication()).clear()
        Diagnostics.log("推送已断开")
        _state.update { it.copy(pushPairCount = it.pushPairCount + 1) }
    }

    private suspend fun refreshQueueRow() {
        val items = push.rowItems()
        val subtitle = push.subtitle()
        _state.update { current ->
            val others = current.rows.filterNot { it.kind == RowKind.QUEUE }
            current.copy(rows = withCachedPremieres(listOfNotNull(queueRow(items, subtitle)) + others, others))
        }
        saveCachedRows(_state.value.rows)
    }

    private fun queueRow(items: List<EmbyItem>, subtitle: String?): MediaRow? =
        items.takeIf { it.isNotEmpty() }?.let { MediaRow(RowKind.QUEUE, "待看", it, subtitle) }

    /** Blocking login for the phone-setup web page thread. Returns an error message or null. */
    fun loginBlocking(server: String, username: String, password: String): String? = runBlocking {
        login(server, username, password)
    }

    suspend fun login(server: String, username: String, password: String): String? = try {
        emby.login(server, username, password)
        withContext(Dispatchers.Main.immediate) {
            prefs.detailReturn = null
            discovery.clear()
            rowsJob?.cancel()
            clearPremieres()
            saveCachedRows(emptyList())
        }
        SearchIndex.clear(getApplication())
        Diagnostics.log("Emby 登录成功：${prefs.embyUserName} @ ${prefs.embyServer}")
        _state.update {
            it.copy(
                loggedIn = true,
                userName = prefs.embyUserName,
                serverLabel = prefs.embyServer?.let(::hostOf),
                rows = emptyList(),
                rowsError = null,
                loginCount = it.loginCount + 1,
            )
        }
        withContext(Dispatchers.Main.immediate) { refreshRows(forceRecommendations = true) }
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: EmbyException) {
        e.message
    } catch (e: Exception) {
        "出错了：${e.message ?: e.javaClass.simpleName}"
    }

    fun logout() {
        discovery.clear()
        rowsJob?.cancel()
        clearPremieres()
        viewModelScope.launch {
            emby.logout()
            prefs.clearEmbySession()
            SearchIndex.clear(getApplication())
            saveCachedRows(emptyList())
            _state.update { it.copy(loggedIn = false, userName = null, rows = emptyList(), rowsError = null) }
        }
    }

    fun setShowBackdrops(show: Boolean) {
        prefs.showBackdrops = show
        _state.update { it.copy(showBackdrops = show) }
    }

    fun setRememberRowFocus(on: Boolean) {
        prefs.rememberRowFocus = on
        _state.update { it.copy(rememberRowFocus = on) }
    }

    // ---- updates ----------------------------------------------------------------------

    fun checkForUpdate(force: Boolean) {
        if (updateJob?.isActive == true) return
        lastUpdateCheck = SystemClock.elapsedRealtime()
        updateJob = viewModelScope.launch {
            _state.update { it.copy(checkingUpdate = true, updateMessage = if (force) null else it.updateMessage) }
            val info = Updater.check()
            _state.update {
                it.copy(
                    checkingUpdate = false,
                    update = info,
                    updateMessage = if (force && info == null) "已经是最新版本" else it.updateMessage,
                )
            }
        }
    }

    fun installUpdate() {
        val info = _state.value.update ?: return
        if (_state.value.updateProgress != null) return
        updateJob = viewModelScope.launch {
            _state.update { it.copy(updateProgress = 0f, updateMessage = null) }
            try {
                val apk = Updater.download(getApplication(), info) { p ->
                    _state.update { it.copy(updateProgress = p) }
                }
                val message = when (val result = Updater.install(getApplication(), apk)) {
                    InstallResult.Started -> null
                    is InstallResult.NeedsPermission -> result.message
                    is InstallResult.Failed -> result.message
                }
                _state.update { it.copy(updateProgress = null, updateMessage = message) }
            } catch (e: CancellationException) {
                _state.update { it.copy(updateProgress = null) }
                throw e
            } catch (e: Exception) {
                Diagnostics.log("下载更新失败：${e.message}")
                _state.update { it.copy(updateProgress = null, updateMessage = "下载失败：${e.message}") }
            }
        }
    }

    // ---- helpers ----------------------------------------------------------------------

    private suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun loadCachedRows(): List<MediaRow> = runCatching {
        val json = getApplication<Application>().openFileInput(ROWS_CACHE).bufferedReader().use { it.readText() }
        val cached = EmbyClient.json.decodeFromString<List<MediaRow>>(json)
        mergePremieres(cached, prepared)
    }.getOrElse { mergePremieres(emptyList(), prepared) }

    // The inbox and ordinary refresh may finish together. The next visit has its own cache.
    private suspend fun saveCachedRows(rows: List<MediaRow>) = cacheWrite.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val text = EmbyClient.json.encodeToString(rows.filterNot { it.kind == RowKind.PREMIERES })
                getApplication<Application>().openFileOutput(ROWS_CACHE, Context.MODE_PRIVATE).use {
                    it.write(text.toByteArray())
                }
            }
        }
    }

    private companion object {
        const val ROWS_CACHE = "rows_cache.json"
        const val APPS_TTL_MS = 10 * 60 * 1000L
        const val ROWS_TTL_MS = 90 * 1000L
        const val UPDATE_TTL_MS = 6 * 60 * 60 * 1000L
        const val RECOMMENDATIONS_TTL_MS = 6 * 60 * 60 * 1000L

        fun hostOf(url: String): String = url.substringAfter("://").substringBefore('/')
    }
}
