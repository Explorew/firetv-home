@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package io.github.explorew.firetvhome.ui

import android.util.Log
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import io.github.explorew.firetvhome.HomeState
import io.github.explorew.firetvhome.HomeViewModel
import io.github.explorew.firetvhome.RowKind
import io.github.explorew.firetvhome.core.Discovery
import io.github.explorew.firetvhome.core.DiscoveryBoard
import io.github.explorew.firetvhome.core.DiscoveryEntry
import io.github.explorew.firetvhome.core.DiscoveryFilter
import io.github.explorew.firetvhome.data.Shelf
import io.github.explorew.firetvhome.emby.EmbyItem
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

internal val Compass by lazy {
    ImageVector.Builder("Compass", 24.dp, 24.dp, 24f, 24f).apply {
        path(stroke = SolidColor(Color.White), strokeLineWidth = 1.8f) {
            moveTo(12f, 2f)
            arcToRelative(10f, 10f, 0f, true, true, 0f, 20f)
            arcToRelative(10f, 10f, 0f, true, true, 0f, -20f)
        }
        path(fill = SolidColor(Color.White)) {
            moveTo(17.9f, 6.1f)
            lineTo(14.2f, 14.2f)
            lineTo(6.1f, 17.9f)
            lineTo(9.8f, 9.8f)
            close()
        }
    }.build()
}

@Composable
internal fun DiscoveryRoute(vm: HomeViewModel, state: HomeState, actions: HomeActions, onBack: () -> Unit) {
    val catalog = vm.discovery
    val shelves by catalog.shelves.collectAsStateWithLifecycle()
    val shows = state.rows.firstOrNull { it.kind == RowKind.PREMIERES }?.items.orEmpty()
    var board by rememberSaveable { mutableStateOf(DiscoveryBoard.MOVIES) }
    var retry by remember(board) { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(board, retry, owner) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            catalog.load(board, force = retry > 0 && shelves[board]?.error != null)
        }
    }
    val shelf = if (board == DiscoveryBoard.SHOWS) {
        remember(shows) { Shelf(shows.mapIndexed { i, item -> DiscoveryEntry(item, i + 1) }) }
    } else shelves[board] ?: Shelf(loading = true)
    DiscoveryScreen(
        board, shelf, state.showBackdrops, actions,
        onBoard = { board = it }, onRetry = { retry++ }, onBack = onBack,
    )
}

private val GridLeft = 410.dp
private val GridTop = 124.dp
private val Gutter = 18.dp
private val RowInset = 11.dp
private val RowHeight = CardSizes.PosterHeight + RowInset * 2
private val GridHeight = RowHeight * Discovery.ROWS
private val GridBottom = GridTop + GridHeight - RowInset * 2
private val GridWidth = CardSizes.PosterWidth * Discovery.COLUMNS + Gutter * (Discovery.COLUMNS - 1)

