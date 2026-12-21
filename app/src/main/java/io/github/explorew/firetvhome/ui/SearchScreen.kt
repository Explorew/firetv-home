package io.github.explorew.firetvhome.ui

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import io.github.explorew.firetvhome.IndexStatus
import io.github.explorew.firetvhome.InputMode
import io.github.explorew.firetvhome.SearchState
import io.github.explorew.firetvhome.SearchViewModel
import io.github.explorew.firetvhome.emby.EmbyItem
import io.github.explorew.firetvhome.setup.LanServer
import io.github.explorew.firetvhome.setup.PhoneSearchServer
import io.github.explorew.firetvhome.setup.QrCode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

interface SearchActions {
    fun type(char: Char)
    fun backspace()
    fun clear()
    fun setQuery(text: String)
    fun setMode(mode: InputMode)
    fun openPerson(person: EmbyItem)
    fun closePerson()
    fun resultOpened()
    fun retryIndex()
}

/** Wires [SearchScreen] to its view model and the phone keyboard server. */
@Composable
fun SearchRoute(vm: SearchViewModel, home: HomeActions, onBack: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(Unit) { vm.onShown() }

    var phoneUrl by remember { mutableStateOf<String?>(null) }
    if (state.mode == InputMode.PHONE) {
        DisposableEffect(Unit) {
            val server = PhoneSearchServer { text -> vm.setQueryFromPhone(text) }
            val port = runCatching { server.start() }.getOrNull()
            val ip = LanServer.localIpAddress()
            phoneUrl = if (port != null && ip != null) "http://$ip:$port/?t=${server.token}" else null
            onDispose {
                server.stop()
                phoneUrl = null
            }
        }
    }

    val actions = remember(vm) {
        object : SearchActions {
            override fun type(char: Char) = vm.type(char)
            override fun backspace() = vm.backspace()
            override fun clear() = vm.clear()
            override fun setQuery(text: String) = vm.setQuery(text)
            override fun setMode(mode: InputMode) = vm.setMode(mode)
            override fun openPerson(person: EmbyItem) = vm.openPerson(person)
            override fun closePerson() = vm.closePerson()
            override fun resultOpened() = vm.onResultOpened()
            override fun retryIndex() = vm.retryIndex()
        }
    }
    SearchScreen(state, actions, home, phoneUrl, onBack)
}

private val KEY_ROWS = listOf("ABCDEF", "GHIJKL", "MNOPQR", "STUVWX", "YZ0123", "456789")
private val KeySize = 38.dp
private val KeyGap = 5.dp
private val KeyboardWidth = KeySize * 6 + KeyGap * 5
private val PageEdge = 56.dp
private val ContentTop = 98.dp
private val ResultsStart = 380.dp
private const val GRID_COLUMNS = 3
private val ResultWidth = 130.dp
private val ResultHeight = 195.dp
private val ResultGap = 20.dp
private val ChipShape = RoundedCornerShape(16.dp)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SearchScreen(
    state: SearchState,
    actions: SearchActions,
    home: HomeActions,
    phoneUrl: String?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val posterPx = with(density) { ResultHeight.roundToPx() }
    val previewMenuKey = LocalPreviewMenu.current
    var menu by remember {
        mutableStateOf<MenuTarget?>(
            previewMenuKey?.removePrefix("item:")?.let { id -> state.results.firstOrNull { it.id == id } }
                ?.let { MenuTarget.Media(it, allowDismiss = false) },
        )
    }
    SafeBackHandler {
        when {
            state.person != null -> actions.closePerson()
            else -> onBack()
        }
    }

    val firstKey = remember { FocusRequester() }
    val inPreview = LocalPreviewFocus.current != null
    LaunchedEffect(Unit) { if (!inPreview) runCatching { firstKey.requestFocus() } }
    LaunchedEffect(home) { home.messages.collect { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() } }

    val open: (EmbyItem) -> Unit = { item ->
        actions.resultOpened()
        if (!home.openItem(item)) Toast.makeText(context, "没找到 Emby 客户端，请在“设置”里选择一个", Toast.LENGTH_LONG).show()
    }

    val details = LocalDetails.current
    val show: (EmbyItem) -> Unit = { item ->
        if (details.show(item, null)) actions.resultOpened() else open(item)
    }
    val focusMemory = remember { FocusMemory() }
    // The menu took focus away: give it back to the result it was opened from.
    LaunchedEffect(menu == null, details.visible) {
        if (!details.visible && menu == null && focusMemory.last != null && !focusMemory.restore()) {
            runCatching { firstKey.requestFocus() }
        }
    }

    CompositionLocalProvider(LocalFocusMemory provides focusMemory) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Palette.Background),
        ) {
            PageClock()
            PageTitle("搜索", Modifier.padding(start = PageEdge, top = 30.dp))

            // ---- left: what you typed, and how to type ----------------------------------------
            Column(
                Modifier
                    .padding(start = PageEdge, top = ContentTop)
                    .width(KeyboardWidth),
            ) {
                QueryLine(state.query)
                Spacer(Modifier.height(14.dp))
                ModeSwitch(state.mode, actions::setMode)
                Spacer(Modifier.height(16.dp))
                if (state.mode == InputMode.INITIALS) {
                    InitialsKeyboard(actions, firstKey)
                } else {
                    PhonePanel(phoneUrl)
                }
            }

            // ---- right: results -------------------------------------------------------------
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(start = ResultsStart, top = ContentTop, end = PageEdge, bottom = 44.dp),
            ) {
                when {
                    state.person != null -> PersonResults(state, home, posterPx, show, onMenu = { menu = MenuTarget.Media(it, false) }, actions)
                    state.query.isBlank() -> EmptyState(state, actions)
                    else -> Results(state, home, posterPx, show, onMenu = { menu = MenuTarget.Media(it, false) }, actions)
                }
            }

            IndexLine(
                state.index,
                actions,
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = ResultsStart, bottom = 18.dp),
            )

            menu?.let { target ->
                ItemMenu(
                    target = target,
                    actions = home,
                    posterPx = posterPx,
                    widePx = with(density) { CardSizes.WideWidth.roundToPx() },
                    onOpen = open,
                    onPinChanged = { _, _ -> },
                    onDismiss = { menu = null },
                )
            }
        }
    }
}

