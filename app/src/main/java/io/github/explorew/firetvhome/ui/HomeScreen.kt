package io.github.explorew.firetvhome.ui

import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List as ListIcon
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import io.github.explorew.firetvhome.HomeState
import io.github.explorew.firetvhome.core.BrowsePosition
import io.github.explorew.firetvhome.MediaRow
import io.github.explorew.firetvhome.RowKind
import io.github.explorew.firetvhome.data.AppEntry
import io.github.explorew.firetvhome.emby.EmbyItem
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the hero (the big title over the backdrop) describes. */
@Immutable
private sealed interface Spotlight {
    data class Media(val item: EmbyItem) : Spotlight
    data class App(val app: AppEntry, val pinned: Boolean) : Spotlight
    data class Message(val title: String, val body: String?) : Spotlight
}

/** What the long-press menu is open for. */
@Immutable
internal sealed interface MenuTarget {
    /** [queued]: the card is in the 待看 (push) row and can be removed from it. */
    data class Media(val item: EmbyItem, val allowDismiss: Boolean, val queued: Boolean = false) : MenuTarget
    data class App(val app: AppEntry) : MenuTarget
}

/**
 * Focus to hero plumbing. Cards write [focused] on every move and nothing reads it during
 * composition. [settled] follows it once focus has rested for [Motion.HERO_DEBOUNCE_MS] and
 * is read only inside the hero and the backdrop, so moving along a row recomposes nothing:
 * the two cards whose focus changed only redraw.
 */
@Stable
private class SpotlightState(settled: Spotlight, fallback: Spotlight) {
    var focused by mutableStateOf<Spotlight?>(null)
    var fallback by mutableStateOf(fallback)
    var settled by mutableStateOf(settled)
}

/** A row as the home screen shows it. "接着看" is resume and next-up merged; "待看" stays its own row. */
@Immutable
private data class HomeRow(
    val key: String,
    val title: String,
    val subtitle: String?,
    val items: List<EmbyItem>,
    /** Landscape covers with a progress line (接着看); posters otherwise. */
    val wide: Boolean,
    val allowDismiss: Boolean,
    /** The 待看 row: its cards can be removed from it. */
    val queued: Boolean = false,
)

// Layout, in dp on the 960x540 dp screen (half the 1920 px design boards).
private val Edge = 56.dp
private val HeaderTop = 22.dp
private val HeaderHeight = 42.dp
/** The hero grows upwards from here. */
private val HeroBottom = 278.dp
private val RowsTop = 287.dp
private val TitleMaxWidth = 600.dp
private val OverviewWidth = 350.dp
private val HeroRise = 8.dp
private val RowGap = 8.dp
/** Room above and below the cards for the focused card's growth and ring. */
private val RowPadding = 12.dp
/** A focused card never comes closer than this to the right edge. */
private val RowTrail = 88.dp

private val FactsColor = Color.White.copy(alpha = 0.74f)
private val OverviewColor = Color.White.copy(alpha = 0.82f)
private val ClockDateColor = Color.White.copy(alpha = 0.82f)

