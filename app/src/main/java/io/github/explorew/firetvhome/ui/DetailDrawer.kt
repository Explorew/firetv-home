package io.github.explorew.firetvhome.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import io.github.explorew.firetvhome.emby.*

internal class Choice(
    val title: String, val value: String = "", val note: String = "", val selected: Boolean = false,
    val episode: EmbyItem? = null, val confirm: () -> Unit,
)

internal fun DetailState.choices(page: Panel, back: () -> Unit, emby: () -> Unit): List<Choice> = buildList {
    val v = version
    when (page) {
        Panel.OPTIONS -> {
            if (v != null) {
                add(Choice("版本", v.quality, v.detail) { open(Panel.VERSION) })
                add(Choice("音轨", v.audioText) { open(Panel.AUDIO) })
                add(Choice("字幕", v.subtitleText(subtitle)) { open(Panel.SUBTITLE) })
            }
            add(Choice("播放器", player.label) { open(Panel.PLAYER) })
            if (item.isEpisode && resume > 0) add(Choice("从头播放") { start(restart = true) })
            add(Choice("用 Emby 打开", confirm = emby))
            if (error != null) add(Choice("重新读取片源") { retry() })
        }
        Panel.VERSION -> data?.versions?.forEach { source ->
            add(Choice(source.quality, source.sizeText, source.technical, source == v) { selectVersion(source) })
        }
        Panel.AUDIO -> v?.audio?.forEachIndexed { i, track ->
            add(Choice(track.audioName, track.trackCodec, "音轨 ${i+1}", confirm = back))
        }
        Panel.SUBTITLE -> if (v != null) {
            if (player != VideoPlayer.KODI && v.textSubs.isNotEmpty()) {
                add(Choice("不加载外挂字幕", selected = subtitle == null) { selectSubtitle(null) })
                v.textSubs.forEach { track ->
                    val index = track.n("Index").toInt()
                    add(Choice(track.trackName(), "外挂 SRT", "字幕轨 $index", subtitle == index) {
                        selectSubtitle(index)
                    })
                }
            }
            v.subs.filter { it !in v.textSubs || player == VideoPlayer.KODI }.forEach { track ->
                val external = track.s("IsExternal") == "true"
                add(Choice(track.trackName(), track.trackCodec,
                    if (external) "当前无法加载此外挂字幕" else "内封 · 在 ${player.label} 中选择", confirm = back))
            }
        }
        Panel.PLAYER -> {
            add(Choice("ViMu", note = "支持续播和外挂字幕", selected = player == VideoPlayer.VIMU) {
                selectPlayer(VideoPlayer.VIMU)
            })
            add(Choice("Kodi", note = "从头播放，在播放器内选音轨和字幕", selected = player == VideoPlayer.KODI) {
                selectPlayer(VideoPlayer.KODI)
            })
            add(Choice("Just Player", note = "支持续播和外挂字幕", selected = player == VideoPlayer.JUST) {
                selectPlayer(VideoPlayer.JUST)
            })
            add(Choice("Emby", note = "打开 Emby 详情页", confirm = emby))
        }
        Panel.SEASONS -> seasons.forEach { entry ->
            add(Choice(entry.seasonTitle, selected = season?.id == entry.id) { showSeason(entry) })
        }
        Panel.EPISODES -> {
            if (seasons.isNotEmpty()) add(Choice(season?.seasonTitle ?: "选择季", "左键切换季") { open(Panel.SEASONS) })
            if (listError) {
                add(Choice("重新读取", note = "暂时没有可用的剧集") { listAttempt++ })
            } else if (episodes.isEmpty()) {
                add(Choice("正在读取剧集…", confirm = back))
            }
            episodes.forEach { episode ->
                val n = episode.episodeNumber?.let { "$it. " }.orEmpty()
                val length = episode.runtimeMinutes?.let { "$it 分钟" }.orEmpty()
                add(Choice(n + episode.name, note = length, selected = item.id == episode.id, episode = episode) {
                    selectEpisode(episode)
                })
            }
        }
    }
    if (isEmpty()) add(Choice(if (page == Panel.AUDIO) "暂无音轨信息" else "暂无可用字幕", confirm = back))
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DetailDrawer(
    state: DetailState, actions: HomeActions, page: Panel, back: () -> Unit, emby: () -> Unit,
) {
    val preview = LocalPreviewImages.current != null
    val shown = remember { Animatable(if (preview) 1f else 0f) }
    LaunchedEffect(Unit) { if (!preview) shown.animateTo(1f, Motion.enter(Motion.MENU_IN_MS)) }
    val note = when (page) {
        Panel.AUDIO -> "音轨仅供查看，请在 ${state.player.label} 中切换"
        Panel.SUBTITLE -> if (state.player == VideoPlayer.KODI) "Kodi 仅使用原片内封字幕" else
            "可预选外挂 SRT，内封字幕在播放器中切换"
        Panel.PLAYER, Panel.OPTIONS -> "外部播放进度不会同步到 Emby"
        else -> null
    }
    Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = .64f * shown.value) },
        contentAlignment = Alignment.CenterEnd) {
        Column(Modifier.width(380.dp).fillMaxHeight().graphicsLayer {
            translationX = (1f - shown.value) * 32.dp.toPx()
            alpha = shown.value
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }.background(Palette.Panel).focusProperties { exit = { FocusRequester.Cancel } }.focusGroup()
            .onPreviewKeyEvent {
                if (it.key == Key.DirectionLeft || it.key == Key.Menu) {
                    if (it.type == KeyEventType.KeyUp) {
                        if (it.key == Key.DirectionLeft && page == Panel.EPISODES && state.seasons.isNotEmpty()) {
                            state.open(Panel.SEASONS)
                        } else back()
                    }
                    true
                } else false
            }.padding(horizontal = 36.dp).padding(top = 42.dp, bottom = 26.dp)) {
            Text(page.title, style = TvType.PanelTitle, color = Color.White)
            if (note != null) Text(note, style = TvType.Note, color = Palette.Subtle, modifier = Modifier.padding(top = 9.dp))
            Spacer(Modifier.height(22.dp))
            val rows = state.choices(page, back, emby)
            // Keep the season control reachable even when returning to a very late episode.
            val pinned = if (page == Panel.EPISODES && state.seasons.isNotEmpty()) 1 else 0
            val initial = rows.indexOfFirst { it.selected }.coerceAtLeast(pinned)
            key(page, rows.size, initial, state.listError, pinned) {
                val focus = remember { FocusRequester() }
                if (pinned == 1) ChoiceRow(rows.first(), actions, 0, Modifier)
                val list = rememberLazyListState(initialFirstVisibleItemIndex = (initial - pinned - 1).coerceAtLeast(0))
                LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(rows.drop(pinned)) { i, choice ->
                        val index = i + pinned
                        ChoiceRow(choice, actions, index, if (initial == index) Modifier.focusRequester(focus) else Modifier)
                    }
                }
                LaunchedEffect(Unit) { if (!preview) focus.requestFocus() }
            }
        }
    }
}

