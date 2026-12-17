package io.github.explorew.firetvhome.ui

import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.explorew.firetvhome.IndexStatus
import io.github.explorew.firetvhome.InputMode
import io.github.explorew.firetvhome.SearchState
import io.github.explorew.firetvhome.SearchViewModel
import io.github.explorew.firetvhome.data.AppsRepository
import io.github.explorew.firetvhome.data.ExternalSearches
import io.github.explorew.firetvhome.emby.EmbyItem
import io.github.explorew.firetvhome.setup.LanServer
import io.github.explorew.firetvhome.setup.PhoneSearchServer
import io.github.explorew.firetvhome.setup.QrCode
import java.text.SimpleDateFormat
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

/** Wires [SearchScreen] to its view model, the phone keyboard server and external apps. */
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

    val external = remember(state.query) {
        ExternalSearches.available(context, state.query).map { search ->
            search.label to { AppsRepository.startSafely(context, search.intent); Unit }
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
    SearchScreen(state, actions, home, external, phoneUrl, onBack)
}

private val KEY_ROWS = listOf("ABCDEF", "GHIJKL", "MNOPQR", "STUVWX", "YZ0123", "456789")
private const val GRID_COLUMNS = 5
private val ResultWidth = 92.dp
private val ResultHeight = 138.dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SearchScreen(
    state: SearchState,
    actions: SearchActions,
    home: HomeActions,
    external: List<Pair<String, () -> Unit>>,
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

    Box(Modifier.fillMaxSize()) {
        AmbientBackground(DefaultAmbient, Modifier.fillMaxSize())
        Row(
            Modifier
                .fillMaxSize()
                .padding(start = 52.dp, top = 34.dp, end = 34.dp),
        ) {
            // ---- left: query + input ---------------------------------------------------
            Column(Modifier.width(318.dp)) {
                Text("搜索", style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.5.sp), color = Palette.Accent)
                Spacer(Modifier.height(8.dp))
                QueryBox(state.query)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ModeTab("首字母", state.mode == InputMode.INITIALS, "tab:initials") { actions.setMode(InputMode.INITIALS) }
                    ModeTab("手机输入", state.mode == InputMode.PHONE, "tab:phone") { actions.setMode(InputMode.PHONE) }
                }
                Spacer(Modifier.height(14.dp))
                if (state.mode == InputMode.INITIALS) {
                    InitialsKeyboard(actions, firstKey)
                } else {
                    PhonePanel(phoneUrl)
                }
                Spacer(Modifier.weight(1f))
                IndexLine(state.index, actions)
            }
            Spacer(Modifier.width(34.dp))

            // ---- right: results ----------------------------------------------------------
            Column(Modifier.weight(1f)) {
                when {
                    state.person != null -> PersonResults(state, home, posterPx, open, onMenu = { menu = MenuTarget.Media(it, false) }, actions)
                    state.query.isBlank() -> EmptyState(state, actions)
                    else -> Results(state, home, posterPx, external, open, onMenu = { menu = MenuTarget.Media(it, false) }, actions)
                }
            }
        }

        menu?.let { target ->
            val widePx = with(density) { 228.dp.roundToPx() }
            ItemMenu(
                target = target,
                actions = home,
                posterPx = posterPx,
                widePx = widePx,
                onOpen = open,
                onPinChanged = { _, _ -> },
                onDismiss = { menu = null },
            )
        }
    }
}

// ---- left column ------------------------------------------------------------------------

@Composable
private fun QueryBox(query: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.Surface.copy(alpha = 0.85f))
            .border(1.dp, Palette.Outline, RoundedCornerShape(14.dp))
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Search, contentDescription = null, tint = Palette.TextMuted, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        if (query.isEmpty()) {
            Text("片名拼音首字母，如 SHZJ", style = MaterialTheme.typography.bodyLarge, color = Palette.TextFaint, maxLines = 1)
        } else {
            // Initials read better in capitals; Chinese from the phone is shown as typed.
            val shown = if (query.any { it.code > 0x2E80 }) query else query.uppercase()
            Text(
                text = shown,
                style = MaterialTheme.typography.titleLarge.copy(letterSpacing = 1.sp),
                color = Palette.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Box(
                Modifier
                    .padding(start = 3.dp)
                    .width(2.dp)
                    .height(24.dp)
                    .background(Palette.Accent),
            )
        }
    }
}

@Composable
private fun ModeTab(label: String, selected: Boolean, previewKey: String, onClick: () -> Unit) {
    KeyCap(
        label = label,
        onClick = onClick,
        width = 120.dp,
        height = 36.dp,
        selected = selected,
        previewKey = previewKey,
    )
}

@Composable
private fun InitialsKeyboard(actions: SearchActions, firstKey: FocusRequester) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        KEY_ROWS.forEachIndexed { rowIndex, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEachIndexed { index, char ->
                    KeyCap(
                        label = char.toString(),
                        onClick = { actions.type(char.lowercaseChar()) },
                        modifier = if (rowIndex == 0 && index == 0) Modifier.focusRequester(firstKey) else Modifier,
                        previewKey = "key:$char",
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            KeyCap("删除", onClick = actions::backspace, width = 156.dp, previewKey = "key:del")
            KeyCap("清空", onClick = actions::clear, width = 156.dp, previewKey = "key:clear")
        }
    }
}