@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    state: HomeState,
    actions: HomeActions,
    onOpenSettings: () -> Unit,
    onOpenSearch: () -> Unit,
    onPhoneLogin: () -> Unit,
    onManualLogin: () -> Unit,
    onOpenDiscovery: () -> Unit = {},
    restoreDiscovery: Boolean = false,
    restore: BrowsePosition? = null,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val posterPx = with(density) { CardSizes.PosterHeight.roundToPx() }
    val widePx = with(density) { CardSizes.WideWidth.roundToPx() }
    val wideHeightPx = with(density) { CardSizes.WideHeight.roundToPx() }
    val live = LocalPreviewImages.current == null

    // A launcher never closes on Back.
    SafeBackHandler(enabled = true) { }

    val rows = remember(state.rows) { homeRows(state.rows) }
    val details = LocalDetails.current
    // Keep the origin separate from the live focus. A recycled row can lose its requester
    // while the detail has focus, and switching episodes must not change the origin.
    var detailOrigin by remember(details) { mutableStateOf<BrowsePosition?>(null) }
    // A successful external handoff has no local overlay. Restore on the next
    // resume, including when the long-press menu closed before Emby took focus.
    var awaitingEmby by remember(details) { mutableStateOf(false) }
    if (live) LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { awaitingEmby = false }
    val anchor = detailOrigin ?: restore
    val restoredRow = remember(rows, anchor) { rows.indexOfFirst { it.key == anchor?.row } }
    val restoredCard = remember(rows, anchor) {
        rows.getOrNull(restoredRow)?.let { row -> anchor?.resolve(row.items.map { it.id }) } ?: -1
    }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = restoredRow.takeIf { it >= 0 } ?: LocalPreviewScroll.current,
    )
    val restoredFocus = remember { FocusRequester() }
    val focusedPosition = remember { mutableStateOf<(() -> BrowsePosition)?>(null) }
    val fallback = fallbackSpotlight(state, rows)
    val previewFocus = LocalPreviewFocus.current
    val spot = remember { SpotlightState(previewSpotlight(previewFocus, state, rows, actions) ?: fallback, fallback) }
    SideEffect { spot.fallback = fallback }
    if (live) {
        LaunchedEffect(spot) {
            snapshotFlow { spot.focused ?: spot.fallback }
                .distinctUntilChanged()
                .collectLatest {
                    delay(Motion.HERO_DEBOUNCE_MS)
                    spot.settled = it
                }
        }
    }

    val focusMemory = remember { FocusMemory() }
    val previewMenuKey = LocalPreviewMenu.current
    var menu by remember { mutableStateOf(previewMenu(previewMenuKey, state, rows)) }
    var userMoved by remember { mutableStateOf(false) }
    val firstFocus = remember { FocusRequester() }
    val discoveryFocus = remember { FocusRequester() }

    // The menu took focus away: give it back to the card it was opened from, or to the first
    // card when that one is gone (for example after "不感兴趣").
    LaunchedEffect(menu == null, details.visible, details, awaitingEmby) {
        if (details.visible) {
            detailOrigin = details.current?.position
            return@LaunchedEffect
        }
        if (menu != null || awaitingEmby) return@LaunchedEffect
        if (detailOrigin != null) {
            // Let the overlay release focus before restoring the original row and card.
            withFrameNanos { }
            if (restoredCard >= 0 && restoredRow in 0 until listState.layoutInfo.totalItemsCount) {
                if (listState.layoutInfo.visibleItemsInfo.none { it.index == restoredRow }) {
                    listState.scrollToItem(restoredRow)
                }
                if (runCatching { restoredFocus.requestFocus() }.isSuccess) {
                    detailOrigin = null
                    return@LaunchedEffect
                }
            }
            detailOrigin = null
        }
        if (focusMemory.last != null && !focusMemory.restore()) runCatching { firstFocus.requestFocus() }
    }

    LaunchedEffect(actions) {
        actions.messages.collect { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    }

    // TMDb art, when switched on (see TmdbArt): the settled title first, then cards on screen
    // (each card reports itself, see TrackOnScreen), then the rest of the rows in the
    // background while this screen is in front.
    val tmdbOn = live && TmdbArt.mode == TmdbArt.Mode.ON
    if (live) {
        val lifecycleOwner = LocalLifecycleOwner.current
        LaunchedEffect(lifecycleOwner) {
            TmdbArt.preload(context)
            TmdbArt.library = actions::libraryItems
            TmdbArt.setCardSize(widePx, wideHeightPx)
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                TmdbArt.setActive(true)
                try {
                    awaitCancellation()
                } finally {
                    TmdbArt.setActive(false)
                }
            }
        }
    }
    if (tmdbOn) {
        LaunchedEffect(rows) {
            TmdbArt.everything(rows.flatMap { it.items })
        }
        LaunchedEffect(spot) {
            snapshotFlow { spot.settled }.collect { settled ->
                (settled as? Spotlight.Media)?.item?.let(TmdbArt::focused)
            }
        }
    }
    LaunchedEffect(state.updateMessage) {
        state.updateMessage?.let { spot.focused = Spotlight.Message("安装更新", it) }
    }

    val openItem: (EmbyItem) -> Unit = remember(actions, details) {
        { item ->
            val position = focusedPosition.value?.invoke()?.takeIf { it.itemId == item.id }
            if (!details.openPreferred(item, position, actions)) {
                Toast.makeText(context, "无法打开此条目，请检查 Emby 客户端", Toast.LENGTH_LONG).show()
            } else if (!details.visible && !item.isPlaceholder && position != null) {
                detailOrigin = position
                awaitingEmby = true
            }
        }
    }

    // Which row holds the first focus target. Focus moves there whenever it changes, until
    // the user starts navigating on their own.
    val firstRowKey = when {
        !state.loggedIn -> "start"
        rows.isNotEmpty() -> rows.first().key
        state.rowsError != null && !state.loadingRows -> "error"
        else -> "apps"
    }
    LaunchedEffect(firstRowKey, state.appsLoaded) {
        if (!userMoved && menu == null && !details.visible) {
            delay(60)
            if (!userMoved && !details.visible) runCatching {
                when {
                    restoreDiscovery && state.loggedIn -> discoveryFocus.requestFocus()
                    restoredCard >= 0 && runCatching { restoredFocus.requestFocus() }.isSuccess -> userMoved = true
                    else -> firstFocus.requestFocus()
                }
            }
        }
    }

    CompositionLocalProvider(
        LocalFocusMemory provides focusMemory,
        LocalRememberRowFocus provides state.rememberRowFocus,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .onPreviewKeyEvent {
                    if (it.type == KeyEventType.KeyDown) userMoved = true
                    false
                },
        ) {
            val showBackdrops = state.showBackdrops
            BackdropLayer(sources = { size ->
                val item = (spot.settled as? Spotlight.Media)?.item
                if (showBackdrops && item != null) backdropSources(item, size, actions) else emptyList()
            })

            Box(
                Modifier
                    .padding(start = Edge)
                    .height(HeroBottom)
                    .widthIn(max = TitleMaxWidth),
                contentAlignment = Alignment.BottomStart,
            ) {
                Hero(spotlight = { spot.settled })
            }

            // Rows never scroll themselves into view. A row that gains focus snaps its top to
            // the top of the list instead, so the row above is always fully out of sight.
            val listScope = rememberCoroutineScope()
            val alignment = remember(listState, listScope) { HomeRowAlignment(listState, listScope) }
            val alignRow: (Int) -> Modifier = { index ->
                Modifier.onFocusChanged { focusState ->
                    if (focusState.hasFocus) alignment.align(index)
                }
            }
            CompositionLocalProvider(LocalBringIntoViewSpec provides NoBringIntoView) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = RowsTop),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 130.dp),
                    verticalArrangement = Arrangement.spacedBy(RowGap),
                ) {
                    var rowIndex = 0
                    if (!state.loggedIn) {
                        val index = rowIndex++
                        item(key = "start") {
                            CardRow(title = "开始使用", subtitle = null, gap = CardSizes.WideGap, modifier = alignRow(index)) {
                                item(key = "phone") {
                                    ActionCard(
                                        title = "手机扫码登录 Emby",
                                        subtitle = "在手机上填服务器和账号，不用遥控器打字",
                                        onClick = onPhoneLogin,
                                        accent = true,
                                        icon = Icons.Outlined.Phone,
                                        previewKey = "action:phone",
                                        onFocused = { spot.focused = null },
                                        modifier = Modifier.focusRequester(firstFocus),
                                    )
                                }
                                item(key = "manual") {
                                    ActionCard(
                                        title = "用遥控器输入",
                                        subtitle = "手机不在身边时用",
                                        onClick = onManualLogin,
                                        icon = Icons.Outlined.Edit,
                                        previewKey = "action:manual",
                                        onFocused = { spot.focused = null },
                                    )
                                }
                            }
                        }
                    } else if (rows.isEmpty()) {
                        val index = rowIndex++
                        item(key = "status") {
                            if (state.rowsError != null && !state.loadingRows) {
                                CardRow(title = "Emby", subtitle = null, gap = CardSizes.WideGap, modifier = alignRow(index)) {
                                    item(key = "retry") {
                                        ActionCard(
                                            title = "重新加载",
                                            subtitle = state.rowsError,
                                            onClick = { actions.retry() },
                                            accent = true,
                                            icon = Icons.Outlined.Refresh,
                                            previewKey = "action:retry",
                                            onFocused = { spot.focused = null },
                                            modifier = Modifier.focusRequester(firstFocus),
                                        )
                                    }
                                    item(key = "check") {
                                        ActionCard(
                                            title = "检查登录设置",
                                            subtitle = state.serverLabel,
                                            onClick = onOpenSettings,
                                            icon = Icons.Outlined.Settings,
                                            previewKey = "action:settings",
                                            onFocused = { spot.focused = null },
                                        )
                                    }
                                }
                            } else {
                                LoadingRows()
                            }
                        }
                    }

                    rows.forEachIndexed { position, row ->
                        val index = rowIndex++
                        item(key = row.key) {
                            MediaRowView(
                                row = row,
                                restoredIndex = if (position == restoredRow) restoredCard else -1,
                                restore = anchor,
                                restoredFocus = restoredFocus,
                                modifier = alignRow(index),
                                firstItemModifier = if (position == 0) Modifier.focusRequester(firstFocus) else Modifier,
                                imageUrl = { item ->
                                    when {
                                        row.wide -> TmdbArt.cardUrl(item, widePx)
                                        row.key == RowKind.PREMIERES.name -> continuePosterUrl(item, posterPx, actions)
                                        else -> actions.posterUrl(item, posterPx)
                                    }
                                },
                                trackArt = tmdbOn,
                                coverPosterUrl = { item -> continuePosterUrl(item, wideHeightPx, actions) },
                                onFocus = { item, capture ->
                                    focusedPosition.value = capture
                                    spot.focused = Spotlight.Media(item)
                                },
                                onClick = openItem,
                                onMenu = { menu = MenuTarget.Media(it, row.allowDismiss, row.queued) },
                            )
                        }
                    }

                    val appsIndex = rowIndex
                    item(key = "apps") {
                        AppsRow(
                            modifier = alignRow(appsIndex),
                            apps = state.apps,
                            appsLoaded = state.appsLoaded,
                            firstItemModifier = if (firstRowKey == "apps") Modifier.focusRequester(firstFocus) else Modifier,
                            isPinned = actions::isPinned,
                            onFocus = { app, pinned -> spot.focused = Spotlight.App(app, pinned) },
                            onClick = { app ->
                                if (!actions.openApp(app)) {
                                    Toast.makeText(context, "打不开 ${app.label}", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onMenu = { app -> menu = MenuTarget.App(app) },
                            onSystemSettings = { actions.openSystemSettings() },
                            onSystemSettingsFocus = {
                                spot.focused = Spotlight.Message("系统设置", "网络、显示与声音、开发者选项，都在 Fire TV 自带的设置里。")
                            },
                        )
                    }
                }
            }

            TopBar(
                state = state,
                onOpenDiscovery = onOpenDiscovery,
                discoveryFocus = discoveryFocus,
                onInstallUpdate = { actions.installUpdate() },
                onOpenSearch = onOpenSearch,
                onOpenSettings = onOpenSettings,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = Edge, end = Edge, top = HeaderTop)
                    .heightIn(min = HeaderHeight),
            )

            menu?.let { target ->
                ItemMenu(
                    target = target,
                    actions = actions,
                    posterPx = posterPx,
                    widePx = widePx,
                    onOpen = openItem,
                    onPinChanged = { app, pinned -> spot.focused = Spotlight.App(app, pinned) },
                    capture = { focusedPosition.value?.invoke() },
                    onDismiss = { menu = null },
                )
            }
        }
    }
}

