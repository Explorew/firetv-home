package io.github.explorew.firetvhome.ui

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import io.github.explorew.firetvhome.HomeState
import io.github.explorew.firetvhome.HomeViewModel
import io.github.explorew.firetvhome.MainActivity
import io.github.explorew.firetvhome.RowKind
import io.github.explorew.firetvhome.core.BrowsePosition
import io.github.explorew.firetvhome.emby.*
import kotlinx.coroutines.CancellationException

/** Keep the actual LazyRow / grid composition and its focus memory while the detail is open. */
internal class DetailNavigation {
    var current by mutableStateOf<DetailState?>(null)
    val visible get() = current != null
    // Only a failed handoff should open local details. Never launch another player
    // on a timer: the official client may already be loading or playing the title.
    fun openPreferred(item: EmbyItem, position: BrowsePosition?, actions: HomeActions): Boolean =
        actions.openItem(item, position) || show(item, position)

    fun show(item: EmbyItem, position: BrowsePosition?): Boolean {
        if (item.type !in setOf("Movie", "Episode", "Series") || item.id.isBlank()) return false
        current = DetailState(item, position)
        return true
    }
}

internal val LocalDetails = staticCompositionLocalOf { DetailNavigation() }

@Composable
internal fun DetailHost(
    vm: HomeViewModel, home: HomeState, actions: HomeActions, homeSignal: Int, content: @Composable () -> Unit,
) {
    val nav = remember(homeSignal, home.loginCount, home.loggedIn) { DetailNavigation() }
    CompositionLocalProvider(LocalDetails provides nav) {
        Box(Modifier.fillMaxSize()) {
            Box(if (nav.visible) Modifier.drawWithContent { }.clearAndSetSemantics { } else Modifier) { content() }
            nav.current?.let { state ->
                key(state) {
                    DetailRoute(state, vm.emby, actions, home) { nav.current = null }
                }
            }
        }
    }
}

internal enum class Panel(val title: String) {
    OPTIONS("播放选项"), VERSION("选择版本"), AUDIO("音轨"), SUBTITLE("字幕"),
    PLAYER("播放器"), EPISODES("选集"), SEASONS("选择季"),
}

/** Only the open page owns these choices. Never carry a stream index to a different file. */
internal class DetailState(val original: EmbyItem, val position: BrowsePosition? = null) {
    var item by mutableStateOf(original)
    val showId = if (original.type == "Series") original.id else original.seriesId?.takeIf { it.isNotBlank() }
    var seasons by mutableStateOf(emptyList<EmbyItem>())
    var season by mutableStateOf<EmbyItem?>(null)
    var episodes by mutableStateOf(emptyList<EmbyItem>())
    var listError by mutableStateOf(false)
    var listAttempt by mutableIntStateOf(0)

    var data by mutableStateOf<Playable?>(null)
        private set
    var version by mutableStateOf<Version?>(null)
        private set
    var player by mutableStateOf(VideoPlayer.KODI)
    private val subtitles = mutableStateMapOf<String, Int?>()
    private val bookmarks = mutableStateMapOf<String, Int>()
    var pending by mutableStateOf<PlayRequest?>(null)
    var error by mutableStateOf<String?>(null)
    var attempt by mutableIntStateOf(0)
    private var path by mutableStateOf(emptyList<Panel>())
    val panel get() = path.lastOrNull()
    val resume: Int get() {
        val v = version ?: return 0
        if (player == VideoPlayer.KODI) return 0
        val ms = bookmarks[v.key] ?: data?.resumeMs ?: 0
        return if (canResume(ms, v.duration)) ms else 0
    }
    val subtitle: Int? get() {
        val v = version ?: return null
        if (player == VideoPlayer.KODI) return null
        return if (subtitles.containsKey(v.key)) subtitles[v.key] else v.chineseIndex
    }

    fun open(page: Panel) {
        if (pending != null) return
        // The initial Series lookup owns episode selection until it resolves or fails.
        if (page == Panel.EPISODES && item.type == "Series" && error == null) return
        if (page == Panel.EPISODES) {
            val selected = seasons.initialSeason(item.seasonNumber)
            if (season?.id != selected?.id) episodes = emptyList()
            season = selected
            listError = false
        }
        if (page != panel) path = path + page
    }

    fun back(close: () -> Unit) {
        when {
            pending != null -> pending = null
            path.isNotEmpty() -> path = path.dropLast(1)
            else -> close()
        }
    }

    fun showSeason(value: EmbyItem) {
        if (season?.id != value.id) episodes = emptyList()
        season = value
        listError = false
        path = path.dropLast(1)
    }

