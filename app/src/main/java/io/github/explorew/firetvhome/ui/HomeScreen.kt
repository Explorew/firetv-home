package io.github.explorew.firetvhome.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List as ListIcon
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import io.github.explorew.firetvhome.HomeState
import io.github.explorew.firetvhome.MediaRow
import io.github.explorew.firetvhome.RowKind
import io.github.explorew.firetvhome.data.AppEntry
import io.github.explorew.firetvhome.emby.EmbyItem
import kotlinx.coroutines.delay
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the large area at the top of the screen describes. */
@Immutable
private sealed interface Spotlight {
    data class Media(val item: EmbyItem) : Spotlight
    data class App(val app: AppEntry, val pinned: Boolean) : Spotlight
    data class Message(val title: String, val body: String?, val eyebrow: String? = null) : Spotlight
}

/** What the long-press menu is open for. */
@Immutable
internal sealed interface MenuTarget {
    /** [queued]: the card is in the 待看 (push) row and can be removed from it. */
    data class Media(val item: EmbyItem, val allowDismiss: Boolean, val queued: Boolean = false) : MenuTarget
    data class App(val app: AppEntry) : MenuTarget
}

private val RowKind.allowsDismiss: Boolean get() = this == RowKind.RECOMMENDED || this == RowKind.LATEST

private val ScreenPadding = 52.dp
private const val BACKDROP_WIDTH_PX = 1280
private const val BACKDROP_HEIGHT_PX = 720
private const val LOGO_HEIGHT_PX = 180