@Composable
private fun PhonePanel(url: String?) {
    val qr = remember(url) { url?.let { QrCode.render(it, 360) } }
    Column {
        Box(
            Modifier
                .size(176.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White)
                .padding(10.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (qr != null) {
                Image(qr, "手机输入二维码", Modifier.fillMaxSize())
            } else {
                Text("正在准备…", color = Color.Black, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Spacer(Modifier.height(14.dp))
        Text("用手机扫码，在手机上打字", style = MaterialTheme.typography.titleSmall, color = Palette.Text)
        Spacer(Modifier.height(4.dp))
        Text(
            "中文片名、演员名都能搜，电视会实时显示结果。手机要和电视连同一个 Wi-Fi。",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.TextMuted,
        )
        if (url != null) {
            Spacer(Modifier.height(6.dp))
            Text(url, style = MaterialTheme.typography.labelSmall, color = Palette.Accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun IndexLine(status: IndexStatus, actions: SearchActions) {
    Box(Modifier.padding(bottom = 26.dp)) {
        when (status) {
            IndexStatus.NotLoggedIn -> Hint("登录 Emby 后才能搜索片库")
            IndexStatus.Building -> Hint("第一次使用：正在建立片名索引…")
            is IndexStatus.Ready -> Hint(
                "片名索引 %,d 部 · %s 更新".format(status.count, SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(status.updatedAt))),
            )
            is IndexStatus.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                Hint("索引没建好：${status.message}")
                Spacer(Modifier.width(10.dp))
                KeyCap("重试", onClick = actions::retryIndex, width = 64.dp, height = 32.dp, previewKey = "key:retry")
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint, maxLines = 2)
}

/** A keyboard key / small toggle: dark at rest, inverted (light) when focused. */
@Composable
private fun KeyCap(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Null: as wide as the label needs. */
    width: Dp? = 48.dp,
    height: Dp = 38.dp,
    selected: Boolean = false,
    previewKey: String? = null,
) {
    var hasFocus by remember { mutableStateOf(false) }
    val focused = hasFocus || (previewKey != null && LocalPreviewFocus.current == previewKey)
    val shape = RoundedCornerShape(10.dp)
    val background by animateColorAsState(
        when {
            focused -> Palette.Text
            selected -> Color(0xFF1E4469)
            else -> Palette.Surface.copy(alpha = 0.85f)
        },
        tween(110),
        label = "key",
    )
    Card(
        onClick = onClick,
        modifier = modifier
            .zIndex(if (focused) 1f else 0f)
            .then(if (width != null) Modifier.width(width) else Modifier.widthIn(min = 64.dp))
            .height(height)
            .onFocusChanged { hasFocus = it.isFocused || it.hasFocus },
        shape = CardDefaults.shape(shape),
        scale = CardDefaults.scale(scale = 1f, focusedScale = 1.06f, pressedScale = 0.94f),
        border = CardDefaults.border(border = Border.None, focusedBorder = Border.None, pressedBorder = Border.None),
        colors = CardDefaults.colors(containerColor = background, focusedContainerColor = background, pressedContainerColor = background),
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .then(if (width != null) Modifier.fillMaxWidth() else Modifier.padding(horizontal = 16.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                maxLines = 1,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = when {
                    focused -> Palette.Background
                    selected -> Palette.Accent
                    else -> Palette.Text
                },
            )
        }
    }
}

// ---- right column -----------------------------------------------------------------------

@Composable
private fun EmptyState(state: SearchState, actions: SearchActions) {
    Column(Modifier.padding(top = 26.dp)) {
        if (state.recent.isNotEmpty()) {
            Text("最近搜索", style = MaterialTheme.typography.titleMedium, color = Palette.Text)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                state.recent.take(5).forEach { term ->
                    val shown = if (term.any { it.code > 0x2E80 }) term else term.uppercase()
                    KeyCap(shown, onClick = { actions.setQuery(term) }, width = null, height = 38.dp, previewKey = "recent:$term")
                }
            }
            Spacer(Modifier.height(34.dp))
        }
        Text("怎么搜最快", style = MaterialTheme.typography.titleMedium, color = Palette.Text)
        Spacer(Modifier.height(14.dp))
        Tip("首字母", "按片名拼音的首字母：山海之间 → SHZJ，输到第二三个字母通常就出来了")
        Tip("英文片名", "直接输开头几个字母，或每个单词的首字母：The Dark Knight → TDK")
        Tip("中文和演员", "切到「手机输入」，用手机打字，结果实时出现在电视上")
        Tip("长按结果", "收藏、标记看过，或打开整部剧")
    }
}

@Composable
private fun Tip(title: String, body: String) {
    Row(Modifier.padding(bottom = 14.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .padding(top = 2.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Palette.Accent.copy(alpha = 0.14f))
                .padding(horizontal = 8.dp, vertical = 3.dp),
        ) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = Palette.Accent)
        }
        Spacer(Modifier.width(12.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = Palette.TextMuted)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Results(
    state: SearchState,
    home: HomeActions,
    posterPx: Int,
    external: List<Pair<String, () -> Unit>>,
    open: (EmbyItem) -> Unit,
    onMenu: (EmbyItem) -> Unit,
    actions: SearchActions,
) {
    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = when {
                state.results.isNotEmpty() -> "找到 ${state.results.size} 部"
                state.loading -> "正在搜索…"
                else -> "没找到"
            },
            style = MaterialTheme.typography.titleMedium,
            color = Palette.Text,
        )
        if (state.loading && state.results.isNotEmpty()) {
            Spacer(Modifier.width(10.dp))
            Text("还在找…", style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint)
        }
        Spacer(Modifier.weight(1f))
        external.forEach { (label, go) ->
            Spacer(Modifier.width(8.dp))
            KeyCap(label, onClick = go, width = null, height = 34.dp, previewKey = "ext:$label")
        }
    }
    if (state.people.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(vertical = 6.dp, horizontal = 2.dp),
        ) {
            items(state.people, key = { it.id }) { person ->
                PersonCard(person, home.posterUrl(person, posterPx)) { actions.openPerson(person) }
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    if (state.results.isEmpty() && !state.loading) {
        NoResults(state.query, external)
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
    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("${person.name} 的作品", style = MaterialTheme.typography.titleMedium, color = Palette.Text)
        Spacer(Modifier.width(10.dp))
        Text(
            if (state.loading) "载入中…" else "${state.personTitles.size} 部 · 按返回键回到搜索结果",
            style = MaterialTheme.typography.labelSmall,
            color = Palette.TextFaint,
        )
        Spacer(Modifier.weight(1f))
        KeyCap("返回结果", onClick = actions::closePerson, width = null, height = 34.dp, previewKey = "person:back")
    }
    Spacer(Modifier.height(8.dp))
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
    CompositionLocalProvider(LocalBringIntoViewSpec provides rememberEdgeScrollSpec(lead = 12.dp, trail = 40.dp)) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(GRID_COLUMNS),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(top = 10.dp, bottom = 60.dp, start = 4.dp, end = 4.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(items, key = { it.id }) { item ->
                ResultCard(item, home.posterUrl(item, posterPx), onClick = { open(item) }, onMenu = { onMenu(item) })
            }
        }
    }
}

@Composable
private fun ResultCard(item: EmbyItem, imageUrl: String?, onClick: () -> Unit, onMenu: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(Modifier.width(ResultWidth)) {
        TvCard(
            onClick = onClick,
            onLongClick = onMenu,
            width = ResultWidth,
            height = ResultHeight,
            previewKey = "item:${item.id}",
            onFocused = { focused = true },
            modifier = Modifier
                .onFocusChanged { focused = it.hasFocus }
                .menuKey(onMenu),
        ) {
            Box(Modifier.fillMaxSize().background(Palette.Surface))
            Text(
                item.displayTitle,
                style = MaterialTheme.typography.labelMedium,
                color = Palette.TextMuted,
                textAlign = TextAlign.Center,
                maxLines = 3,
                modifier = Modifier.align(Alignment.Center).padding(8.dp),
            )
            RemoteImage(imageUrl, item.displayTitle, ResultWidth, ResultHeight, Modifier.fillMaxSize())
            if (item.isFavorite) FavoriteBadge(Modifier.align(Alignment.TopEnd))
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = item.displayTitle,
            style = MaterialTheme.typography.labelMedium,
            color = if (focused) Palette.Text else Palette.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val meta = listOfNotNull(item.year?.toString(), if (item.type == "Series") "剧集" else null).joinToString(" · ")
        if (meta.isNotEmpty()) {
            Text(meta, style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint, maxLines = 1)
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
            shape = CircleShape,
            focusedScale = 1.1f,
            previewKey = "person:${person.id}",
        ) {
            Box(Modifier.fillMaxSize().background(Palette.SurfaceRaised), contentAlignment = Alignment.Center) {
                Text(person.name.take(1), style = MaterialTheme.typography.titleLarge, color = Palette.Accent)
            }
            RemoteImage(imageUrl, person.name, 60.dp, 60.dp, Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(6.dp))
        Text(person.name, style = MaterialTheme.typography.labelSmall, color = Palette.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun NoResults(query: String, external: List<Pair<String, () -> Unit>>) {
    Column(Modifier.padding(top = 30.dp)) {
        val shown = if (query.any { it.code > 0x2E80 }) query else query.uppercase()
        Text("片库里没有「$shown」", style = MaterialTheme.typography.headlineSmall, color = Palette.Text)
        Spacer(Modifier.height(8.dp))
        Text(
            if (external.isEmpty()) "换几个首字母试试，或者切到「手机输入」直接打中文。" else "换几个首字母试试，或者去别的平台找找：",
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.TextMuted,
        )
        if (external.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                external.forEach { (label, go) ->
                    ActionCard(title = label, subtitle = "搜「$shown」", onClick = go, width = 180.dp, height = 84.dp, previewKey = "noresult:$label")
                }
            }
        }
    }
}