    fun selectEpisode(episode: EmbyItem) {
        if (episode.id != item.id) {
            item = episode
            bookmarks.clear()
            retry()
        }
        path = emptyList()
    }

    fun retry() {
        data = null
        version = null
        error = null
        subtitles.clear()
        path = emptyList()
        attempt++
    }

    fun loaded(value: Playable) {
        require(value.id == item.id)
        data = value
        version = value.versions.first()
    }

    fun selectVersion(value: Version) {
        version = matchVersion(value.key, checkNotNull(data).versions)
        error = null
        path = emptyList()
    }

    fun selectSubtitle(index: Int?) {
        val v = checkNotNull(version)
        require(index == null || v.textSubs.singleOrNull { it.n("Index").toInt() == index } != null)
        subtitles[v.key] = index
        error = null
        path = emptyList()
    }

    fun selectPlayer(target: VideoPlayer) {
        player = target
        error = null
        path = emptyList()
    }

    fun start(restart: Boolean = false) {
        if (pending != null || version == null) return
        path = emptyList()
        error = null
        pending = PlayRequest(player, if (restart) 0 else resume, subtitle)
    }

    fun returned(source: Version, code: Int, positionMs: Int) {
        if (source !== version) return
        when {
            code == 1 -> bookmarks[source.key] = 0
            code == 0 && canResume(positionMs, source.duration) -> bookmarks[source.key] = positionMs
            code == 4 -> error = "ViMu 播放失败，请换版本或播放器"
        }
    }
}

@Composable
private fun DetailRoute(
    state: DetailState, client: EmbyClient, actions: HomeActions, home: HomeState, close: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as MainActivity
    val item = state.item
    val id = state.showId
    LaunchedEffect(item.id, state.attempt) {
        try {
            if (item.type == "Series") {
                // Use an already known bookmark or next episode before asking for an index.
                val current = listOf(RowKind.RESUME, RowKind.NEXT_UP).firstNotNullOfOrNull { kind ->
                    home.rows.firstOrNull { it.kind == kind }?.items?.firstOrNull {
                        it.seriesId == item.id && it.isAvailableEpisode(item.id)
                    }
                }
                if (current != null) {
                    state.selectEpisode(current)
                } else {
                    state.seasons = client.seasons(item.id)
                    val season = state.seasons.initialSeason(null) ?: throw CheckFailure("no-season")
                    state.season = season
                    state.episodes = client.episodes(item.id, season)
                    state.selectEpisode(state.episodes.initialEpisode() ?: throw CheckFailure("no-episode"))
                }
            } else {
                state.loaded(activity.versions(item.id))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            state.error = when {
                item.type == "Series" -> "暂时找不到可播放的剧集，可手动选集"
                e is CheckFailure && e.why == "no-versions" -> "没有可直放的版本，可用 Emby 打开"
                else -> "无法读取片源，请重试或用 Emby 打开"
            }
        }
    }

    // Merely focusing an episode or a season never changes the current playback target.
    LaunchedEffect(state.panel == Panel.EPISODES, state.season?.id, state.listAttempt) {
        if (state.panel != Panel.EPISODES || id == null || state.episodes.isNotEmpty()) return@LaunchedEffect
        try {
            state.listError = false
            if (state.seasons.isEmpty()) state.seasons = client.seasons(id)
            val selected = state.season
            if (selected == null) {
                state.season = state.seasons.initialSeason(item.seasonNumber) ?: throw CheckFailure("no-season")
            } else {
                state.episodes = client.episodes(id, selected)
                state.listError = state.episodes.isEmpty()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            state.listError = true
        }
    }

    val request = state.pending
    LaunchedEffect(request) {
        if (request == null) return@LaunchedEffect
        val version = checkNotNull(state.version)
        try {
            activity.play(checkNotNull(state.data), version, request, state.position) { code, ms ->
                state.returned(version, code, ms)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            state.error = when {
                e is ActivityNotFoundException -> "未安装 ${request.player.label}，请更换播放器"
                e is CheckFailure && e.why in setOf("version-changed", "source-changed", "subtitle-changed") ->
                    "片源已变，请在播放选项中重新读取"
                request.subtitleIndex != null -> "无法播放，请尝试关闭外挂字幕或更换版本"
                else -> "无法直放，可换版本或用 Emby 打开"
            }
        } finally {
            if (state.pending === request) state.pending = null
        }
    }
    DetailScreen(state, actions, home.showBackdrops, close) {
        if (!actions.openItem(state.item, state.position)) {
            Toast.makeText(context, "没找到 Emby 客户端", Toast.LENGTH_SHORT).show()
        }
    }
}