@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    state: HomeState,
    actions: HomeActions,
    onOpenSettings: () -> Unit,
    onOpenSearch: () -> Unit,
    onPhoneLogin: () -> Unit,
    onManualLogin: () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val posterPx = with(density) { CardSizes.PosterHeight.roundToPx() }
    val widePx = with(density) { CardSizes.WideWidth.roundToPx() }

    // A launcher never closes on Back.
    SafeBackHandler(enabled = true) { }

    val previewFocus = LocalPreviewFocus.current
    // Written by every card on focus but never read during composition: moving through a
    // row must not recompose the whole screen. The debounced copy below drives the UI.
    val focusedState = remember { mutableStateOf(previewSpotlight(previewFocus, state)) }
    var focused by focusedState
    var userMoved by remember { mutableStateOf(false) }
    val firstFocus = remember { FocusRequester() }
    val previewMenuKey = LocalPreviewMenu.current
    var menu by remember { mutableStateOf(previewMenu(previewMenuKey, state)) }

    LaunchedEffect(actions) {
        actions.messages.collect { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    }

    val fallbackSpotlight: Spotlight = when {
        !state.loggedIn -> Spotlight.Message(
            title = "欢迎使用 FireTV Home",
            body = "连接你的 Emby 之后，这里会出现继续观看、下一集和为你挑的片子。用手机扫码登录，一分钟搞定。",
            eyebrow = "第一次使用",
        )
        state.rows.firstOrNull()?.items?.firstOrNull() != null -> Spotlight.Media(state.rows.first().items.first())
        state.loadingRows -> Spotlight.Message("正在载入你的片库", state.serverLabel, eyebrow = "Emby")
        state.rowsError != null -> Spotlight.Message("Emby 暂时连不上", state.rowsError, eyebrow = "连接问题")
        else -> Spotlight.Message("片库里还没有内容", "在 Emby 里看点什么，这里就会出现推荐。")
    }
    // Debounced so fast scrolling doesn't thrash text and artwork.
    val latestFallback by rememberUpdatedState(fallbackSpotlight)
    val initialSpotlight = remember { Snapshot.withoutReadObservation { focusedState.value } ?: fallbackSpotlight }
    val spotlight by produceState(initialValue = initialSpotlight) {
        snapshotFlow { focusedState.value ?: latestFallback }
            .distinctUntilChanged()
            .collectLatest {
                delay(110)
                value = it
            }
    }
    val spotlightItem = (spotlight as? Spotlight.Media)?.item
    val backdropUrl by produceState(
        initialValue = spotlightItem?.takeIf { state.showBackdrops }?.let { actions.backdropUrl(it, BACKDROP_WIDTH_PX) },
        spotlightItem,
        state.showBackdrops,
    ) {
        val url = spotlightItem?.takeIf { state.showBackdrops }?.let { actions.backdropUrl(it, BACKDROP_WIDTH_PX) }
        delay(if (url == null) 0 else 220)
        value = url
    }
    val ambient = rememberAmbientColor(
        backdropUrl ?: spotlightItem?.let { actions.posterUrl(it, posterPx) },
    )

    val openItem: (EmbyItem) -> Unit = remember(actions) {
        { item ->
            if (!actions.openItem(item)) {
                Toast.makeText(context, "没找到 Emby 客户端，请在“设置”里选择一个", Toast.LENGTH_LONG).show()
            }
        }
    }

    LaunchedEffect(state.updateMessage) {
        state.updateMessage?.let { focused = Spotlight.Message("安装更新", it, eyebrow = "更新") }
    }

    // Which row holds the first focus target; focus moves there whenever it changes,
    // until the user starts navigating on their own.
    val firstRowKey = when {
        !state.loggedIn -> "start"
        state.rows.isNotEmpty() -> state.rows.first().kind.name
        state.rowsError != null && !state.loadingRows -> "error"
        else -> "apps"
    }
    LaunchedEffect(firstRowKey, state.appsLoaded) {
        if (!userMoved) {
            delay(60)
            runCatching { firstFocus.requestFocus() }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown) userMoved = true
                false
            },
    ) {
        // Glow and backdrop live in one cached layer: it is redrawn only while they change,
        // so focus animations above it cost a single full-screen copy instead of four fills.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen),
        ) {
            AmbientBackground(ambient, Modifier.fillMaxSize())
            Backdrop(url = backdropUrl, modifier = Modifier.fillMaxSize())
        }

        Column(Modifier.fillMaxSize()) {
            TopBar(state, actions, onOpenSettings, onOpenSearch)
            SpotlightPanel(
                spotlight = spotlight,
                logoUrl = spotlightItem?.let { actions.logoUrl(it, LOGO_HEIGHT_PX) },
                modifier = Modifier
                    .padding(horizontal = ScreenPadding)
                    .height(198.dp)
                    .fillMaxWidth(0.56f),
            )
            // Rows never scroll themselves into view; a row that gains focus snaps its top to
            // the top of the list instead, so the row above is always fully out of sight.
            val listState = rememberLazyListState(initialFirstVisibleItemIndex = LocalPreviewScroll.current)
            val listScope = rememberCoroutineScope()
            val alignRow: (Int) -> Modifier = { index ->
                Modifier.onFocusChanged { focusState ->
                    if (focusState.hasFocus) listScope.launch { listState.animateScrollToItem(index) }
                }
            }
            CompositionLocalProvider(LocalBringIntoViewSpec provides NoBringIntoView) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(top = 6.dp, bottom = 140.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                var rowIndex = 0
                if (!state.loggedIn) {
                    val index = rowIndex++
                    item(key = "start") {
                        CardRow(title = "开始使用", modifier = alignRow(index)) {
                            item {
                                ActionCard(
                                    title = "手机扫码登录 Emby",
                                    subtitle = "在手机上填服务器和账号，不用遥控器打字",
                                    icon = Icons.Outlined.Phone,
                                    onClick = onPhoneLogin,
                                    accent = true,
                                    previewKey = "action:phone",
                                    onFocused = { focused = fallbackSpotlight },
                                    modifier = Modifier.focusRequester(firstFocus),
                                )
                            }
                            item {
                                ActionCard(
                                    title = "用遥控器输入",
                                    subtitle = "手机不在身边时用",
                                    icon = Icons.Outlined.Edit,
                                    onClick = onManualLogin,
                                    previewKey = "action:manual",
                                    onFocused = { focused = fallbackSpotlight },
                                )
                            }
                        }
                    }
                } else if (state.rows.isEmpty()) {
                    val index = rowIndex++
                    item(key = "status") {
                        if (state.rowsError != null && !state.loadingRows) {
                            CardRow(title = "Emby", modifier = alignRow(index)) {
                                item {
                                    ActionCard(
                                        title = "重新加载",
                                        subtitle = state.rowsError,
                                        icon = Icons.Outlined.Refresh,
                                        onClick = { actions.retry() },
                                        accent = true,
                                        previewKey = "action:retry",
                                        onFocused = { focused = fallbackSpotlight },
                                        modifier = Modifier.focusRequester(firstFocus),
                                    )
                                }
                                item {
                                    ActionCard(
                                        title = "检查登录设置",
                                        subtitle = state.serverLabel,
                                        icon = Icons.Outlined.Settings,
                                        onClick = onOpenSettings,
                                        previewKey = "action:settings",
                                        onFocused = { focused = fallbackSpotlight },
                                    )
                                }
                            }
                        } else {
                            Column {
                                CardRow(title = "继续观看") {
                                    items(4) { ShimmerCard(CardSizes.WideWidth, CardSizes.WideHeight) }
                                }
                                Spacer(Modifier.height(18.dp))
                                CardRow(title = "为你推荐") {
                                    items(8) { ShimmerCard(CardSizes.PosterWidth, CardSizes.PosterHeight) }
                                }
                            }
                        }
                    }
                }

                state.rows.forEachIndexed { position, row ->
                    val index = rowIndex++
                    item(key = "row-${row.kind}") {
                        MediaRowView(
                            row = row,
                            modifier = alignRow(index),
                            firstItemModifier = if (position == 0) Modifier.focusRequester(firstFocus) else Modifier,
                            imageUrl = { item ->
                                if (row.kind.isWide) actions.thumbUrl(item, widePx) else actions.posterUrl(item, posterPx)
                            },
                            onFocus = { focused = Spotlight.Media(it) },
                            onClick = openItem,
                            onMenu = { menu = MenuTarget.Media(it, row.kind.allowsDismiss, row.kind == RowKind.QUEUE) },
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
                        onFocus = { app, pinned -> focused = Spotlight.App(app, pinned) },
                        onClick = { app ->
                            if (!actions.openApp(app)) {
                                Toast.makeText(context, "打不开 ${app.label}", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onMenu = { app -> menu = MenuTarget.App(app) },
                        onSystemSettings = { actions.openSystemSettings() },
                        onSystemSettingsFocus = {
                            focused = Spotlight.Message("系统设置", "网络、显示与声音、开发者选项……都在 Fire TV 自带的设置里。", eyebrow = "Fire TV")
                        },
                    )
                }
            }
            }
        }

        menu?.let { target ->
            ItemMenu(
                target = target,
                actions = actions,
                posterPx = posterPx,
                widePx = widePx,
                onOpen = openItem,
                onPinChanged = { app, pinned -> focused = Spotlight.App(app, pinned) },
                onDismiss = { menu = null },
            )
        }
    }
}

@Composable
internal fun ItemMenu(
    target: MenuTarget,
    actions: HomeActions,
    posterPx: Int,
    widePx: Int,
    onOpen: (EmbyItem) -> Unit,
    onPinChanged: (AppEntry, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    when (target) {
        is MenuTarget.Media -> if (target.item.isPlaceholder) {
            PlaceholderMenu(target.item, actions, widePx, onOpen, onDismiss)
        } else {
            val item = target.item
            val art = actions.thumbUrl(item, widePx) ?: actions.backdropUrl(item, widePx)
            ActionMenu(
                eyebrow = if (item.isEpisode || item.type == "Series") "剧集" else "电影",
                title = item.displayTitle,
                subtitle = item.episodeLabel ?: item.year?.toString(),
                onDismiss = onDismiss,
                artwork = { RemoteImage(art, item.displayTitle, 192.dp, 108.dp, Modifier.fillMaxSize()) },
                actions = buildList {
                    add(MenuAction("open", "在 Emby 中打开", Icons.Outlined.PlayArrow) { onOpen(item) })
                    if (item.isEpisode && item.seriesId != null) {
                        add(MenuAction("series", "打开整部剧", Icons.AutoMirrored.Outlined.ListIcon) { actions.openSeries(item) })
                    }
                    if (item.isFavorite) {
                        add(MenuAction("fav", "取消收藏", Icons.Filled.Favorite, "同步到 Emby") { actions.setFavorite(item, false) })
                    } else {
                        add(MenuAction("fav", "收藏", Icons.Outlined.FavoriteBorder, "同步到 Emby") { actions.setFavorite(item, true) })
                    }
                    if (item.userData?.played == true) {
                        add(MenuAction("played", "标记为没看过", Icons.Outlined.Refresh) { actions.setPlayed(item, false) })
                    } else {
                        add(MenuAction("played", "标记为看过", Icons.Outlined.CheckCircle) { actions.setPlayed(item, true) })
                    }
                    if (target.allowDismiss) {
                        add(
                            MenuAction("dismiss", "不感兴趣", Icons.Outlined.Close, "不再推荐") { actions.dismiss(item) },
                        )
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
                eyebrow = "应用",
                title = app.label,
                subtitle = null,
                onDismiss = onDismiss,
                artwork = if (banner != null) {
                    { Image(banner, app.label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                } else {
                    null
                },
                actions = listOf(
                    MenuAction("open", "打开", Icons.Outlined.PlayArrow) { actions.openApp(app) },
                    MenuAction("pin", if (pinned) "取消固定" else "固定到最前面", Icons.Outlined.Star) {
                        actions.togglePin(app.packageName)
                        onPinChanged(app, !pinned)
                    },
                    MenuAction("info", "应用信息", Icons.Outlined.Info, "缓存、强制停止") { actions.openAppInfo(app) },
                    MenuAction("uninstall", "卸载", Icons.Outlined.Delete, "会再确认", destructive = true) {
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
    actions: HomeActions,
    widePx: Int,
    onOpen: (EmbyItem) -> Unit,
    onDismiss: () -> Unit,
) {
    ActionMenu(
        eyebrow = if (item.isPushedLink) "推送的视频" else "待看",
        title = item.displayTitle,
        subtitle = item.year?.toString(),
        onDismiss = onDismiss,
        artwork = { RemoteImage(actions.thumbUrl(item, widePx), item.displayTitle, 192.dp, 108.dp, Modifier.fillMaxSize()) },
        actions = buildList {
            if (item.isPushedLink) add(MenuAction("open", "打开视频", Icons.Outlined.PlayArrow) { onOpen(item) })
            add(MenuAction("unqueue", "从待看移除", Icons.Outlined.Close) { actions.removeFromQueue(item) })
        },
    )
}

private fun previewMenu(key: String?, state: HomeState): MenuTarget? {
    if (key == null) return null
    if (key.startsWith("item:")) {
        val id = key.removePrefix("item:")
        for (row in state.rows) {
            row.items.firstOrNull { it.id == id }?.let { return MenuTarget.Media(it, row.kind.allowsDismiss, row.kind == RowKind.QUEUE) }
        }
    }
    if (key.startsWith("app:")) {
        val pkg = key.removePrefix("app:")
        return state.apps.firstOrNull { it.packageName == pkg }?.let { MenuTarget.App(it) }
    }
    return null
}

private fun previewSpotlight(key: String?, state: HomeState): Spotlight? {
    if (key == null) return null
    if (key.startsWith("item:")) {
        val id = key.removePrefix("item:")
        return state.rows.flatMap { it.items }.firstOrNull { it.id == id }?.let { Spotlight.Media(it) }
    }
    if (key.startsWith("app:")) {
        val pkg = key.removePrefix("app:")
        return state.apps.firstOrNull { it.packageName == pkg }?.let { Spotlight.App(it, false) }
    }
    return null
}

private val RowKind.isWide: Boolean get() = this == RowKind.RESUME || this == RowKind.NEXT_UP

/** The ≡ button on the Fire TV remote opens the same menu as a long press. */
internal fun Modifier.menuKey(onMenu: () -> Unit): Modifier = onPreviewKeyEvent {
    if (it.key == Key.Menu && it.type == KeyEventType.KeyUp) {
        onMenu()
        true
    } else {
        false
    }
}

/** For the vertical list: rows are aligned explicitly when they gain focus. */
@OptIn(ExperimentalFoundationApi::class)
private val NoBringIntoView = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

// ---- rows ---------------------------------------------------------------------------------

@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
private fun CardRow(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    content: LazyListScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        RowHeader(title, subtitle, Modifier.padding(start = ScreenPadding, end = ScreenPadding, bottom = 8.dp))
        CompositionLocalProvider(
            LocalBringIntoViewSpec provides rememberEdgeScrollSpec(lead = ScreenPadding, trail = ScreenPadding + 64.dp),
        ) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRestorer(),
                // Vertical padding leaves room for the focused card's lift and shadow.
                contentPadding = PaddingValues(horizontal = ScreenPadding, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun MediaRowView(
    row: MediaRow,
    modifier: Modifier,
    firstItemModifier: Modifier,
    imageUrl: (EmbyItem) -> String?,
    onFocus: (EmbyItem) -> Unit,
    onClick: (EmbyItem) -> Unit,
    onMenu: (EmbyItem) -> Unit,
) {
    CardRow(title = row.title, subtitle = row.subtitle, modifier = modifier) {
        itemsIndexed(row.items, key = { _, item -> item.id }) { index, item ->
            val modifier = (if (index == 0) firstItemModifier else Modifier).menuKey { onMenu(item) }
            if (row.kind.isWide) {
                WideCard(
                    title = item.displayTitle,
                    subtitle = item.episodeLabel ?: item.year?.toString(),
                    trailing = if (row.kind == RowKind.RESUME) item.remainingMinutes?.let { "剩 $it 分钟" } else null,
                    imageUrl = imageUrl(item),
                    progress = if (row.kind == RowKind.RESUME) item.progress else null,
                    onClick = { onClick(item) },
                    onLongClick = { onMenu(item) },
                    favorite = item.isFavorite && row.kind != RowKind.FAVORITES,
                    previewKey = "item:${item.id}",
                    onFocused = { onFocus(item) },
                    modifier = modifier,
                )
            } else {
                PosterCard(
                    title = item.displayTitle,
                    imageUrl = imageUrl(item),
                    onClick = { onClick(item) },
                    onLongClick = { onMenu(item) },
                    favorite = item.isFavorite && row.kind != RowKind.FAVORITES,
                    previewKey = "item:${item.id}",
                    onFocused = { onFocus(item) },
                    modifier = modifier,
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
    CardRow(title = "应用", subtitle = "按住确认键：固定、应用信息、卸载", modifier = modifier) {
        if (!appsLoaded) {
            items(6) { ShimmerCard(CardSizes.AppWidth, CardSizes.AppHeight) }
            return@CardRow
        }
        itemsIndexed(apps, key = { _, app -> app.packageName }) { index, app ->
            val pinned = isPinned(app.packageName)
            AppCard(
                app = app,
                pinned = pinned,
                onClick = { onClick(app) },
                onLongClick = { onMenu(app) },
                onFocused = { onFocus(app, pinned) },
                modifier = (if (index == 0) firstItemModifier else Modifier).menuKey { onMenu(app) },
            )
        }
        item(key = "system-settings") {
            ActionCard(
                title = "系统设置",
                subtitle = null,
                icon = Icons.Outlined.Settings,
                onClick = onSystemSettings,
                width = CardSizes.AppWidth,
                height = CardSizes.AppHeight,
                previewKey = "action:system",
                onFocused = onSystemSettingsFocus,
                modifier = if (apps.isEmpty()) firstItemModifier else Modifier,
            )
        }
    }
}

// ---- top area -----------------------------------------------------------------------------

@Composable
private fun TopBar(state: HomeState, actions: HomeActions, onOpenSettings: () -> Unit, onOpenSearch: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = ScreenPadding, end = ScreenPadding, top = 24.dp, bottom = 2.dp)
            .height(48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val name = state.userName
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(Palette.Accent, Color(0xFF6A7CFF)))),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = name?.take(1)?.uppercase() ?: "⌂",
                style = MaterialTheme.typography.labelLarge,
                color = Palette.AccentDark,
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = name?.let { "${greeting()}，$it" } ?: "FireTV Home",
            style = MaterialTheme.typography.titleSmall,
            color = Palette.Text.copy(alpha = 0.86f),
        )
        Spacer(Modifier.weight(1f))
        val update = state.update
        if (update != null) {
            val progress = state.updateProgress
            PillButton(
                text = if (progress != null) "下载中 ${(progress * 100).toInt()}%" else "● 新版本 ${update.versionName}",
                highlighted = true,
                onClick = { actions.installUpdate() },
            )
            Spacer(Modifier.width(12.dp))
        }
        IconPill(Icons.Outlined.Search, "搜索", onClick = onOpenSearch)
        Spacer(Modifier.width(10.dp))
        IconPill(Icons.Outlined.Settings, "设置", onClick = onOpenSettings)
        Spacer(Modifier.width(22.dp))
        Clock()
    }
}

private fun greeting(): String {
    val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    return when (hour) {
        in 5..10 -> "早上好"
        in 11..13 -> "中午好"
        in 14..17 -> "下午好"
        else -> "晚上好"
    }
}

@Composable
fun PillButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, highlighted: Boolean = false) {
    Button(
        onClick = onClick,
        modifier = modifier.height(36.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
        scale = ButtonDefaults.scale(focusedScale = 1.06f),
        colors = ButtonDefaults.colors(
            containerColor = if (highlighted) Color(0xFF173350) else Color(0x1FFFFFFF),
            contentColor = if (highlighted) Palette.Accent else Palette.Text,
            focusedContainerColor = Palette.Text,
            focusedContentColor = Palette.Background,
        ),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun IconPill(icon: ImageVector, description: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.size(38.dp),
        contentPadding = PaddingValues(0.dp),
        shape = ButtonDefaults.shape(shape = CircleShape),
        scale = ButtonDefaults.scale(focusedScale = 1.1f),
        colors = ButtonDefaults.colors(
            containerColor = Color(0x1FFFFFFF),
            contentColor = Palette.Text,
            focusedContainerColor = Palette.Text,
            focusedContentColor = Palette.Background,
        ),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = description, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun Clock() {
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
        Text(
            text = time.format(Date(now)),
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Medium, fontSize = 26.sp),
            color = Palette.Text,
        )
        Text(text = date.format(Date(now)), style = MaterialTheme.typography.labelSmall, color = Palette.TextMuted)
    }
}

@Composable
private fun SpotlightPanel(spotlight: Spotlight, logoUrl: String?, modifier: Modifier = Modifier) {
    AnimatedContent(
        targetState = spotlight to logoUrl,
        transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
        label = "spotlight",
        modifier = modifier,
    ) { (s, logo) ->
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
            when (s) {
                is Spotlight.Media -> MediaDetails(s.item, logo)
                is Spotlight.App -> {
                    Eyebrow("应用")
                    Headline(s.app.label)
                    Spacer(Modifier.height(10.dp))
                    Body(
                        if (s.pinned) "已固定在最前面。按住确认键或按 ≡ 可以取消固定、查看应用信息或卸载。"
                        else "按确认键打开。按住确认键或按 ≡ 可以固定到最前面、查看应用信息或卸载。",
                    )
                }
                is Spotlight.Message -> {
                    s.eyebrow?.let { Eyebrow(it) }
                    Headline(s.title)
                    if (s.body != null) {
                        Spacer(Modifier.height(10.dp))
                        Body(s.body)
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaDetails(item: EmbyItem, logoUrl: String?) {
    Eyebrow(
        when {
            item.isEpisode -> "剧集"
            item.type == "Series" -> "剧集"
            item.type == "Movie" -> "电影"
            item.isPushedLink -> "推送的视频"
            item.isPlaceholder -> "待看"
            else -> "Emby"
        },
    )
    LogoOrTitle(logoUrl, item.displayTitle)
    Spacer(Modifier.height(10.dp))
    MetaLine(item)
    val overview = item.overview?.trim()
    if (!overview.isNullOrEmpty()) {
        Spacer(Modifier.height(10.dp))
        Body(overview, maxLines = 2)
    }
}

/** The title's logo artwork when the server has one; plain text otherwise (or while loading). */
@Composable
private fun LogoOrTitle(url: String?, title: String) {
    if (url == null) {
        Headline(title)
        return
    }
    val preview = LocalPreviewImages.current?.get(url)
    if (preview != null) {
        Image(
            bitmap = preview,
            contentDescription = title,
            contentScale = ContentScale.Fit,
            alignment = Alignment.CenterStart,
            modifier = Modifier
                .height(58.dp)
                .width(320.dp),
        )
        return
    }
    val context = LocalContext.current
    val painter = rememberAsyncImagePainter(
        remember(url) { ImageRequest.Builder(context).data(url).size(680, LOGO_HEIGHT_PX).build() },
    )
    if (painter.state is AsyncImagePainter.State.Success) {
        Image(
            painter = painter,
            contentDescription = title,
            contentScale = ContentScale.Fit,
            alignment = Alignment.CenterStart,
            modifier = Modifier
                .height(58.dp)
                .width(320.dp),
        )
    } else {
        Headline(title)
    }
}

@Composable
private fun MetaLine(item: EmbyItem) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (item.isFavorite) {
            Text("♥ 已收藏", style = MaterialTheme.typography.labelLarge, color = Palette.Favorite)
        }
        item.rating?.takeIf { it > 0 }?.let {
            Text(
                text = "★ " + String.format(Locale.US, "%.1f", it),
                style = MaterialTheme.typography.labelLarge,
                color = Color(0xFFFFD27A),
            )
        }
        val parts = buildList {
            item.episodeLabel?.let(::add)
            if (!item.isEpisode) item.year?.let { add(it.toString()) }
            item.runtimeMinutes?.let { add(formatRuntime(it)) }
            if (item.genres.isNotEmpty()) add(item.genres.take(3).joinToString(" / "))
        }
        if (parts.isNotEmpty()) {
            Text(
                text = parts.joinToString("  ·  "),
                style = MaterialTheme.typography.labelLarge,
                color = Palette.Text.copy(alpha = 0.86f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        item.officialRating?.takeIf { it.isNotBlank() }?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                color = Palette.TextMuted,
                modifier = Modifier
                    .border(1.dp, Palette.TextMuted.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            )
        }
    }
}

@Composable
private fun Eyebrow(text: String) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.5.sp),
        color = Palette.Accent,
        modifier = Modifier.padding(bottom = 6.dp),
    )
}

@Composable
private fun Headline(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.displaySmall.copy(fontSize = 38.sp, lineHeight = 46.sp),
        color = Palette.Text,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Body(text: String, maxLines: Int = 3) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = Palette.Text.copy(alpha = 0.72f),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun formatRuntime(minutes: Int): String =
    if (minutes >= 60) "${minutes / 60} 小时 ${minutes % 60} 分" else "$minutes 分钟"

// ---- backdrop -----------------------------------------------------------------------------

/**
 * Full-bleed artwork behind the top of the screen. It is alpha-masked (not painted over)
 * so it melts into the ambient background, and the next image is fetched off-screen and
 * swapped in only once it is in memory, so the crossfade never shows a blank frame.
 */
@Composable
private fun Backdrop(url: String?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val previews = LocalPreviewImages.current
    var displayed by remember { mutableStateOf(url?.takeIf { previews?.containsKey(it) == true }) }
    LaunchedEffect(url) {
        if (url == null) {
            displayed = null
            return@LaunchedEffect
        }
        if (previews?.containsKey(url) == true) {
            displayed = url
            return@LaunchedEffect
        }
        val result = context.imageLoader.execute(backdropRequest(context, url))
        if (result is SuccessResult) displayed = url
    }
    Box(modifier) {
        Crossfade(
            targetState = displayed,
            animationSpec = tween(500),
            label = "backdrop",
            modifier = Modifier
                .align(Alignment.TopEnd)
                .fillMaxWidth(0.74f)
                .fillMaxHeight(0.80f)
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                .drawWithContent {
                    drawContent()
                    drawRect(
                        Brush.horizontalGradient(0f to Color.Transparent, 0.45f to Color.Black, 1f to Color.Black),
                        blendMode = BlendMode.DstIn,
                    )
                    drawRect(
                        Brush.verticalGradient(0f to Color.Black, 0.55f to Color.Black.copy(alpha = 0.75f), 1f to Color.Transparent),
                        blendMode = BlendMode.DstIn,
                    )
                },
        ) { current ->
            if (current != null) {
                val preview = previews?.get(current)
                if (preview != null) {
                    Image(preview, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
                } else {
                    coil.compose.AsyncImage(
                        model = backdropRequest(context, current),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.TopCenter,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

private fun backdropRequest(context: Context, url: String): ImageRequest =
    ImageRequest.Builder(context)
        .data(url)
        .size(BACKDROP_WIDTH_PX, BACKDROP_HEIGHT_PX)
        .build()
