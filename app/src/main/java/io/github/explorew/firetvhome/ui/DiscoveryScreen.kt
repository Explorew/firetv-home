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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List as ListIcon
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Home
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
    val entries = shelf.entries
    val heading = remember { FocusRequester() }
    val home = remember { FocusRequester() }
    val previewPicker = LocalPreviewMenu.current == "boards"
    val picker = remember { MutableTransitionState(previewPicker) }
    var openedFromHeader by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf<EmbyItem?>(null) }
    val memory = remember(board) { FocusMemory() }
    val remembered = rememberSaveable(board) { mutableIntStateOf(0) }
    val first = remember(board) {
        entries.indexOfFirst { preview == "item:${it.item.id}" }.takeIf { it >= 0 }
            ?: Snapshot.withoutReadObservation { remembered.intValue }
    }
    // Stable requesters for all indices, including a partially filled final row.
    val cards = remember(board) { List(Discovery.LIMIT) { FocusRequester() } }
    val emptyButton = remember { FocusRequester() }
    val current = remember(board) { mutableStateOf(entries.getOrNull(first)) }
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
            if (openedFromHeader) heading.requestFocus() else focusGrid()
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
        LaunchedEffect(board, entries.isEmpty(), shelf.loading && entries.isEmpty(), menu) {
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
            HeroTransition({ if (picker.targetState || picker.currentState) null else settled.value }) { entry ->
                if (entry != null) DiscoveryDetails(entry)
            }
        }
        CompositionLocalProvider(LocalFocusMemory provides memory) {
            key(board) {
                if (entries.isNotEmpty()) {
                    PosterGrid(
                        entries, first, cards, heading, posterPx, actions,
                        onFocus = { index ->
                            remembered.intValue = index
                            current.value = entries[index]
                        },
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
                                    board == DiscoveryBoard.SHOWS -> "暂时没有符合条件的新剧或新季"
                                    else -> "片库里暂时没有匹配的影片"
                                }
                                Text(shelf.error ?: message, style = TvType.Body, color = Palette.Subtle)
                                Spacer(Modifier.height(16.dp))
                                PillButton(
                                    if (shelf.error != null) "重试" else "换个片单",
                                    onClick = {
                                        if (shelf.error != null) onRetry() else {
                                            openedFromHeader = false
                                            picker.targetState = true
                                        }
                                    },
                                    modifier = Modifier.focusRequester(emptyButton)
                                        .focusProperties { up = heading; left = heading },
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
            board, home, heading,
            onHome = onBack,
            choose = {
                openedFromHeader = true
                picker.targetState = true
            },
            returnToGrid = { focusGrid() },
        )
        AnimatedVisibility(
            visibleState = picker,
            enter = fadeIn(Motion.enter(Motion.MENU_IN_MS)) +
                slideInVertically(Motion.enter(Motion.MENU_IN_MS)) { -it / 18 },
            exit = fadeOut(Motion.exit(Motion.MENU_OUT_MS)) +
                slideOutVertically(Motion.exit(Motion.MENU_OUT_MS)) { -it / 18 },
        ) {
            BoardPicker(board, entries.size) {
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
    heading: FocusRequester,
    posterPx: Int,
    actions: HomeActions,
    onFocus: (Int) -> Unit,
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
                            watched = entries[index].showWatched,
                            favorite = item.isFavorite,
                            previewKey = "item:${item.id}",
                            modifier = Modifier.focusRequester(cards[index])
                                .focusProperties {
                                    if (index == from) left = heading
                                    if (row == 0) up = heading
                                    if (row == rows - 1) down = FocusRequester.Cancel
                                    if (index == entries.lastIndex || index % Discovery.COLUMNS == Discovery.COLUMNS - 1) {
                                        right = FocusRequester.Cancel
                                    }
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
    val name = item.displayTitle
    val facts = buildList {
        if (item.isEpisode) item.seasonNumber?.let { add("第 $it 季") }
        addAll(mediaFacts(item))
    }
    val score = entry.score?.let { String.format(Locale.ROOT, "%.1f 分", it) }
    val synopsis = item.overview?.trim()?.takeIf { it.isNotBlank() } ?: item.episodeLabel
    val size = when {
        name.length <= 6 -> 44
        name.length <= 9 -> 33
        name.length <= 12 -> 25
        else -> 23
    }
    // Keep the title in place over the metadata. The last line meets the poster baseline.
    Column(
        Modifier.width(325.dp).height(if (synopsis == null) 94.dp else 167.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        val onlyTitle = synopsis == null && facts.isEmpty() && score == null
        Box(
            Modifier.height(if (onlyTitle) 94.dp else 60.dp),
            contentAlignment = if (onlyTitle) Alignment.BottomStart else Alignment.CenterStart,
        ) {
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
    home: FocusRequester,
    heading: FocusRequester,
    onHome: () -> Unit,
    choose: () -> Unit,
    returnToGrid: () -> Unit,
) {
    val goDown = Modifier.onPreviewKeyEvent {
        if (it.key == Key.DirectionDown && it.type == KeyEventType.KeyDown) {
            returnToGrid()
            true
        } else false
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 55.dp, end = 56.dp, top = 25.dp).height(45.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundButton(
            Icons.Outlined.Home, "回到首页", onHome, "board:home",
            Modifier.focusRequester(home)
                .onFocusChanged { if (it.isFocused) Log.d("Discovery", "home button focused") }
                .focusProperties {
                    right = heading
                    left = FocusRequester.Cancel
                }.then(goDown),
        )
        Spacer(Modifier.width(10.dp))
        HeaderButton(
            choose, "board",
            Modifier.focusRequester(heading)
                .onFocusChanged { if (it.isFocused) Log.d("Discovery", "board button focused") }
                .focusProperties {
                    left = home
                    right = FocusRequester.Cancel
                }
                .onPreviewKeyEvent {
                    // Holding Left across the grid must stop here. Home needs a fresh press.
                    if (it.type != KeyEventType.KeyDown) false else when (it.key) {
                        Key.DirectionLeft -> it.nativeKeyEvent.repeatCount > 0
                        Key.DirectionRight -> {
                            if (it.nativeKeyEvent.repeatCount == 0) returnToGrid()
                            true
                        }
                        else -> false
                    }
                }
                .then(goDown).height(30.dp),
        ) { ink ->
            Row(Modifier.padding(start = 10.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Outlined.ListIcon, "切换片单", tint = ink, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(board.title, style = TvType.TabLabel, color = ink)
            }
        }
        Spacer(Modifier.weight(1f))
        Clock()
    }
}

@Composable
private fun BoardPicker(board: DiscoveryBoard, count: Int, select: (DiscoveryBoard) -> Unit) {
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
            Modifier.padding(start = 95.dp, top = 75.dp).width(198.dp)
                .background(Palette.Panel, RoundedCornerShape(14.dp))
                .focusGroup().padding(8.dp),
        ) {
            DiscoveryBoard.entries.forEach { option ->
                if (option == DiscoveryBoard.DRAMA) {
                    Spacer(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                        .height(1.dp).background(Palette.Fill))
                }
                val selected = option == board
                var focused by remember { mutableStateOf(preview && selected) }
                val ink = if (focused) Color.Black else Color.White
                Row(
                    Modifier.fillMaxWidth().height(43.dp)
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
                    if (selected) {
                        if (count > 0) Text(
                            "$count 部", style = TvType.Note, color = ink.copy(alpha = .65f),
                            modifier = Modifier.padding(end = 10.dp),
                        )
                        Icon(Icons.Outlined.Check, "当前片单", tint = ink, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}