// ---- left column ------------------------------------------------------------------------

/** Initials read better in capitals; Chinese typed on the phone is shown as typed. */
private fun shownQuery(query: String): String = if (query.hasCjk()) query else query.uppercase()

@Composable
private fun QueryLine(query: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .drawBehind {
                val y = size.height - 0.5.dp.toPx()
                drawLine(Color.White.copy(alpha = 0.3f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (query.isEmpty()) {
            Text("片名首字母", style = TvType.QueryHint, color = Color.White.copy(alpha = 0.35f), maxLines = 1)
        } else {
            val shown = shownQuery(query)
            Text(
                text = shown,
                style = if (shown.length <= 7) TvType.QueryText.copy(letterSpacing = 0.14.em) else TvType.QuerySmall,
                color = Palette.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        Box(
            Modifier
                .padding(start = 3.dp)
                .size(2.dp, 32.dp)
                .background(Color.White),
        )
    }
}

@Composable
private fun ModeSwitch(mode: InputMode, onMode: (InputMode) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(20.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        ModeTab("首字母", mode == InputMode.INITIALS, "tab:initials", Modifier.weight(1f)) { onMode(InputMode.INITIALS) }
        ModeTab("手机输入", mode == InputMode.PHONE, "tab:phone", Modifier.weight(1f)) { onMode(InputMode.PHONE) }
    }
}

@Composable
private fun ModeTab(label: String, selected: Boolean, previewKey: String, modifier: Modifier, onClick: () -> Unit) {
    val previewFocused = LocalPreviewFocus.current == previewKey
    var focused by remember { mutableStateOf(previewFocused) }
    Box(
        modifier
            .height(32.dp)
            .background(
                when {
                    focused -> Color.White
                    selected -> Color.White.copy(alpha = 0.18f)
                    else -> Color.Transparent
                },
                CircleShape,
            )
            .onFocusChanged { focused = it.isFocused || previewFocused }
            .dpadClickable(click = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = TvType.TabLabel,
            color = when {
                focused -> Color.Black
                selected -> Color.White
                else -> Palette.Subtle
            },
            maxLines = 1,
        )
    }
}

@Composable
private fun InitialsKeyboard(actions: SearchActions, firstKey: FocusRequester) {
    Column(verticalArrangement = Arrangement.spacedBy(KeyGap)) {
        KEY_ROWS.forEachIndexed { rowIndex, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(KeyGap)) {
                row.forEachIndexed { index, char ->
                    KeyButton(
                        label = char.toString(),
                        onClick = { actions.type(char.lowercaseChar()) },
                        modifier = if (rowIndex == 0 && index == 0) Modifier.focusRequester(firstKey) else Modifier,
                        previewKey = "key:$char",
                    )
                }
            }
        }
        val half = (KeyboardWidth - KeyGap) / 2
        Row(horizontalArrangement = Arrangement.spacedBy(KeyGap)) {
            KeyButton("删除", onClick = actions::backspace, width = half, style = TvType.TabLabel, previewKey = "key:del")
            KeyButton("清空", onClick = actions::clear, width = half, style = TvType.TabLabel, previewKey = "key:clear")
        }
    }
}

@Composable
private fun PhonePanel(url: String?) {
    val qr = remember(url) { url?.let { QrCode.render(it, 360) } }
    Column {
        Box(
            Modifier
                .size(150.dp)
                .background(Color.White, RoundedCornerShape(12.dp))
                .padding(10.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (qr != null) {
                Image(qr, "手机输入二维码", Modifier.fillMaxSize())
            } else {
                Text("正在准备…", color = Color.Black, style = TvType.Note)
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("用手机扫码，在手机上打字", style = TvType.ResultTitle, color = Palette.Text)
        Spacer(Modifier.height(4.dp))
        Text(
            "中文片名、演员名都能搜，电视上会马上出结果。手机要和电视连同一个 Wi-Fi。",
            style = TvType.Note,
            color = Palette.Subtle,
        )
        if (url != null) {
            Spacer(Modifier.height(8.dp))
            Text(url, style = TvType.Hint, color = Palette.Faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun IndexLine(status: IndexStatus, actions: SearchActions, modifier: Modifier = Modifier) {
    Box(modifier) {
        when (status) {
            IndexStatus.NotLoggedIn -> Hint("登录 Emby 以后才能搜索片库")
            IndexStatus.Building -> Hint("第一次使用：正在建立片名索引…")
            is IndexStatus.Ready -> Hint("片名索引 %,d 部，%s更新".format(status.count, indexTime(status.updatedAt)))
            is IndexStatus.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                Hint("索引没建好：${status.message}")
                Spacer(Modifier.width(12.dp))
                KeyButton(
                    "重试",
                    onClick = actions::retryIndex,
                    width = null,
                    height = 28.dp,
                    style = TvType.TabLabel,
                    shape = ChipShape,
                    previewKey = "key:retry",
                )
            }
        }
    }
}

/** "今天 16:00 " or "12月14日 16:00 ". */
private fun indexTime(millis: Long): String {
    val then = Calendar.getInstance().apply { timeInMillis = millis }
    val now = Calendar.getInstance()
    val sameDay = then.get(Calendar.YEAR) == now.get(Calendar.YEAR) && then.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
    val time = SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(millis))
    return if (sameDay) "今天 $time " else SimpleDateFormat("M月d日", Locale.CHINA).format(Date(millis)) + " $time "
}

@Composable
private fun Hint(text: String) {
    Text(text, style = TvType.Hint, color = Palette.Faint, maxLines = 2)
}

// ---- right column -----------------------------------------------------------------------

@Composable
private fun EmptyState(state: SearchState, actions: SearchActions) {
    Column {
        if (state.recent.isNotEmpty()) {
            Text("最近搜索", style = TvType.RowTitle, color = Palette.Text)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                state.recent.take(5).forEach { term ->
                    KeyButton(
                        shownQuery(term),
                        onClick = { actions.setQuery(term) },
                        width = null,
                        height = 32.dp,
                        style = TvType.TabLabel,
                        shape = ChipShape,
                        fill = Palette.Fill,
                        previewKey = "recent:$term",
                    )
                }
            }
            Spacer(Modifier.height(36.dp))
        }
        Text("怎么搜最快", style = TvType.RowTitle, color = Palette.Text)
        Spacer(Modifier.height(14.dp))
        Tip("首字母", "按片名拼音的首字母：山海之间 → SHZJ，输到第二、三个字母通常就出来了")
        Tip("英文片名", "输开头几个字母，或者每个单词的首字母：The Dark Knight → TDK")
        Tip("中文和演员", "切到「手机输入」，用手机打字，结果马上出现在电视上")
        Tip("长按结果", "收藏、标记看过，或者打开整部剧")
    }
}

@Composable
private fun Tip(title: String, body: String) {
    Row(Modifier.padding(bottom = 14.dp)) {
        Text(title, style = TvType.TabLabel, color = Palette.Text, modifier = Modifier.width(84.dp))
        Text(body, style = TvType.Note, color = Palette.Subtle)
    }
}

@Composable
private fun Results(
    state: SearchState,
    home: HomeActions,
    posterPx: Int,
    open: (EmbyItem) -> Unit,
    onMenu: (EmbyItem) -> Unit,
    actions: SearchActions,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = when {
                state.results.isNotEmpty() -> "找到 ${state.results.size} 部"
                state.loading -> "正在搜索…"
                else -> "没找到"
            },
            style = TvType.RowTitle,
            color = Palette.Text,
        )
        if (state.loading && state.results.isNotEmpty()) {
            Spacer(Modifier.width(10.dp))
            Text("还在找…", style = TvType.Hint, color = Palette.Faint)
        }
    }
    if (state.people.isNotEmpty()) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(top = 14.dp, bottom = 4.dp, start = 2.dp, end = 2.dp),
        ) {
            items(state.people, key = { it.id }) { person ->
                PersonCard(person, home.posterUrl(person, posterPx)) { actions.openPerson(person) }
            }
        }
    }
    if (state.results.isEmpty() && !state.loading) {
        NoResults(state.query)
    } else {
        ResultGrid(state.results, home, posterPx, open, onMenu)
    }
}

@Composable
private fun PersonResults(
    state: SearchState,
    home: HomeActions,
    posterPx: Int,
    open: (EmbyItem) -> Unit,
    onMenu: (EmbyItem) -> Unit,
    actions: SearchActions,
) {
    val person = state.person ?: return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("${person.name} 的作品", style = TvType.RowTitle, color = Palette.Text, maxLines = 1)
        Spacer(Modifier.width(10.dp))
        Text(
            if (state.loading) "载入中…" else "${state.personTitles.size} 部",
            style = TvType.Note,
            color = Palette.Subtle,
        )
        Spacer(Modifier.weight(1f))
        KeyButton(
            "返回结果",
            onClick = actions::closePerson,
            width = null,
            height = 30.dp,
            style = TvType.TabLabel,
            shape = ChipShape,
            fill = Palette.Fill,
            previewKey = "person:back",
        )
    }
    ResultGrid(state.personTitles, home, posterPx, open, onMenu)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ResultGrid(
    items: List<EmbyItem>,
    home: HomeActions,
    posterPx: Int,
    open: (EmbyItem) -> Unit,
    onMenu: (EmbyItem) -> Unit,
) {
    CompositionLocalProvider(LocalBringIntoViewSpec provides rememberEdgeScrollSpec(lead = 16.dp, trail = 40.dp)) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(GRID_COLUMNS),
            horizontalArrangement = Arrangement.spacedBy(ResultGap, Alignment.Start),
            verticalArrangement = Arrangement.spacedBy(ResultGap),
            contentPadding = PaddingValues(top = 16.dp, bottom = 60.dp, start = 2.dp, end = 2.dp),
            modifier = Modifier
                .width(ResultWidth * GRID_COLUMNS + ResultGap * (GRID_COLUMNS - 1) + 4.dp)
                .fillMaxSize(),
        ) {
            items(items, key = { it.id }) { item ->
                ResultCard(item, home.posterUrl(item, posterPx), onClick = { open(item) }, onMenu = { onMenu(item) })
            }
        }
    }
}

@Composable
private fun ResultCard(item: EmbyItem, imageUrl: String?, onClick: () -> Unit, onMenu: () -> Unit) {
    Column(Modifier.width(ResultWidth)) {
        PosterCard(
            title = item.displayTitle,
            imageUrl = imageUrl,
            onClick = onClick,
            onLongClick = onMenu,
            previewKey = "item:${item.id}",
            width = ResultWidth,
            height = ResultHeight,
            modifier = Modifier.menuKey(onMenu),
        )
        Row(Modifier.padding(top = 11.dp)) {
            Text(
                text = item.displayTitle,
                style = TvType.ResultTitle,
                color = Palette.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .alignByBaseline(),
            )
            item.year?.let { year ->
                Spacer(Modifier.width(6.dp))
                Text(year.toString(), style = TvType.ResultYear, color = Palette.Subtle, maxLines = 1, modifier = Modifier.alignByBaseline())
            }
        }
    }
}

@Composable
private fun PersonCard(person: EmbyItem, imageUrl: String?, onClick: () -> Unit) {
    Column(Modifier.width(72.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        TvCard(
            onClick = onClick,
            width = 60.dp,
            height = 60.dp,
            radius = 30.dp,
            focusedScale = 1.1f,
            previewKey = "person:${person.id}",
        ) {
            Text(
                person.name.take(1),
                style = TvType.RowTitle,
                color = Palette.Text,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center),
            )
            RemoteImage(imageUrl, person.name, 60.dp, 60.dp, Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(8.dp))
        Text(person.name, style = TvType.Hint, color = Palette.Subtle, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun NoResults(query: String) {
    Column(Modifier.padding(top = 24.dp)) {
        Text("片库里没有「${shownQuery(query)}」", style = TvType.Notice, color = Palette.Text)
        Spacer(Modifier.height(8.dp))
        Text(
            "换几个首字母试试，或者切到「手机输入」，直接打中文片名或演员名。",
            style = TvType.Body,
            color = Palette.Subtle,
        )
    }
}