@Composable
internal fun DiscoveryScreen(
    board: DiscoveryBoard,
    shelf: Shelf,
    showBackdrops: Boolean,
    actions: HomeActions,
    onBoard: (DiscoveryBoard) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
) {
    val live = LocalPreviewImages.current == null
    val preview = LocalPreviewFocus.current
    val context = LocalContext.current
    val posterPx = with(LocalDensity.current) { CardSizes.PosterHeight.roundToPx() }
    var filter by rememberSaveable(board) { mutableStateOf(DiscoveryFilter.ALL) }
    val entries = remember(shelf.entries, filter) { shelf.entries.filter(filter::includes) }
    val heading = remember { FocusRequester() }
    val tabs = remember { DiscoveryFilter.entries.map { FocusRequester() } }
    val previewPicker = LocalPreviewMenu.current == "boards"
    val picker = remember { MutableTransitionState(previewPicker) }
    var menu by remember { mutableStateOf<EmbyItem?>(null) }
    val memory = remember(board, filter) { FocusMemory() }
    val remembered = rememberSaveable(board, filter) { mutableIntStateOf(0) }
    val first = remember(board, filter) {
        entries.indexOfFirst { preview == "item:${it.item.id}" }.takeIf { it >= 0 }
            ?: Snapshot.withoutReadObservation { remembered.intValue }
    }
    // Stable requesters for all indices, including a partially filled final row.
    val cards = remember(board, filter) { List(Discovery.LIMIT) { FocusRequester() } }
    val emptyButton = remember { FocusRequester() }
    val current = remember(board, filter) { mutableStateOf(entries.getOrNull(first)) }
    val settled = remember { mutableStateOf(current.value) }
    val openItem: (EmbyItem) -> Unit = remember(actions) {
        { item ->
            if (!actions.openItem(item)) {
                Toast.makeText(context, "没找到 Emby 客户端，请在设置里选择一个", Toast.LENGTH_LONG).show()
            }
        }
    }
    fun focusGrid() {
        when {
            entries.isNotEmpty() -> {
                val index = remembered.intValue.coerceIn(0, entries.lastIndex)
                if (!runCatching { cards[index].requestFocus() }.isSuccess && !memory.restore()) heading.requestFocus()
            }
            shelf.loading -> heading.requestFocus()
            else -> emptyButton.requestFocus()
        }
    }

    SafeBackHandler(enabled = menu == null) {
        if (picker.targetState) {
            picker.targetState = false
            focusGrid()
        } else onBack()
    }
    if (live) {
        LaunchedEffect(actions) {
            TmdbArt.preload(context)
            TmdbArt.library = actions::libraryItems
            actions.messages.collect { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
        }
        LaunchedEffect(current) {
            snapshotFlow { current.value }.collectLatest { next ->
                if (next != null) delay(Motion.HERO_DEBOUNCE_MS)
                settled.value = next
            }
        }
        LaunchedEffect(showBackdrops, TmdbArt.mode) {
            if (showBackdrops) snapshotFlow { settled.value?.item }.collect { it?.let(TmdbArt::focused) }
        }
        LaunchedEffect(board, filter, entries.isEmpty(), shelf.loading && entries.isEmpty(), menu) {
            if (menu == null && !picker.targetState) focusGrid()
        }
        LaunchedEffect(entries) {
            val previous = current.value
            remembered.intValue = remembered.intValue.coerceAtMost(entries.lastIndex.coerceAtLeast(0))
            val replacement = entries.getOrNull(remembered.intValue)
            current.value = replacement
            if (previous != null && previous.item.id != replacement?.item?.id && !picker.targetState && menu == null) {
                focusGrid()
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (showBackdrops) {
            BackdropLayer(
                sources = { size -> settled.value?.item?.let { backdropSources(it, size, actions) }.orEmpty() },
                modifier = Modifier.size(450.dp, 398.dp),
                panel = true,
            )
        }
        // Match the last line of ink to the unscaled posters, leaving room for type descenders.
        Box(
            Modifier.padding(start = 55.dp).width(325.dp).height(GridBottom + 3.dp),
            contentAlignment = Alignment.BottomStart,
        ) {
            HeroTransition({ settled.value }) { entry -> if (entry != null) DiscoveryDetails(entry) }
        }
        CompositionLocalProvider(LocalFocusMemory provides memory) {
            key(board, filter) {
                if (entries.isNotEmpty()) {
                    PosterGrid(
                        entries, first, cards, tabs[filter.ordinal], posterPx, actions,
                        onFocus = { index ->
                            remembered.intValue = index
                            current.value = entries[index]
                        },
                        onChoose = { picker.targetState = true },
                        onOpen = openItem,
                        onMenu = { menu = it },
                    )
                } else {
                    Box(Modifier.padding(start = GridLeft, top = GridTop).size(GridWidth, GridHeight), Alignment.Center) {
                        if (shelf.loading) {
                            Text("正在匹配片库…", style = TvType.Body, color = Palette.Subtle)
                        } else {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                val message = when {
                                    filter == DiscoveryFilter.FAVORITES -> "这份片单里还没有收藏"
                                    filter == DiscoveryFilter.UNWATCHED -> "这份片单里没有未看的影片"
                                    board == DiscoveryBoard.SHOWS -> "暂时没有符合条件的新剧或新季"
                                    else -> "片库里暂时没有匹配的影片"
                                }
                                Text(shelf.error ?: message, style = TvType.Body, color = Palette.Subtle)
                                Spacer(Modifier.height(16.dp))
                                PillButton(
                                    when {
                                        shelf.error != null -> "重试"
                                        filter != DiscoveryFilter.ALL -> "查看全部"
                                        else -> "换个片单"
                                    },
                                    onClick = {
                                        when {
                                            shelf.error != null -> onRetry()
                                            filter != DiscoveryFilter.ALL -> filter = DiscoveryFilter.ALL
                                            else -> picker.targetState = true
                                        }
                                    },
                                    modifier = Modifier.focusRequester(emptyButton)
                                        .focusProperties { up = tabs[filter.ordinal]; left = heading },
                                )
                            }
                        }
                    }
                }
            }
        }
        if (entries.isNotEmpty() && shelf.error != null) {
            Text("仅显示已加载的影片", style = TvType.Note, color = Palette.Subtle,
                modifier = Modifier.padding(start = GridLeft, top = GridBottom + 15.dp))
        }
        DiscoveryHeader(
            board, filter, entries.size, heading, tabs,
            choose = { picker.targetState = true },
            change = { if (filter == it) focusGrid() else filter = it },
            down = { focusGrid() },
        )
        AnimatedVisibility(
            visibleState = picker,
            enter = fadeIn(Motion.enter(Motion.MENU_IN_MS)) +
                slideInVertically(Motion.enter(Motion.MENU_IN_MS)) { -it / 18 },
            exit = fadeOut(Motion.exit(Motion.MENU_OUT_MS)) +
                slideOutVertically(Motion.exit(Motion.MENU_OUT_MS)) { -it / 18 },
        ) {
            BoardPicker(board) {
                picker.targetState = false
                if (it == board) focusGrid() else onBoard(it)
            }
        }
        menu?.let { item ->
            ItemMenu(
                target = MenuTarget.Media(item, allowDismiss = false),
                actions = actions, posterPx = posterPx, widePx = 0, onOpen = openItem,
                onPinChanged = { _, _ -> }, onDismiss = { menu = null },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PosterGrid(
    entries: List<DiscoveryEntry>,
    initial: Int,
    cards: List<FocusRequester>,
    upTab: FocusRequester,
    posterPx: Int,
    actions: HomeActions,
    onFocus: (Int) -> Unit,
    onChoose: () -> Unit,
    onOpen: (EmbyItem) -> Unit,
    onMenu: (EmbyItem) -> Unit,
) {
    val rows = (entries.size + Discovery.COLUMNS - 1) / Discovery.COLUMNS
    val first = remember { mutableIntStateOf(Discovery.firstRow(0, initial, entries.size)) }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = Snapshot.withoutReadObservation { first.intValue })
    val scope = rememberCoroutineScope()
    val alignment = remember(state, scope) { HomeRowAlignment(state, scope) }
    CompositionLocalProvider(LocalBringIntoViewSpec provides NoBringIntoView) {
        LazyColumn(
            state = state,
            modifier = Modifier.padding(start = GridLeft, top = GridTop - RowInset)
                .size(GridWidth, GridHeight),
        ) {
            items(rows) { row ->
                Row(
                    Modifier.height(RowHeight),
                    horizontalArrangement = Arrangement.spacedBy(Gutter),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val from = row * Discovery.COLUMNS
                    for (index in from until minOf(from + Discovery.COLUMNS, entries.size)) {
                        val item = entries[index].item
                        val show = { onMenu(item) }
                        PosterCard(
                            title = item.displayTitle, imageUrl = actions.posterUrl(item, posterPx),
                            onClick = { onOpen(item) }, onLongClick = show,
                            previewKey = "item:${item.id}",
                            modifier = Modifier.focusRequester(cards[index])
                                .focusProperties {
                                    if (row == 0) up = upTab
                                    if (row == rows - 1) down = FocusRequester.Cancel
                                    if (index == entries.lastIndex || index % Discovery.COLUMNS == Discovery.COLUMNS - 1) {
                                        right = FocusRequester.Cancel
                                    }
                                }
                                .onPreviewKeyEvent {
                                    if (it.key == Key.DirectionLeft && index == from) {
                                        if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) onChoose()
                                        true
                                    } else false
                                }
                                .menuKey(show),
                            onFocused = {
                                onFocus(index)
                                first.intValue = Discovery.firstRow(first.intValue, index, entries.size)
                                alignment.align(first.intValue)
                                Log.d("Discovery", "grid row=$row col=${index % Discovery.COLUMNS} first=${first.intValue}")
                            },
                        )
                    }
                }
            }
        }
    }
    if (rows > Discovery.ROWS) {
        Spacer(
            Modifier.padding(start = 928.dp, top = GridTop).size(2.dp, GridHeight - RowInset * 2)
                .drawBehind {
                    val unit = size.height / rows
                    val top = unit * (state.firstVisibleItemIndex + state.firstVisibleItemScrollOffset / RowHeight.toPx())
                    drawRect(Palette.Fill)
                    drawRect(Color.White.copy(alpha = .48f), Offset(0f, top), Size(size.width, unit * Discovery.ROWS))
                },
        )
    }
}

@Composable
private fun DiscoveryDetails(entry: DiscoveryEntry) {
    val item = entry.item
    val label = if (item.isEpisode) {
        item.seasonNumber?.let { "第 $it 季" } ?: "新剧与新季"
    } else "第 ${entry.rank} 名"
    val name = item.displayTitle
    val facts = mediaFacts(item)
    val score = entry.score?.let { String.format(Locale.ROOT, "%.1f 分", it) }
    val synopsis = item.overview?.trim()?.takeIf { it.isNotBlank() } ?: item.episodeLabel
    val size = when {
        name.length <= 6 -> 44
        name.length <= 9 -> 33
        name.length <= 12 -> 25
        else -> 23
    }
    // Pin the two outside edges. Shorter synopses leave more space between groups.
    Column(
        Modifier.width(325.dp).height(if (synopsis == null) 122.dp else 195.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = TvType.TabLabel, color = Color.White.copy(alpha = .86f))
            Spacer(Modifier.width(12.dp))
            Spacer(Modifier.size(36.dp, 1.dp).background(Palette.Faint))
        }
        Box(Modifier.height(60.dp), contentAlignment = Alignment.CenterStart) {
            Text(
                name,
                style = TvType.HeroTitle.copy(
                    fontSize = size.sp, lineHeight = (size + 3).sp, letterSpacing = titleTracking(name),
                ),
                color = Color.White, maxLines = if (size <= 25) 2 else 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (facts.isNotEmpty() || score != null) Row(horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            Text(
                facts.joinToString("   "), style = TvType.PanelFacts, color = Color.White.copy(alpha = .76f),
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).alignByBaseline(),
            )
            if (score != null) Text(
                score, style = TvType.PanelFacts, color = Color.White.copy(alpha = .83f),
                maxLines = 1, modifier = Modifier.alignByBaseline(),
            )
        }
        if (synopsis != null) Text(
            synopsis, modifier = Modifier.width(315.dp),
            style = TvType.Overview.copy(lineHeight = 24.sp), color = Color.White.copy(alpha = .82f),
            maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DiscoveryHeader(
    board: DiscoveryBoard,
    filter: DiscoveryFilter,
    count: Int,
    heading: FocusRequester,
    tabs: List<FocusRequester>,
    choose: () -> Unit,
    change: (DiscoveryFilter) -> Unit,
    down: () -> Unit,
) {
    val preview = LocalPreviewFocus.current
    val goDown = Modifier.onPreviewKeyEvent {
        if (it.key == Key.DirectionDown && it.type == KeyEventType.KeyDown) {
            down()
            true
        } else false
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 54.dp, end = 56.dp, top = 25.dp).height(45.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        var focused by remember { mutableStateOf(false) }
        Row(
            Modifier.width(GridLeft - 54.dp - 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.focusRequester(heading)
                    .onFocusChanged { focused = it.isFocused || preview == "board" }
                    .then(goDown).dpadClickable(click = choose),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(28.dp).background(if (focused) Color.White else Palette.Fill, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Compass, "选择片单", tint = if (focused) Color.Black else Color.White, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(12.dp))
                Text(board.title, style = TvType.RowTitle.copy(fontSize = 19.sp), color = Color.White)
                Icon(Icons.Outlined.KeyboardArrowDown, null, tint = if (focused) Color.White else Palette.Subtle)
            }
            if (count > 0) Text(
                if (filter == DiscoveryFilter.ALL) "已收录 $count 部" else "$count 部",
                style = TvType.Note, color = Palette.Subtle, modifier = Modifier.padding(start = 8.dp),
            )
        }
        DiscoveryFilter.entries.forEachIndexed { i, tab ->
            var active by remember { mutableStateOf(preview == "filter:$i") }
            Box(
                Modifier.focusRequester(tabs[i]).size(52.dp, 34.dp)
                    .background(if (active) Color.White else Color.Transparent, CircleShape)
                    .onFocusChanged { active = it.isFocused || preview == "filter:$i" }
                    .then(goDown).dpadClickable(click = { change(tab) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    tab.label, style = TvType.TabLabel.copy(fontSize = 15.sp),
                    color = if (active) Color.Black else if (tab == filter) Color.White else Palette.Subtle,
                )
                if (filter == tab && !active) {
                    Spacer(Modifier.align(Alignment.BottomCenter).size(18.dp, 2.dp).background(Color.White, CircleShape))
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Clock()
    }
}

@Composable
private fun BoardPicker(board: DiscoveryBoard, select: (DiscoveryBoard) -> Unit) {
    val request = remember { FocusRequester() }
    val preview = LocalPreviewMenu.current != null
    LaunchedEffect(Unit) {
        if (!preview) {
            request.requestFocus()
            Log.d("Discovery", "picker focused")
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .44f))) {
        Column(
            Modifier.padding(start = 47.dp, top = 75.dp).width(212.dp)
                .background(Palette.Panel, RoundedCornerShape(14.dp))
                .focusGroup().padding(8.dp),
        ) {
            DiscoveryBoard.entries.forEach { option ->
                val selected = option == board
                var focused by remember { mutableStateOf(preview && selected) }
                val ink = if (focused) Color.Black else Color.White
                Row(
                    Modifier.fillMaxWidth().height(46.dp)
                        .then(if (selected) Modifier.focusRequester(request) else Modifier)
                        .focusProperties {
                            left = FocusRequester.Cancel
                            right = FocusRequester.Cancel
                            if (option == DiscoveryBoard.entries.first()) up = FocusRequester.Cancel
                            if (option == DiscoveryBoard.entries.last()) down = FocusRequester.Cancel
                        }
                        .background(if (focused) Color.White else Color.Transparent, RoundedCornerShape(8.dp))
                        .onFocusChanged { focused = it.isFocused || (preview && selected) }
                        .dpadClickable(click = { select(option) })
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(option.title, style = TvType.SettingTitle, color = ink, modifier = Modifier.weight(1f))
                    if (selected) Icon(Icons.Outlined.Check, null, tint = ink, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