// ---- hero -----------------------------------------------------------------------------------

/**
 * The big title, facts and synopsis. Exactly one version is ever composed: on a change the
 * old text fades out, is swapped, and the new text fades in while rising 8 dp. Both run in a
 * graphics layer without an offscreen buffer.
 */
@Composable
private fun Hero(spotlight: () -> Spotlight) {
    HeroTransition(spotlight) { HeroContent(it) }
}

@Composable
internal fun <T> HeroTransition(spotlight: () -> T, content: @Composable (T) -> Unit) {
    var shown by remember { mutableStateOf(Snapshot.withoutReadObservation(spotlight)) }
    val fade = remember { Animatable(1f) }
    val rise = remember { Animatable(0f) }
    val risePx = with(LocalDensity.current) { HeroRise.toPx() }
    val current by rememberUpdatedState(spotlight)
    if (LocalPreviewImages.current == null) {
        LaunchedEffect(Unit) {
            snapshotFlow { current() }.collectLatest { next ->
                if (next != shown) {
                    fade.animateTo(0f, Motion.exit<Float>(Motion.HERO_OUT_MS))
                    shown = next
                    rise.snapTo(risePx)
                }
                coroutineScope {
                    launch { rise.animateTo(0f, Motion.enter<Float>(Motion.HERO_IN_MS)) }
                    fade.animateTo(1f, Motion.enter<Float>(Motion.HERO_IN_MS))
                }
            }
        }
    }
    Column(
        Modifier.graphicsLayer {
            alpha = fade.value
            translationY = rise.value
            compositingStrategy = CompositingStrategy.ModulateAlpha
        },
    ) {
        content(shown)
    }
}

