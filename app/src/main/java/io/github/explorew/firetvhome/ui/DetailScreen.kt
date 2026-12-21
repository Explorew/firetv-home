package io.github.explorew.firetvhome.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import io.github.explorew.firetvhome.emby.*

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DetailScreen(
    state: DetailState, actions: HomeActions, showBackdrops: Boolean, close: () -> Unit, emby: () -> Unit,
) {
    val preview = LocalPreviewImages.current != null
    val first = remember { FocusRequester() }
    val back = remember { FocusRequester() }
    val shown = remember { Animatable(if (preview) 1f else 0f) }
    val panel = state.panel
    val item = state.item
    val artwork = if (state.original.type == "Series") state.original else item
    val extra = state.data?.metadata
    val ready = state.version != null
    val busy = state.pending != null
    val series = !state.showId.isNullOrBlank()
    val resume = state.resume
    val retry = !ready && state.error != null
    val restart = !series && resume > 0
    val secondary = series || restart || retry
    val openOptions = { state.open(Panel.OPTIONS) }
    val goBack = { state.back(close) }
    SafeBackHandler(onBack = goBack)
    LaunchedEffect(Unit) { if (!preview) shown.animateTo(1f, Motion.enter(Motion.PAGE_IN_MS)) }
    LaunchedEffect(panel, item.id, busy) {
        if (!preview && panel == null) first.requestFocus()
    }

    Box(Modifier.fillMaxSize().focusProperties { exit = { FocusRequester.Cancel } }.focusGroup()) {
        BackdropLayer(
            sources = { size ->
                if (!showBackdrops) emptyList() else {
                    val candidates = backdropSources(artwork, size, actions)
                    if (extra == null || candidates.any { !it.colorField }) candidates
                    else backdropSources(extra, size, actions).ifEmpty { candidates }
                }
            },
            layout = BackdropLayout.DETAIL,
        )
        Box(Modifier.fillMaxSize().menuKey(openOptions)) {
            PageClock()
            RoundButton(Icons.AutoMirrored.Outlined.ArrowBack, "返回", goBack, "detail:back",
                Modifier.padding(start = 56.dp, top = 30.dp).focusRequester(back))
            Column(
                Modifier.align(Alignment.BottomStart).padding(start = 56.dp, bottom = 72.dp)
                    .width(384.dp).graphicsLayer {
                        alpha = shown.value
                        translationY = (1f - shown.value) * 8.dp.toPx()
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    },
            ) {
                DetailHeading(item, artwork, extra, actions)
                Spacer(Modifier.height(22.dp))
                val version = state.version
                when {
                    busy -> HintLine("正在核对原片…")
                    state.error != null -> HintLine(state.error.orEmpty())
                    item.type == "Series" -> HintLine("正在查找剧集…")
                    version == null -> HintLine("正在读取片源…")
                    else -> InfoRow(version, state, back)
                }
                Spacer(Modifier.height(13.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val label = when {
                        busy -> "准备播放…"
                        retry -> "重新读取"
                        !ready -> "读取中…"
                        state.player == VideoPlayer.KODI -> "Kodi 从头播放"
                        resume > 0 -> "继续播放"
                        else -> "播放"
                    }
                    // One fixed baseline for the title and time. No standalone triangle,
                    // no scaling that shifts the top and bottom edges of adjacent buttons.
                    val width = when {
                        secondary || state.player == VideoPlayer.KODI -> 180.dp
                        ready && !busy -> 100.dp
                        else -> 140.dp
                    }
                    Action("play", Modifier.width(width).focusRequester(first), {
                        if (retry) state.retry() else state.start()
                    }) { tint ->
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                            horizontalArrangement = if (resume > 0 && !busy) Arrangement.SpaceBetween else Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(label, style = TvType.SettingTitle, color = tint,
                                maxLines = 1, modifier = Modifier.alignByBaseline())
                            if (resume > 0 && !busy) {
                                Text(playTime(resume), color = tint.copy(alpha = .72f),
                                    style = TvType.Note.copy(fontFeatureSettings = "tnum"),
                                    modifier = Modifier.alignByBaseline(), maxLines = 1)
                            }
                        }
                    }
                    if (secondary) {
                        Action("secondary", Modifier.width(140.dp), {
                            if (!busy) when {
                                series -> state.open(Panel.EPISODES)
                                retry -> emby()
                                else -> state.start(restart = true)
                            }
                        }) { tint ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                if (restart) Icon(Icons.Outlined.Refresh, null, tint = tint, modifier = Modifier.size(18.dp))
                                Text(when {
                                    series -> "选集"
                                    retry -> "用 Emby 打开"
                                    else -> "从头播放"
                                }, style = TvType.SettingTitle, color = tint, maxLines = 1)
                            }
                        }
                    }
                    Action("options", Modifier.width(44.dp), openOptions) { tint ->
                        Icon(Icons.Outlined.MoreVert, "播放选项", Modifier.size(20.dp).rotate(90f), tint)
                    }
                }
            }
        }
        if (panel != null) DetailDrawer(state, actions, panel, goBack, emby)
    }
}

