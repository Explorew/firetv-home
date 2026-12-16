package io.github.explorew.firetvhome.ui

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import io.github.explorew.firetvhome.HomeState
import io.github.explorew.firetvhome.HomeViewModel
import io.github.explorew.firetvhome.MediaRow
import io.github.explorew.firetvhome.RowKind
import io.github.explorew.firetvhome.data.AppEntry
import io.github.explorew.firetvhome.data.AppsRepository
import io.github.explorew.firetvhome.data.Prefs
import io.github.explorew.firetvhome.emby.EmbyItem
import io.github.explorew.firetvhome.emby.EmbyLauncher
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the large area at the top of the screen describes. */
@Immutable
private sealed interface Spotlight {
    data class Media(val item: EmbyItem) : Spotlight
    data class App(val app: AppEntry, val pinned: Boolean) : Spotlight
    data class Message(val title: String, val body: String?) : Spotlight
}

private val ScreenPadding = 48.dp
private const val BACKDROP_WIDTH_PX = 1280
private const val BACKDROP_HEIGHT_PX = 720

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun HomeScreen(
    state: HomeState,
    vm: HomeViewModel,
    onOpenSettings: () -> Unit,
    onPhoneLogin: () -> Unit,
    onManualLogin: () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val posterPx = with(density) { CardSizes.PosterHeight.roundToPx() }
    val widePx = with(density) { CardSizes.WideWidth.roundToPx() }

    // A launcher never closes on Back.
    BackHandler(enabled = true) { }

    var focused by remember { mutableStateOf<Spotlight?>(null) }
    var userMoved by remember { mutableStateOf(false) }
    val firstFocus = remember { FocusRequester() }

    val fallbackSpotlight: Spotlight = when {
        !state.loggedIn -> Spotlight.Message(
            "欢迎使用 FireTV Home",
            "连接 Emby 后，这里会显示继续观看、下一集和为你推荐的片子。用手机扫码登录最省事。",
        )
        state.rows.firstOrNull()?.items?.firstOrNull() != null -> Spotlight.Media(state.rows.first().items.first())
        state.loadingRows -> Spotlight.Message("正在载入你的片库…", state.serverLabel)
        state.rowsError != null -> Spotlight.Message("Emby 暂时连不上", state.rowsError)
        else -> Spotlight.Message("片库里还没有内容", "在 Emby 里看点什么，这里就会出现推荐。")
    }
    // Debounced so fast scrolling doesn't thrash text and artwork.
    val spotlight by produceState(initialValue = focused ?: fallbackSpotlight, focused, fallbackSpotlight) {
        delay(110)
        value = focused ?: fallbackSpotlight
    }
    val backdropUrl by produceState<String?>(initialValue = null, spotlight, state.showBackdrops) {
        val url = (spotlight as? Spotlight.Media)?.item?.takeIf { state.showBackdrops }
            ?.let { vm.emby.backdropUrl(it, BACKDROP_WIDTH_PX) }
        delay(if (url == null) 0 else 220)
        value = url
    }

    val openItem: (EmbyItem) -> Unit = remember(vm) {
        { item ->
            val prefs = Prefs(context)
            if (!EmbyLauncher.open(context, item, prefs)) {
                Toast.makeText(context, "没找到 Emby 客户端，请在“设置”里选择一个", Toast.LENGTH_LONG).show()
            }
        }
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
            .background(Palette.Background)
            .onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown) userMoved = true
                false
            },
    ) {
        Backdrop(url = backdropUrl, modifier = Modifier.fillMaxSize())

        Column(Modifier.fillMaxSize()) {
            TopBar(state, vm, onOpenSettings)
            SpotlightPanel(
                spotlight = spotlight,
                modifier = Modifier
                    .padding(horizontal = ScreenPadding)
                    .height(178.dp)
                    .fillMaxWidth(0.58f),
            )
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(top = 4.dp, bottom = 120.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (!state.loggedIn) {
                    item(key = "start") {
                        CardRow(title = "开始使用") {
                            item {
                                ActionCard(
                                    title = "手机扫码登录 Emby",
                                    subtitle = "在手机上填服务器和账号，不用遥控器打字",
                                    onClick = onPhoneLogin,
                                    accent = true,
                                    modifier = Modifier
                                        .focusRequester(firstFocus)
                                        .spotlightOnFocus { focused = fallbackSpotlight },
                                )
                            }
                            item {
                                ActionCard(
                                    title = "用遥控器输入",
                                    subtitle = "手机不在身边时用",
                                    onClick = onManualLogin,
                                    modifier = Modifier.spotlightOnFocus { focused = fallbackSpotlight },
                                )
                            }
                        }
                    }
                } else if (state.rows.isEmpty()) {
                    item(key = "status") {
                        CardRow(title = "Emby") {
                            if (state.rowsError != null && !state.loadingRows) {
                                item {
                                    ActionCard(
                                        title = "重新加载",
                                        subtitle = state.rowsError,
                                        onClick = { vm.refreshRows() },
                                        accent = true,
                                        modifier = Modifier
                                            .focusRequester(firstFocus)
                                            .spotlightOnFocus { focused = fallbackSpotlight },
                                    )
                                }
                                item {
                                    ActionCard(
                                        title = "检查登录设置",
                                        subtitle = state.serverLabel,
                                        onClick = onOpenSettings,
                                        modifier = Modifier.spotlightOnFocus { focused = fallbackSpotlight },
                                    )
                                }
                            } else {
                                items(6) { PlaceholderCard() }
                            }
                        }
                    }
                }

                state.rows.forEachIndexed { rowIndex, row ->
                    item(key = "row-${row.kind}") {
                        MediaRowView(
                            row = row,
                            firstItemModifier = if (rowIndex == 0) Modifier.focusRequester(firstFocus) else Modifier,
                            imageUrl = { item ->
                                if (row.kind.isWide) vm.emby.thumbUrl(item, widePx)
                                else vm.emby.posterUrl(item, posterPx)
                            },
                            onFocus = { focused = Spotlight.Media(it) },
                            onClick = openItem,
                        )
                    }
                }

                item(key = "apps") {
                    AppsRow(
                        apps = state.apps,
                        appsLoaded = state.appsLoaded,
                        firstItemModifier = if (firstRowKey == "apps") Modifier.focusRequester(firstFocus) else Modifier,
                        isPinned = vm::isFavorite,
                        onFocus = { app, pinned -> focused = Spotlight.App(app, pinned) },
                        onClick = { app ->
                            if (!AppsRepository.launch(context, app.packageName)) {
                                Toast.makeText(context, "打不开 ${app.label}", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onTogglePin = { app ->
                            vm.toggleFavorite(app.packageName)
                            val pinned = vm.isFavorite(app.packageName)
                            focused = Spotlight.App(app, pinned)
                            Toast.makeText(
                                context,
                                if (pinned) "已固定 ${app.label}" else "已取消固定 ${app.label}",
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        onSystemSettings = { AppsRepository.openSystemSettings(context) },
                        onSystemSettingsFocus = {
                            focused = Spotlight.Message("Fire TV 系统设置", "网络、显示与声音、开发者选项等都在这里。")
                        },
                    )
                }
            }
        }
    }
}

private val RowKind.isWide: Boolean get() = this == RowKind.RESUME || this == RowKind.NEXT_UP

private fun Modifier.spotlightOnFocus(onFocused: () -> Unit): Modifier =
    onFocusChanged { if (it.hasFocus) onFocused() }

// ---- rows ---------------------------------------------------------------------------------

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun CardRow(
    title: String,
    content: LazyListScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        SectionTitle(title, Modifier.padding(start = ScreenPadding, bottom = 10.dp))
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .focusRestorer(),
            contentPadding = PaddingValues(horizontal = ScreenPadding, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

@Composable
private fun MediaRowView(
    row: MediaRow,
    firstItemModifier: Modifier,
    imageUrl: (EmbyItem) -> String?,
    onFocus: (EmbyItem) -> Unit,
    onClick: (EmbyItem) -> Unit,
) {
    CardRow(title = row.title) {
        itemsIndexed(row.items, key = { _, item -> item.id }) { index, item ->
            val wide = row.kind.isWide
            MediaCard(
                title = item.displayTitle,
                imageUrl = imageUrl(item),
                width = if (wide) CardSizes.WideWidth else CardSizes.PosterWidth,
                height = if (wide) CardSizes.WideHeight else CardSizes.PosterHeight,
                badge = if (wide) (item.episodeLabel ?: item.displayTitle) else null,
                progress = if (row.kind == RowKind.RESUME) item.progress else null,
                onClick = { onClick(item) },
                modifier = (if (index == 0) firstItemModifier else Modifier)
                    .spotlightOnFocus { onFocus(item) },
            )
        }
    }
}

@Composable
private fun AppsRow(
    apps: List<AppEntry>,
    appsLoaded: Boolean,
    firstItemModifier: Modifier,
    isPinned: (String) -> Boolean,
    onFocus: (AppEntry, Boolean) -> Unit,
    onClick: (AppEntry) -> Unit,
    onTogglePin: (AppEntry) -> Unit,
    onSystemSettings: () -> Unit,
    onSystemSettingsFocus: () -> Unit,
) {
    CardRow(title = "应用") {
        if (!appsLoaded) {
            items(5) { PlaceholderCard(CardSizes.AppWidth, CardSizes.AppHeight) }
            return@CardRow
        }
        itemsIndexed(apps, key = { _, app -> app.packageName }) { index, app ->
            val pinned = isPinned(app.packageName)
            AppCard(
                app = app,
                pinned = pinned,
                onClick = { onClick(app) },
                onLongClick = { onTogglePin(app) },
                modifier = (if (index == 0) firstItemModifier else Modifier)
                    .spotlightOnFocus { onFocus(app, pinned) }
                    .onPreviewKeyEvent {
                        // The ≡ button on the Fire TV remote pins/unpins, same as a long press.
                        if (it.key == Key.Menu && it.type == KeyEventType.KeyUp) {
                            onTogglePin(app)
                            true
                        } else {
                            false
                        }
                    },
            )
        }
        item(key = "system-settings") {
            ActionCard(
                title = "系统设置",
                subtitle = null,
                onClick = onSystemSettings,
                width = CardSizes.AppWidth,
                height = CardSizes.AppHeight,
                modifier = (if (apps.isEmpty()) firstItemModifier else Modifier)
                    .spotlightOnFocus(onSystemSettingsFocus),
            )
        }
    }
}

@Composable
private fun PlaceholderCard(width: Dp = CardSizes.PosterWidth, height: Dp = CardSizes.PosterHeight) {
    Box(
        Modifier
            .size(width, height)
            .clip(RoundedCornerShape(CardSizes.Corner))
            .background(Palette.Surface),
    )
}

// ---- top area -----------------------------------------------------------------------------

@Composable
private fun TopBar(state: HomeState, vm: HomeViewModel, onOpenSettings: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = ScreenPadding, end = ScreenPadding, top = 22.dp, bottom = 4.dp)
            .height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = state.userName?.let { "你好，$it" } ?: "FireTV Home",
            style = MaterialTheme.typography.titleSmall,
            color = Palette.TextMuted,
        )
        Spacer(Modifier.weight(1f))
        val update = state.update
        if (update != null) {
            val progress = state.updateProgress
            PillButton(
                text = if (progress != null) "正在下载 ${(progress * 100).toInt()}%" else "新版本 ${update.versionName}",
                highlighted = true,
                onClick = { vm.installUpdate() },
            )
            Spacer(Modifier.width(12.dp))
        }
        PillButton(text = "设置", onClick = onOpenSettings)
        Spacer(Modifier.width(20.dp))
        Clock()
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
            containerColor = if (highlighted) Color(0xFF17324A) else Color(0x26FFFFFF),
            contentColor = if (highlighted) Palette.Accent else Palette.Text,
            focusedContainerColor = Palette.Text,
            focusedContentColor = Palette.Background,
        ),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Clock() {
    val lifecycleOwner = LocalLifecycleOwner.current
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lifecycleOwner) {
        // Ticks only while the screen is visible.
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                delay(60_000 - now % 60_000 + 50)
            }
        }
    }
    val format = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    Text(
        text = format.format(Date(now)),
        style = MaterialTheme.typography.headlineSmall,
        color = Palette.Text,
    )
}

@Composable
private fun SpotlightPanel(spotlight: Spotlight, modifier: Modifier = Modifier) {
    Crossfade(targetState = spotlight, animationSpec = tween(180), label = "spotlight", modifier = modifier) { s ->
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
            when (s) {
                is Spotlight.Media -> MediaDetails(s.item)
                is Spotlight.App -> {
                    Headline(s.app.label)
                    Spacer(Modifier.height(10.dp))
                    Body(
                        if (s.pinned) "已固定在最前面。按住确认键或按 ≡ 取消固定。"
                        else "按住确认键或按遥控器上的 ≡，可以把它固定到最前面。",
                    )
                }
                is Spotlight.Message -> {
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
private fun MediaDetails(item: EmbyItem) {
    Headline(item.displayTitle)
    val meta = buildList {
        item.episodeLabel?.let(::add)
        if (!item.isEpisode) item.year?.let { add(it.toString()) }
        item.rating?.takeIf { it > 0 }?.let { add("★ " + String.format(Locale.US, "%.1f", it)) }
        item.runtimeMinutes?.let { add(formatRuntime(it)) }
        item.officialRating?.takeIf { it.isNotBlank() }?.let(::add)
        if (item.genres.isNotEmpty()) add(item.genres.take(3).joinToString(" / "))
    }
    if (meta.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Text(
            text = meta.joinToString("   ·   "),
            style = MaterialTheme.typography.labelLarge,
            color = Palette.Accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    val overview = item.overview?.trim()
    if (!overview.isNullOrEmpty()) {
        Spacer(Modifier.height(10.dp))
        Body(overview)
    }
}

@Composable
private fun Headline(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.displaySmall,
        color = Palette.Text,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Body(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = Palette.TextMuted,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun formatRuntime(minutes: Int): String =
    if (minutes >= 60) "${minutes / 60} 小时 ${minutes % 60} 分" else "$minutes 分钟"

// ---- backdrop -----------------------------------------------------------------------------

/**
 * Full-bleed artwork behind the top of the screen. The next image is fetched off-screen and
 * only swapped in once it is in memory, so the crossfade never shows a blank frame.
 */
@Composable
private fun Backdrop(url: String?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var displayed by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(url) {
        if (url == null) {
            displayed = null
            return@LaunchedEffect
        }
        val result = context.imageLoader.execute(backdropRequest(context, url))
        if (result is SuccessResult) displayed = url
    }
    Box(modifier) {
        Crossfade(
            targetState = displayed,
            animationSpec = tween(450),
            label = "backdrop",
            modifier = Modifier
                .align(Alignment.TopEnd)
                .fillMaxWidth(0.78f)
                .fillMaxHeight(0.74f),
        ) { current ->
            if (current != null) {
                Box(Modifier.fillMaxSize()) {
                    AsyncImage(
                        model = backdropRequest(context, current),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.TopCenter,
                        modifier = Modifier.fillMaxSize(),
                    )
                    // Fade into the background on the left (behind the text) and at the bottom (behind rows).
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                Brush.horizontalGradient(
                                    0f to Palette.Background,
                                    0.38f to Palette.Background.copy(alpha = 0.72f),
                                    1f to Color.Transparent,
                                ),
                            ),
                    )
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    0f to Color.Transparent,
                                    0.55f to Palette.Background.copy(alpha = 0.35f),
                                    1f to Palette.Background,
                                ),
                            ),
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