@Composable
private fun HeroContent(spotlight: Spotlight) {
    when (spotlight) {
        is Spotlight.Media -> {
            val item = spotlight.item
            HeroTitle(item.displayTitle, media = true)
            episodeLine(item)?.let { line ->
                Text(
                    text = line,
                    style = TvType.HeroEpisode,
                    color = Palette.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 5.dp),
                )
            }
            Facts(mediaFacts(item))
            item.overview?.trim()?.takeIf { it.isNotEmpty() }?.let { Overview(it) }
        }
        is Spotlight.App -> {
            HeroTitle(spotlight.app.label)
            if (spotlight.pinned) Facts(listOf("已固定在最前面"))
        }
        is Spotlight.Message -> {
            HeroTitle(spotlight.title)
            spotlight.body?.let { Overview(it) }
        }
    }
}

/** Keep long media titles on the shaded side, away from lettering in the artwork. */
@Composable
internal fun HeroTitle(text: String, media: Boolean = false) {
    val measurer = rememberTextMeasurer(cacheSize = 2)
    val density = LocalDensity.current
    val maxWidth = if (media) 380.dp else TitleMaxWidth
    val (label, style) = remember(text, density, media) {
        val base = TvType.HeroTitle.copy(letterSpacing = titleTracking(text))
        val max = with(density) { maxWidth.toPx() }
        val width = measurer.measure(text, base, softWrap = false, maxLines = 1).size.width
        if (width <= max) return@remember text to base
        val fit = base.fontSize.value * (max - 2) / width
        if (!media || fit >= 36f) return@remember text to base.copy(fontSize = fit.coerceAtLeast(36f).sp)
        val twoLines = base.copy(fontSize = 36.sp, lineHeight = 41.sp, lineBreak = LineBreak.Heading)
        val split = splitMixedTitle(text)
        val fits = split != text && measurer.measure(split, twoLines, softWrap = false).size.width <= max
        (if (fits) split else text) to twoLines
    }
    Text(
        text = label,
        style = style,
        color = Palette.Text,
        modifier = Modifier.widthIn(max = maxWidth),
        maxLines = if (media) 2 else 1,
        softWrap = media,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Facts(facts: List<String>) {
    if (facts.isEmpty()) return
    Row(Modifier.padding(top = 9.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        facts.forEach { fact ->
            // A year uses Latin digits while the other facts often use a CJK fallback font.
            Text(fact, modifier = Modifier.alignByBaseline(), style = TvType.Facts, color = FactsColor, maxLines = 1)
        }
    }
}

@Composable
private fun Overview(text: String) {
    Text(
        text = text,
        style = TvType.Overview,
        color = OverviewColor,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .padding(top = 8.dp)
            .width(OverviewWidth),
    )
}

internal fun mediaFacts(item: EmbyItem): List<String> = buildList {
    if (item.isPushedLink) add("推送的视频") else if (item.isPlaceholder) add("待看")
    item.year?.let { add(it.toString()) }
    if (!item.isEpisode) item.runtimeMinutes?.let { add(formatRuntime(it)) }
    if (item.genres.isNotEmpty()) add(item.genres.take(2).joinToString("、"))
}

private fun menuFacts(item: EmbyItem): List<String> = buildList {
    episodeLine(item)?.let { add(it) }
    item.year?.let { add(it.toString()) }
    if (!item.isEpisode) item.runtimeMinutes?.let { add(formatRuntime(it)) }
}

/** "第 3 集「Llamigos」", with the season when it is not the first. */
private fun episodeLine(item: EmbyItem): String? {
    if (!item.isEpisode) return null
    val episode = item.episodeNumber
    val season = item.seasonNumber
    val number = when {
        episode == null -> null
        season != null && season > 1 -> "第 $season 季第 $episode 集"
        else -> "第 $episode 集"
    }
    val name = item.name.trim().takeIf { it.isNotEmpty() && it != item.seriesName }?.let { "「$it」" }
    return listOfNotNull(number, name).joinToString("").ifEmpty { null }
}

private fun formatRuntime(minutes: Int): String = when {
    minutes < 60 -> "$minutes 分钟"
    minutes % 60 == 0 -> "${minutes / 60} 小时"
    else -> "${minutes / 60} 小时 ${minutes % 60} 分"
}

// ---- rows -----------------------------------------------------------------------------------

internal val LocalRememberRowFocus = staticCompositionLocalOf { false }

@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun CardRow(
    title: String,
    subtitle: String?,
    gap: Dp,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) {
    // Compose 1.7's focusRestorer pins a lazy item and can release it twice when a
    // row refreshes off focus. Save only the keyed child's identity, not its handle.
    val rowFocus = remember { FocusRequester() }
    val rememberRowFocus = LocalRememberRowFocus.current
    Column(modifier.fillMaxWidth()) {
        RowHeader(title, subtitle, Modifier.padding(start = Edge, end = Edge, bottom = 2.dp))
        CompositionLocalProvider(LocalBringIntoViewSpec provides rememberEdgeScrollSpec(lead = Edge, trail = RowTrail)) {
            LazyRow(
                state = state,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(rowFocus)
                    .focusProperties {
                        exit = { direction ->
                            val vertical = direction == FocusDirection.Up || direction == FocusDirection.Down
                            if (!vertical || rememberRowFocus) rowFocus.saveFocusedChild()
                            FocusRequester.Default
                        }
                        enter = { direction ->
                            // Only vertical moves change with the preference. Returning from
                            // menus should always restore the previously focused card.
                            val vertical = direction == FocusDirection.Up || direction == FocusDirection.Down
                            when {
                                vertical && !rememberRowFocus -> FocusRequester.Default
                                rowFocus.restoreFocusedChild() -> FocusRequester.Cancel
                                else -> FocusRequester.Default
                            }
                        }
                    },
                contentPadding = PaddingValues(horizontal = Edge, vertical = RowPadding),
                horizontalArrangement = Arrangement.spacedBy(gap),
                content = content,
            )
        }
    }
}

@Composable
private fun MediaRowView(
    row: HomeRow,
    restoredIndex: Int,
    restore: BrowsePosition?,
    restoredFocus: FocusRequester,
    modifier: Modifier,
    firstItemModifier: Modifier,
    imageUrl: (EmbyItem) -> String?,
    trackArt: Boolean,
    coverPosterUrl: (EmbyItem) -> String?,
    onFocus: (EmbyItem, () -> BrowsePosition) -> Unit,
    onClick: (EmbyItem) -> Unit,
    onMenu: (EmbyItem) -> Unit,
) {
    val previous = restore?.takeIf { restoredIndex >= 0 && it.index == restoredIndex }
    val scroll = rememberLazyListState(
        initialFirstVisibleItemIndex = previous?.first ?: restoredIndex.coerceAtLeast(0),
        initialFirstVisibleItemScrollOffset = previous?.offset ?: 0,
    )
    CardRow(
        title = row.title,
        state = scroll,
        subtitle = row.subtitle,
        gap = if (row.wide) CardSizes.WideGap else CardSizes.PosterGap,
        modifier = modifier,
    ) {
        itemsIndexed(row.items, key = { _, item -> item.id }) { index, item ->
            val itemModifier = (if (index == 0) firstItemModifier else Modifier)
                .then(if (index == restoredIndex) Modifier.focusRequester(restoredFocus) else Modifier)
                .menuKey { onMenu(item) }
            val focus = {
                onFocus(item) {
                    BrowsePosition(item.id, index, scroll.firstVisibleItemIndex.coerceAtMost(index),
                        row.key, scroll.firstVisibleItemScrollOffset)
                }
            }
            if (trackArt) TrackOnScreen(item, probe = row.wide)
            if (row.wide) {
                WideCard(
                    title = item.displayTitle,
                    imageUrl = imageUrl(item),
                    posterUrl = coverPosterUrl(item),
                    progress = item.progress,
                    onClick = { onClick(item) },
                    onLongClick = { onMenu(item) },
                    previewKey = "item:${item.id}",
                    onFocused = focus,
                    modifier = itemModifier,
                )
            } else {
                PosterCard(
                    title = item.displayTitle,
                    imageUrl = imageUrl(item),
                    onClick = { onClick(item) },
                    onLongClick = { onMenu(item) },
                    previewKey = "item:${item.id}",
                    onFocused = focus,
                    modifier = itemModifier,
                )
            }
        }
    }
}

@Composable
private fun AppsRow(
    modifier: Modifier,
    apps: List<AppEntry>,
    appsLoaded: Boolean,
    firstItemModifier: Modifier,
    isPinned: (String) -> Boolean,
    onFocus: (AppEntry, Boolean) -> Unit,
    onClick: (AppEntry) -> Unit,
    onMenu: (AppEntry) -> Unit,
    onSystemSettings: () -> Unit,
    onSystemSettingsFocus: () -> Unit,
) {
    CardRow(title = "应用", subtitle = null, gap = CardSizes.AppGap, modifier = modifier) {
        if (!appsLoaded) {
            items(6) { PlaceholderCard(CardSizes.AppWidth, CardSizes.AppHeight) }
            return@CardRow
        }
        itemsIndexed(apps, key = { _, app -> app.packageName }) { index, app ->
            AppCard(
                app = app,
                onClick = { onClick(app) },
                onLongClick = { onMenu(app) },
                onFocused = { onFocus(app, isPinned(app.packageName)) },
                modifier = (if (index == 0) firstItemModifier else Modifier).menuKey { onMenu(app) },
            )
        }
        item(key = "system-settings") {
            ActionCard(
                title = "系统设置",
                subtitle = null,
                onClick = onSystemSettings,
                width = CardSizes.AppWidth,
                height = CardSizes.AppHeight,
                icon = Icons.Outlined.Settings,
                previewKey = "action:system",
                onFocused = onSystemSettingsFocus,
                modifier = if (apps.isEmpty()) firstItemModifier else Modifier,
            )
        }
    }
}

/** While the first rows load: still placeholders where the cards will be. */
@Composable
private fun LoadingRows() {
    Column(verticalArrangement = Arrangement.spacedBy(RowGap)) {
        StaticRow("接着看", CardSizes.WideGap) {
            repeat(4) { PlaceholderCard(CardSizes.WideWidth, CardSizes.WideHeight) }
        }
        StaticRow("为你推荐", CardSizes.PosterGap) {
            repeat(8) { PlaceholderCard(CardSizes.PosterWidth, CardSizes.PosterHeight, CardSizes.PosterCorner) }
        }
    }
}

@Composable
private fun StaticRow(title: String, gap: Dp, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        RowHeader(title, null, Modifier.padding(start = Edge, end = Edge, bottom = 2.dp))
        Row(
            Modifier.padding(horizontal = Edge, vertical = RowPadding),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            content()
        }
    }
}

/** For the vertical list: rows are aligned explicitly when they gain focus. */
@OptIn(ExperimentalFoundationApi::class)
internal val NoBringIntoView = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

/** The ≡ button on the Fire TV remote opens the same menu as a long press. */
internal fun Modifier.menuKey(onMenu: () -> Unit): Modifier = onPreviewKeyEvent {
    if (it.key == Key.Menu && it.type == KeyEventType.KeyUp) {
        onMenu()
        true
    } else {
        false
    }
}

// ---- top bar --------------------------------------------------------------------------------

@Composable
private fun TopBar(
    state: HomeState,
    onOpenDiscovery: () -> Unit,
    discoveryFocus: FocusRequester,
    onInstallUpdate: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        val initial = state.userName?.trim()?.takeIf { state.loggedIn && it.isNotEmpty() }?.take(1)?.uppercase()
        if (initial != null) Avatar(initial)
        Spacer(Modifier.weight(1f))
        val update = state.update
        if (update != null) {
            val progress = state.updateProgress
            PillButton(
                text = if (progress != null) "下载中 ${(progress * 100).toInt()}%" else "新版本 ${update.versionName}",
                onClick = onInstallUpdate,
                highlighted = true,
            )
            Spacer(Modifier.width(9.dp))
        }
        if (state.loggedIn) {
            RoundButton(
                Compass, "发现", onOpenDiscovery, "top:discovery",
                Modifier.focusRequester(discoveryFocus).onFocusChanged {
                    if (it.isFocused) android.util.Log.d("Discovery", "entry focused")
                },
            )
            Spacer(Modifier.width(9.dp))
        }
        RoundButton(Icons.Outlined.Search, "搜索", onOpenSearch, previewKey = "top:search")
        Spacer(Modifier.width(9.dp))
        RoundButton(Icons.Outlined.Settings, "设置", onOpenSettings, previewKey = "top:settings")
        Spacer(Modifier.width(22.dp))
        Clock()
    }
}

@Composable
private fun Avatar(initial: String) {
    Box(
        Modifier
            .size(28.dp)
            .background(Palette.FillStrong, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(initial, style = TvType.Avatar, color = Palette.Text)
    }
}

/** A round icon button: a quiet disc that turns white when focused. */
@Composable
internal fun RoundButton(
    icon: ImageVector, description: String, onClick: () -> Unit, previewKey: String, modifier: Modifier = Modifier,
) {
    HeaderButton(onClick, previewKey, modifier.size(30.dp)) { tint ->
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(16.dp))
    }
}

@Composable
internal fun HeaderButton(
    onClick: () -> Unit, previewKey: String, modifier: Modifier, content: @Composable (Color) -> Unit,
) {
    val previewFocused = LocalPreviewFocus.current == previewKey
    var focused by remember { mutableStateOf(previewFocused) }
    val grow = remember { Animatable(if (previewFocused) 1.1f else 1f) }
    val scope = rememberCoroutineScope()
    Box(
        modifier
            .graphicsLayer {
                scaleX = grow.value
                scaleY = grow.value
            }
            .background(if (focused) Color.White else Palette.Fill, CircleShape)
            .onFocusChanged { state ->
                val now = state.isFocused || previewFocused
                if (now != focused) {
                    focused = now
                    scope.launch { grow.animateTo(if (now) 1.1f else 1f, Motion.enter<Float>(Motion.FOCUS_MS)) }
                }
            }
            .dpadClickable(click = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content(if (focused) Color.Black else Color.White)
    }
}

/** Small text button (update, back, sign in): quiet fill, white with black text when focused. */
@Composable
fun PillButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, highlighted: Boolean = false) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .height(30.dp)
            .background(
                when {
                    focused -> Color.White
                    highlighted -> Palette.FillStrong
                    else -> Palette.Fill
                },
                CircleShape,
            )
            .onFocusChanged { focused = it.isFocused }
            .dpadClickable(click = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = TvType.Pill, color = if (focused) Color.Black else Color.White, maxLines = 1)
    }
}