@Composable
private fun DetailHeading(item: EmbyItem, artwork: EmbyItem, extra: EmbyItem?, actions: HomeActions) {
    val height = with(LocalDensity.current) { 100.dp.roundToPx() }
    val logo = actions.logoUrl(artwork, height) ?: extra?.let { actions.logoUrl(it, height) }
    var failed by remember(logo) { mutableStateOf(false) }
    if (logo == null || failed) {
        HeroTitle(artwork.displayTitle, media = true)
    } else {
        RemoteImage(logo, artwork.displayTitle, 280.dp, 100.dp, Modifier.size(280.dp, 100.dp),
            contentScale = ContentScale.Fit, alignment = Alignment.BottomStart, onFailed = { failed = true })
    }
    Spacer(Modifier.height(18.dp))
    val facts = if (item.isEpisode) {
        val number = listOfNotNull(item.seasonNumber?.let { "第 $it 季" },
            item.episodeNumber?.let { "第 $it 集" }).joinToString("  ")
        listOf(number, item.name, item.runtimeMinutes?.let { "$it 分钟" }.orEmpty())
    } else mediaFacts(item.copy(
        year = item.year ?: extra?.year, runTimeTicks = item.runTimeTicks ?: extra?.runTimeTicks,
        genres = item.genres.ifEmpty { extra?.genres.orEmpty() },
    ))
    Text(facts.filter { it.isNotBlank() }.joinToString("    "), style = TvType.Facts,
        color = Color(0xFFCCCCCE), maxLines = 1, overflow = TextOverflow.Ellipsis)
    val synopsis = item.overview?.takeIf { it.isNotBlank() } ?: extra?.overview
    if (!synopsis.isNullOrBlank()) {
        Spacer(Modifier.height(9.dp))
        Text(synopsis.trim(), style = TvType.Overview.copy(fontSize = 16.sp),
            color = Color(0xFFE1E1E3), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun HintLine(value: String) {
    Box(Modifier.height(32.dp), contentAlignment = Alignment.CenterStart) {
        Text(value, style = TvType.SettingValue, color = Palette.Subtle, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun InfoRow(v: Version, state: DetailState, back: FocusRequester) {
    Row(Modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically) {
        Fact(Panel.VERSION, v.quality, Modifier.weight(1.6f), Alignment.CenterStart, state, back, v.sizeText)
        Separator()
        Fact(Panel.AUDIO, v.audioText, Modifier.weight(1f), Alignment.Center, state, back)
        Separator()
        Fact(Panel.SUBTITLE, v.subtitleText(state.subtitle), Modifier.weight(.8f), Alignment.CenterEnd, state, back)
    }
}

@Composable
private fun Separator() {
    Spacer(Modifier.size(1.dp, 11.dp).background(Color.White.copy(alpha = .22f)))
}

@Composable
private fun Fact(
    page: Panel, value: String, modifier: Modifier, alignment: Alignment, state: DetailState,
    back: FocusRequester, suffix: String = "",
) {
    val preview = LocalPreviewFocus.current == "detail:${page.name}"
    var focused by remember { mutableStateOf(preview) }
    Box(modifier.fillMaxHeight().focusProperties { up = back }
        .onFocusChanged { focused = it.isFocused || preview }
        .dpadClickable({ state.open(page) }), contentAlignment = alignment) {
        Column(Modifier.width(IntrinsicSize.Max)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val tint = if (focused) Color.White else Color(0xFFC7C7C9)
                Text(value, color = tint, style = TvType.SettingValue.copy(fontSize = 13.5.sp,
                    fontWeight = if (focused) FontWeight.Medium else FontWeight.Normal),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.alignByBaseline())
                if (suffix.isNotEmpty()) Text(suffix, color = tint.copy(alpha = .85f), style = TvType.Hint,
                    maxLines = 1, modifier = Modifier.alignByBaseline())
            }
            Spacer(Modifier.fillMaxWidth().height(1.dp).background(if (focused) Color.White else Color.Transparent))
        }
    }
}

@Composable
private fun Action(key: String, modifier: Modifier, click: () -> Unit, content: @Composable (Color) -> Unit) {
    val preview = LocalPreviewFocus.current == "detail:$key"
    var focused by remember { mutableStateOf(preview) }
    val fill by animateColorAsState(if (focused) Color.White else Palette.Fill,
        Motion.enter(Motion.FOCUS_MS), label = "button fill")
    val tint by animateColorAsState(if (focused) Color.Black else Color.White,
        Motion.enter(Motion.FOCUS_MS), label = "button text")
    Box(modifier.height(44.dp).background(fill, CircleShape)
        .onFocusChanged { focused = it.isFocused || preview }
        .dpadClickable(click), contentAlignment = Alignment.Center) {
        content(tint)
    }
}