@Composable
private fun ChoiceRow(option: Choice, actions: HomeActions, index: Int, modifier: Modifier) {
    val preview = LocalPreviewFocus.current == "detail:row$index"
    var focused by remember { mutableStateOf(preview) }
    val tint = if (focused) Color.Black else Color.White
    val secondary = if (focused) Palette.SubtleOnLight else Palette.Subtle
    Row(
        modifier.fillMaxWidth().height(if (option.note.isEmpty() && option.episode == null) 48.dp else 70.dp)
            .background(if (focused) Color.White else Color.Transparent, RoundedCornerShape(9.dp))
            .onFocusChanged { focused = it.isFocused || preview }
            .dpadClickable(option.confirm)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        option.episode?.let { episode ->
            val widthPx = with(LocalDensity.current) { 80.dp.roundToPx() }
            Box(Modifier.size(80.dp, 45.dp).clip(RoundedCornerShape(4.dp)).background(Palette.Surface)) {
                RemoteImage(actions.thumbUrl(episode, widthPx), null, 80.dp, 45.dp, Modifier.fillMaxSize())
                episode.progress?.let {
                    Spacer(Modifier.align(Alignment.BottomStart).fillMaxWidth(it).height(2.dp).background(Color.White))
                }
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(option.title, style = TvType.SettingTitle, color = tint, modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (option.value.isNotBlank()) Text(option.value, style = TvType.SettingValue, color = tint,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (option.selected) Icon(Icons.Outlined.Check, "当前选择", Modifier.padding(start = 7.dp).size(16.dp), tint)
            }
            if (option.note.isNotBlank()) Text(option.note, style = TvType.SettingNote, color = secondary,
                modifier = Modifier.padding(top = 3.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