@Composable
internal fun Clock() {
    val lifecycleOwner = LocalLifecycleOwner.current
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lifecycleOwner) {
        // Ticks only while the screen is visible, once per minute on the minute.
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                delay(60_000 - now % 60_000 + 50)
            }
        }
    }
    val time = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val date = remember { SimpleDateFormat("M月d日 EEE", Locale.CHINA) }
    Column(horizontalAlignment = Alignment.End) {
        Text(time.format(Date(now)), style = TvType.ClockTime, color = Palette.Text, maxLines = 1, softWrap = false)
        Text(date.format(Date(now)), style = TvType.ClockDate, color = ClockDateColor, maxLines = 1, softWrap = false)
    }
}

// ---- long-press menu ------------------------------------------------------------------------

@Composable
internal fun ItemMenu(
    target: MenuTarget,
    actions: HomeActions,
    @Suppress("UNUSED_PARAMETER") posterPx: Int,
    @Suppress("UNUSED_PARAMETER") widePx: Int,
    onOpen: (EmbyItem) -> Unit,
    onPinChanged: (AppEntry, Boolean) -> Unit,
    onDismiss: () -> Unit,
    capture: () -> BrowsePosition? = { null },
) {
    val artPx = with(LocalDensity.current) { MenuArtWidth.roundToPx() }
    val artHeightPx = with(LocalDensity.current) { MenuArtHeight.roundToPx() }
    when (target) {
        is MenuTarget.Media -> if (target.item.isPlaceholder) {
            PlaceholderMenu(target.item, onOpen = onOpen, onRemove = { actions.removeFromQueue(it) }, onDismiss = onDismiss)
        } else {
            val item = target.item
            val details = LocalDetails.current
            var choosing by remember(item.id) { mutableStateOf(false) }
            var kodi by remember(item.id) { mutableStateOf(false) }
            if (choosing || kodi) {
                PlayerPicker(item, capture, onBack = { choosing = false; kodi = false },
                    onDismiss = onDismiss, kodi = kodi)
                return
            }
            val still = wideArtUrl(item, artPx, actions) ?: actions.backdropUrl(item, artPx)
            val poster = if (still == null) actions.posterUrl(item, artHeightPx) else null
            ActionMenu(
                title = item.displayTitle,
                facts = menuFacts(item),
                onDismiss = onDismiss,
                artwork = when {
                    still != null -> {
                        { RemoteImage(still, item.displayTitle, MenuArtWidth, MenuArtHeight, Modifier.fillMaxSize()) }
                    }
                    poster != null -> {
                        { PosterStill(poster, item.displayTitle, MenuArtWidth, MenuArtHeight, Modifier.fillMaxSize()) }
                    }
                    else -> null
                },
                actions = buildList {
                    val series = item.type == "Series"
                    val playable = (item.type == "Movie" || item.isEpisode) && !item.missing && !item.virtual && !item.placeholder
                    if (series || playable) {
                        add(MenuAction("details", "启动器详情", Icons.Outlined.Info,
                            if (series) "选集后可用 Kodi 播放" else null, leavesApp = true) {
                            details.show(item, capture())
                        })
                    }
                    if (playable) {
                        add(MenuAction("kodi", "用 Kodi 播放", Icons.Outlined.PlayArrow, "从头播放，多版本可选",
                            stayOpen = true) { kodi = true })
                    }
                    add(MenuAction("open", "在 Emby 中打开", Icons.Outlined.PlayArrow, leavesApp = true) { onOpen(item) })
                    if (playable) {
                        add(MenuAction("player", "选择版本播放", Icons.AutoMirrored.Outlined.ListIcon,
                            stayOpen = true) { choosing = true })
                    }
                    if (item.isEpisode && item.seriesId != null) {
                        add(MenuAction("series", "打开整部剧", Icons.AutoMirrored.Outlined.ListIcon, leavesApp = true) {
                            if (!actions.openSeries(item)) {
                                details.show(EmbyItem(item.seriesId, item.displayTitle, "Series"), capture())
                            }
                        })
                    }
                    if (item.isFavorite) {
                        add(MenuAction("fav", "取消收藏", Icons.Filled.Favorite) { actions.setFavorite(item, false) })
                    } else {
                        add(MenuAction("fav", "收藏", Icons.Outlined.FavoriteBorder) { actions.setFavorite(item, true) })
                    }
                    if (item.userData?.played == true) {
                        add(MenuAction("played", "标记为没看过", Icons.Outlined.Refresh) { actions.setPlayed(item, false) })
                    } else {
                        add(MenuAction("played", "标记为看过", Icons.Outlined.CheckCircle) { actions.setPlayed(item, true) })
                    }
                    if (target.allowDismiss) {
                        add(MenuAction("dismiss", "不感兴趣", Icons.Outlined.Close) { actions.dismiss(item) })
                    }
                    if (target.queued) {
                        add(MenuAction("unqueue", "从待看移除", Icons.Outlined.Close) { actions.removeFromQueue(item) })
                    }
                },
            )
        }
        is MenuTarget.App -> {
            val app = target.app
            val pinned = actions.isPinned(app.packageName)
            val banner = app.banner
            ActionMenu(
                title = app.label,
                facts = if (pinned) listOf("已固定在最前面") else emptyList(),
                onDismiss = onDismiss,
                artwork = if (banner != null) {
                    { Image(banner, app.label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                } else {
                    null
                },
                actions = listOf(
                    MenuAction("open", "打开", Icons.Outlined.PlayArrow, leavesApp = true) { actions.openApp(app) },
                    MenuAction("pin", if (pinned) "取消固定" else "固定到最前面", Icons.Outlined.Star) {
                        actions.togglePin(app.packageName)
                        onPinChanged(app, !pinned)
                    },
                    MenuAction("info", "应用信息", Icons.Outlined.Info, leavesApp = true) { actions.openAppInfo(app) },
                    MenuAction("uninstall", "卸载", Icons.Outlined.Delete, destructive = true, leavesApp = true) {
                        actions.uninstall(app)
                    },
                ),
            )
        }
    }
}

/** Menu for a pushed 待看 card that isn't in the Emby library (a video link or a missing title). */
@Composable
private fun PlaceholderMenu(
    item: EmbyItem,
    onOpen: (EmbyItem) -> Unit,
    onRemove: (EmbyItem) -> Unit,
    onDismiss: () -> Unit,
) {
    ActionMenu(
        title = item.displayTitle,
        facts = listOfNotNull(if (item.isPushedLink) "推送的视频" else "待看", item.year?.toString()),
        onDismiss = onDismiss,
        actions = buildList {
            if (item.isPushedLink) add(MenuAction("open", "打开视频", Icons.Outlined.PlayArrow, leavesApp = true) { onOpen(item) })
            add(MenuAction("unqueue", "从待看移除", Icons.Outlined.Close) { onRemove(item) })
        },
    )
}

// ---- state helpers --------------------------------------------------------------------------

private fun homeRows(rows: List<MediaRow>): List<HomeRow> {
    val out = ArrayList<HomeRow>(rows.size)
    // 待看 (pushed from a phone or an AI) comes first, as its own row.
    rows.firstOrNull { it.kind == RowKind.QUEUE && it.items.isNotEmpty() }?.let { queue ->
        out += HomeRow("queue", queue.title, queue.subtitle, queue.items, wide = false, allowDismiss = false, queued = true)
    }
    val continuing = rows
        .filter { it.kind == RowKind.RESUME || it.kind == RowKind.NEXT_UP }
        .sortedBy { if (it.kind == RowKind.RESUME) 0 else 1 }
    if (continuing.isNotEmpty()) {
        // One card per show: an episode in progress wins over the same show's next episode.
        val seen = HashSet<String>()
        val items = continuing.flatMap { it.items }.filter { seen.add(it.seriesId ?: it.id) }
        if (items.isNotEmpty()) {
            out += HomeRow("continue", "接着看", null, items, wide = true, allowDismiss = false)
        }
    }
    for (row in rows) {
        if (row.kind == RowKind.RESUME || row.kind == RowKind.NEXT_UP || row.kind == RowKind.QUEUE || row.items.isEmpty()) continue
        out += HomeRow(
            key = row.kind.name,
            title = row.title,
            subtitle = row.subtitle,
            items = row.items,
            wide = false,
            allowDismiss = row.kind == RowKind.RECOMMENDED || row.kind == RowKind.PREMIERES,
        )
    }
    return out
}

private fun fallbackSpotlight(state: HomeState, rows: List<HomeRow>): Spotlight = when {
    !state.loggedIn -> Spotlight.Message(
        "连接你的 Emby",
        "用手机扫码登录，一分钟搞定。登录以后，这里会出现接着看、收藏和为你挑的片子。",
    )
    rows.firstOrNull()?.items?.firstOrNull() != null -> Spotlight.Media(rows.first().items.first())
    state.loadingRows -> Spotlight.Message("正在载入片库", state.serverLabel)
    state.rowsError != null -> Spotlight.Message("Emby 暂时连不上", state.rowsError)
    else -> Spotlight.Message("片库里还没有内容", "在 Emby 里看点什么，这里就会出现推荐。")
}

/** The detail menu can show the actual episode still. */
private fun wideArtUrl(item: EmbyItem, widthPx: Int, actions: HomeActions): String? {
    if (item.isEpisode && item.imageTags["Primary"] != null) return actions.thumbUrl(item, widthPx)
    return TmdbArt.url(item, widthPx) ?: actions.thumbUrl(item, widthPx)
}

/** Emby otherwise falls back to the episode's own Primary, usually a frame from the episode. */
internal fun continuePosterUrl(item: EmbyItem, heightPx: Int, actions: HomeActions): String? {
    if (item.isEpisode && (item.seriesId.isNullOrBlank() || item.seriesPrimaryImageTag.isNullOrBlank())) return null
    return actions.posterUrl(item, heightPx)
}

/** Tells [TmdbArt] a card is on screen, so its art is looked up before the rest. */
@Composable
private fun TrackOnScreen(item: EmbyItem, probe: Boolean) {
    DisposableEffect(item.id, probe) {
        TmdbArt.onScreen(item, probe)
        onDispose { TmdbArt.offScreen(item) }
    }
}

// Read inside the backdrop's snapshotFlow: TMDb art found later fades in by itself.
// Only URL construction is eager. A successful load skips all remaining requests.
internal fun backdropSources(
    item: EmbyItem,
    size: BackdropSize,
    actions: HomeActions,
    tmdb: (EmbyItem, Int) -> String? = TmdbArt::url,
): List<BackdropSource> = buildList {
    val hd = BackdropSize.HD
    val regular = tmdb(item, hd.width)
    if (size != hd) {
        tmdb(item, size.width)?.takeIf { it != regular }?.let { add(BackdropSource(it, size)) }
    }
    regular?.let { add(BackdropSource(it, size)) }
    val backdrop = actions.backdropUrl(item, size.width)
    backdrop?.let { add(BackdropSource(it, size)) }
    // Emby may only have an episode still or a Thumb. thumbUrl can alias the backdrop.
    actions.thumbUrl(item, size.width)?.takeIf { it != backdrop }?.let { add(BackdropSource(it, size)) }
    actions.posterUrl(item, FIELD_POSTER_HEIGHT_PX)?.let { add(BackdropSource(it, hd, colorField = true)) }
}

private fun previewMenu(key: String?, state: HomeState, rows: List<HomeRow>): MenuTarget? {
    if (key == null) return null
    if (key.startsWith("item:")) {
        val id = key.removePrefix("item:")
        for (row in rows) row.items.firstOrNull { it.id == id }?.let { return MenuTarget.Media(it, row.allowDismiss, row.queued) }
    }
    if (key.startsWith("app:")) {
        val pkg = key.removePrefix("app:")
        return state.apps.firstOrNull { it.packageName == pkg }?.let { MenuTarget.App(it) }
    }
    return null
}

private fun previewSpotlight(key: String?, state: HomeState, rows: List<HomeRow>, actions: HomeActions): Spotlight? {
    if (key == null) return null
    if (key.startsWith("item:")) {
        val id = key.removePrefix("item:")
        return rows.firstNotNullOfOrNull { row -> row.items.firstOrNull { it.id == id } }?.let { Spotlight.Media(it) }
    }
    if (key.startsWith("app:")) {
        val pkg = key.removePrefix("app:")
        return state.apps.firstOrNull { it.packageName == pkg }?.let { Spotlight.App(it, actions.isPinned(pkg)) }
    }
    return null
}
