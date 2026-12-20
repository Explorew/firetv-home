package io.github.explorew.firetvhome.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ExitToApp
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Star
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.explorew.firetvhome.BuildConfig
import io.github.explorew.firetvhome.HomeState
import io.github.explorew.firetvhome.HomeViewModel
import io.github.explorew.firetvhome.R
import io.github.explorew.firetvhome.data.Diagnostics
import io.github.explorew.firetvhome.data.Prefs
import io.github.explorew.firetvhome.emby.EmbyClientApp
import io.github.explorew.firetvhome.emby.EmbyLauncher
import io.github.explorew.firetvhome.redirect.RedirectControl
import io.github.explorew.firetvhome.redirect.HomeRedirectService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Everything the settings page shows that comes from the system rather than [HomeState]. */
@Immutable
data class SettingsUi(
    val serviceEnabled: Boolean,
    val serviceRunning: Boolean,
    val canSelfEnable: Boolean,
    val redirectOn: Boolean,
    val directSupported: Boolean,
    val directOn: Boolean,
    val directActive: Boolean,
    val clients: List<EmbyClientApp>,
    val chosenClient: String?,
    val crash: String?,
    val events: List<String>,
    /** One line that grants everything this TV needs over ADB. */
    val adbCommand: String,
    /** Android 13+ restricted settings still block the service. */
    val restricted: Boolean = false,
    val restrictedCommand: String = "",
    val systemLabel: String = "",
    val enabling: Boolean = false,
    /** Home-hub pairing, for the 推送 row. */
    val push: PushStatus = PushStatus(paired = false),
    /** TMDb art switch and key, for the TMDb row. */
    val tmdb: TmdbUi = TmdbUi(),
)

interface SettingsActions {
    fun logout()
    fun refreshRecommendations()
    fun cycleClient()

    /** Tries to switch the Home redirect on; the outcome shows up as a toast and in [SettingsUi]. */
    fun enableRedirect()
    fun toggleRedirect()
    fun toggleDirectHome()
    fun openAmazonHome()
    fun setBackdrops(on: Boolean)
    fun setRememberRowFocus(on: Boolean)
    fun checkUpdate()
    fun installUpdate()
    fun clearCrash()
}

/** Wires [SettingsScreen] to the real system state and re-reads it on every resume. */
@Composable
fun SettingsRoute(
    state: HomeState,
    vm: HomeViewModel,
    onBack: () -> Unit,
    onPhoneLogin: () -> Unit,
    onManualLogin: () -> Unit,
    onOpenPush: () -> Unit = {},
    onOpenTmdb: () -> Unit = {},
) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    var tick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    // Re-read the system state while visible: the service can start (or be revoked) a few
    // seconds after it is switched on, and the user may run ADB commands meanwhile.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                tick++
                delay(1_500)
            }
        }
    }
    val scope = rememberCoroutineScope()
    var enabling by remember { mutableStateOf(false) }
    val events by Diagnostics.events.collectAsState()
    val clients = remember(tick / 20) { EmbyLauncher.detectClients(context) }
    val tmdbVersion = TmdbArt.configVersion
    val ui = remember(tick, events, enabling, clients, state.pushPairCount, tmdbVersion) {
        SettingsUi(
            serviceEnabled = RedirectControl.isServiceEnabled(context),
            serviceRunning = RedirectControl.isServiceRunning,
            canSelfEnable = RedirectControl.canSelfEnable(context),
            redirectOn = prefs.redirectEnabled,
            directSupported = HomeRedirectService.supportsDirectHome,
            directOn = prefs.directHome,
            directActive = HomeRedirectService.directActive,
            clients = clients,
            chosenClient = prefs.embyClientPackage,
            crash = Diagnostics.lastCrash(context),
            events = events,
            adbCommand = RedirectControl.adbSetupCommand(context),
            restricted = RedirectControl.isRestricted(context),
            restrictedCommand = RedirectControl.adbRestrictedCommand(context),
            systemLabel = RedirectControl.systemLabel,
            enabling = enabling,
            push = readPushStatus(context, state),
            tmdb = readTmdbUi(context),
        )
    }
    val actions = remember(vm) {
        object : SettingsActions {
            override fun logout() = vm.logout()
            override fun refreshRecommendations() = vm.refreshRows(forceRecommendations = true)
            override fun cycleClient() {
                val clients = EmbyLauncher.detectClients(context)
                if (clients.isEmpty()) return
                val options = listOf<String?>(null) + clients.map { it.packageName }
                prefs.embyClientPackage = options[(options.indexOf(prefs.embyClientPackage) + 1) % options.size]
                tick++
            }

            override fun enableRedirect() {
                if (enabling) return
                if (!RedirectControl.canSelfEnable(context)) {
                    if (!RedirectControl.isAmazonDevice && RedirectControl.openAccessibilitySettings(context)) {
                        Toast.makeText(context, "在系统的无障碍设置里打开「FireTV Home 主页接管」", Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(context, "还没授权：先在电脑上运行设置页里那一行命令", Toast.LENGTH_LONG).show()
                    }
                    return
                }
                enabling = true
                scope.launch {
                    val message = when (val result = RedirectControl.enable(context)) {
                        RedirectControl.EnableResult.Running -> "已开启并在运行。按一下遥控器 Home 键试试"
                        RedirectControl.EnableResult.Pending -> "已开启，系统还没启动它。等几秒再看状态"
                        RedirectControl.EnableResult.NoPermission -> "还没授权：先在电脑上运行设置页里那一行命令"
                        RedirectControl.EnableResult.Restricted -> "被系统的“受限设置”拦下了，需要在电脑上多运行一条命令（见设置页）"
                        is RedirectControl.EnableResult.Rejected -> "系统没有接受：${result.reason}"
                    }
                    enabling = false
                    tick++
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                }
            }

            override fun toggleRedirect() {
                prefs.redirectEnabled = !prefs.redirectEnabled
                HomeRedirectService.onSettingsChanged()
                tick++
            }

            override fun toggleDirectHome() {
                prefs.directHome = !prefs.directHome
                HomeRedirectService.onSettingsChanged()
                tick++
            }

            override fun openAmazonHome() {
                RedirectControl.openAmazonHomeTemporarily(context)
            }

            override fun setBackdrops(on: Boolean) = vm.setShowBackdrops(on)
            override fun setRememberRowFocus(on: Boolean) = vm.setRememberRowFocus(on)
            override fun checkUpdate() = vm.checkForUpdate(force = true)
            override fun installUpdate() = vm.installUpdate()
            override fun clearCrash() {
                Diagnostics.clearCrash(context)
                tick++
            }
        }
    }
    SettingsScreen(state, ui, actions, onBack, onPhoneLogin, onManualLogin, onOpenPush, onOpenTmdb)
}

@Composable
fun SettingsScreen(
    state: HomeState,
    ui: SettingsUi,
    actions: SettingsActions,
    onBack: () -> Unit,
    onPhoneLogin: () -> Unit,
    onManualLogin: () -> Unit,
    onOpenPush: () -> Unit = {},
    onOpenTmdb: () -> Unit = {},
) {
    SafeBackHandler { onBack() }
    var confirmLogout by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var recMessage by remember { mutableStateOf<String?>(null) }
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }

    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.Background),
    ) {
        PageClock()
        PageTitle("设置", Modifier.padding(start = 56.dp, top = 60.dp), style = TvType.PageTitleLarge)
        AccountPanel(
            state,
            Modifier
                .padding(start = 56.dp, top = 150.dp)
                .width(220.dp),
        )
        Text(
            "FireTV Home ${BuildConfig.VERSION_NAME}",
            style = TvType.Hint,
            color = Palette.Faint,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 56.dp, bottom = 24.dp),
        )
        LazyColumn(
            state = rememberLazyListState(initialFirstVisibleItemIndex = LocalPreviewScroll.current),
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 320.dp, end = 56.dp, top = 62.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 90.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            // ---- Emby ----------------------------------------------------------------------
            item { Section("Emby", first = true) }
            item {
                SettingRow(
                    title = "账号",
                    value = if (state.loggedIn) state.userName.orEmpty() else "未登录",
                    status = if (state.loggedIn) null else Palette.Warning,
                    description = if (state.loggedIn) "按确认键用手机扫码，切换到另一个账号" else "按确认键用手机扫码登录",
                    onClick = onPhoneLogin,
                    modifier = Modifier.focusRequester(firstFocus),
                )
            }
            item {
                SettingRow(
                    title = "用遥控器输入登录信息",
                    description = "手机不在身边时用",
                    onClick = onManualLogin,
                )
            }
            item {
                val label = when {
                    ui.clients.isEmpty() -> "没找到"
                    ui.chosenClient == null -> "${ui.clients.first().label}（自动）"
                    else -> ui.clients.firstOrNull { it.packageName == ui.chosenClient }?.label ?: ui.chosenClient
                }
                SettingRow(
                    title = "打开方式",
                    value = label,
                    status = if (ui.clients.isEmpty()) Palette.Warning else null,
                    description = if (ui.clients.isEmpty()) {
                        "没有找到支持跳转的 Emby 客户端，装好后回到这里"
                    } else {
                        "按确认键切换。已找到：" + ui.clients.joinToString("、") { it.label }
                    },
                    onClick = actions::cycleClient,
                    previewKey = "setting:client",
                )
            }
            if (state.loggedIn) {
                item {
                    SettingRow(
                        title = "刷新推荐",
                        description = recMessage ?: "推荐每 6 小时自动更新，也可以现在刷新",
                        describeAlways = recMessage != null,
                        onClick = {
                            actions.refreshRecommendations()
                            recMessage = "正在刷新，回到主页就能看到"
                        },
                    )
                }
                item {
                    SettingRow(
                        title = if (confirmLogout) "再按一次，确认退出" else "退出登录",
                        description = if (confirmLogout) "退出后，首页的片子和搜索都要重新登录才能看到" else null,
                        onClick = {
                            if (confirmLogout) {
                                actions.logout()
                                confirmLogout = false
                            } else {
                                confirmLogout = true
                            }
                        },
                        previewKey = "setting:logout",
                    )
                }
            }

            // ---- Push ----------------------------------------------------------------------
            item { Section("推送") }
            item {
                SettingRow(
                    title = "推送到电视",
                    value = when {
                        !ui.push.paired -> "未连接"
                        ui.push.lastError != null -> "连接有问题"
                        else -> "已连接"
                    },
                    status = when {
                        !ui.push.paired -> null
                        ui.push.lastError != null -> Palette.Warning
                        else -> Palette.Success
                    },
                    description = if (ui.push.paired) {
                        "手机和 AI 推来的片子会进首页的“待看”。按确认键查看"
                    } else {
                        "让 iPhone、Claude 把想看的片子推到电视。按确认键配对"
                    },
                    onClick = onOpenPush,
                    previewKey = "setting:push",
                )
            }

            // ---- Home button ---------------------------------------------------------------
            item { Section("主页接管") }
            item {
                val status = takeoverStatus(ui)
                SettingRow(
                    title = "主页接管服务",
                    value = status.label,
                    status = status.color,
                    description = status.help,
                    // Setup help matters before the row is reached.
                    describeAlways = !ui.serviceRunning,
                    onClick = actions::enableRedirect,
                    previewKey = "setting:takeover",
                )
            }
            item {
                SettingRow(
                    title = "接管 Home 键",
                    toggle = ui.redirectOn,
                    description = "关掉后，Home 键回到亚马逊主页",
                    onClick = actions::toggleRedirect,
                )
            }
            if (ui.directSupported) {
                item {
                    SettingRow(
                        title = "直接响应 Home 键",
                        toggle = ui.directOn,
                        description = when {
                            !ui.directOn -> "开启后接收全局按键，只处理 Home，不记录按键。长按改为打开系统设置"
                            !ui.redirectOn || !ui.serviceRunning -> "开启主页接管服务和「接管 Home 键」后生效"
                            !ui.directActive -> "当前使用窗口接管。暂停结束后自动恢复，也可关闭再开启"
                            else -> "短按直接回首页，长按尝试打开快捷设置。Input 仍由电视处理"
                        },
                        onClick = actions::toggleDirectHome,
                        previewKey = "setting:directHome",
                    )
                }
            }
            item {
                SettingRow(
                    title = "暂时回到亚马逊主页",
                    value = "5 分钟",
                    description = "5 分钟内不接管，方便用亚马逊自带的功能",
                    onClick = actions::openAmazonHome,
                )
            }

            // ---- Appearance ----------------------------------------------------------------
            item { Section("浏览与外观") }
            item {
                SettingRow(
                    title = "首页上下换行",
                    value = if (state.rememberRowFocus) "记住每行位置" else "就近选卡",
                    description = if (state.rememberRowFocus) {
                        "回到这一行时，选中上次停留的卡片。按确认键改为就近选卡"
                    } else {
                        "上下移动时，选中离当前列最近的卡片。按确认键改为记住每行位置"
                    },
                    onClick = { actions.setRememberRowFocus(!state.rememberRowFocus) },
                    previewKey = "setting:rowFocus",
                )
            }
            item {
                SettingRow(
                    title = "背景大图",
                    toggle = state.showBackdrops,
                    description = "关掉能让很旧的电视棒更流畅",
                    onClick = { actions.setBackdrops(!state.showBackdrops) },
                )
            }
            item {
                SettingRow(
                    title = "TMDb 横版图",
                    value = ui.tmdb.label,
                    status = when {
                        ui.tmdb.rejected -> Palette.Warning
                        ui.tmdb.enabled -> Palette.Success
                        else -> null
                    },
                    description = if (ui.tmdb.hasKey) {
                        "横版大图先从 TMDb 取，取不到再用 Emby 的。按确认键查看或关闭"
                    } else {
                        "横版大图先从 TMDb 取，取不到再用 Emby 的。要用你自己的免费 TMDb 密钥，按确认键设置"
                    },
                    onClick = onOpenTmdb,
                    previewKey = "setting:tmdb",
                )
            }

            // ---- Updates -------------------------------------------------------------------
            item { Section("更新") }
            item {
                val update = state.update
                val progress = state.updateProgress
                SettingRow(
                    title = when {
                        progress != null -> "正在下载更新 ${(progress * 100).toInt()}%"
                        update != null -> "下载并安装 ${update.versionName}"
                        state.checkingUpdate -> "正在检查更新…"
                        else -> "检查更新"
                    },
                    value = "当前 ${BuildConfig.VERSION_NAME}",
                    status = if (update != null) Palette.Success else null,
                    description = state.updateMessage ?: "有新版本时，首页右上角也会提示",
                    describeAlways = state.updateMessage != null,
                    onClick = { if (update != null) actions.installUpdate() else actions.checkUpdate() },
                    previewKey = "setting:update",
                )
            }

            // ---- Diagnostics ---------------------------------------------------------------
            item { Section("诊断") }
            item {
                SettingRow(
                    title = if (showDiagnostics) "收起诊断信息" else "查看诊断信息",
                    description = if (showDiagnostics) {
                        buildString {
                            append(ui.systemLabel).append('\n')
                            append("无障碍：")
                            append(if (ui.serviceEnabled) "已列入" else "未列入")
                            append(if (ui.serviceRunning) "，已运行" else "，未运行")
                            append(if (ui.canSelfEnable) "，有写设置权限" else "，无写设置权限")
                            append(if (ui.restricted) "，受限设置未允许" else "")
                            append("\n\n")
                            append("TMDb 横版图：").append(tmdbDiagnostics(ui.tmdb))
                            if (TmdbArt.log.isNotEmpty()) append('\n').append(TmdbArt.log.take(10).joinToString("\n"))
                            append("\n\n")
                            ui.crash?.let { append("上次崩溃：\n").append(it.lines().take(8).joinToString("\n")).append("\n\n") }
                            append(if (ui.events.isEmpty()) "暂无事件" else ui.events.take(15).joinToString("\n"))
                        }
                    } else {
                        "遇到问题时拍下来发给开发者"
                    },
                    describeAlways = showDiagnostics,
                    onClick = { showDiagnostics = !showDiagnostics },
                    previewKey = "setting:diagnostics",
                )
            }
            if (ui.crash != null) {
                item {
                    SettingRow(title = "清除崩溃记录", onClick = actions::clearCrash)
                }
            }
        }
    }
}

private data class TakeoverStatus(val label: String, val color: Color, val help: String)

private fun takeoverStatus(ui: SettingsUi): TakeoverStatus = when {
    ui.enabling -> TakeoverStatus("正在开启…", Palette.Accent, "正在等系统启动服务，最多几秒钟")
    ui.serviceRunning -> TakeoverStatus("运行中", Palette.Success, "按遥控器 Home 键会回到这里")
    !ui.canSelfEnable -> TakeoverStatus(
        "未授权",
        Palette.Warning,
        "只需一次：电脑连上电视后运行\n${ui.adbCommand}\n然后回来按确认键",
    )
    ui.restricted -> TakeoverStatus(
        "被系统限制",
        Palette.Warning,
        "这台电视会拦下自己安装的应用的无障碍服务。在电脑上运行\n${ui.restrictedCommand}\n然后回来按确认键",
    )
    ui.serviceEnabled -> TakeoverStatus("等待启动", Palette.Accent, "系统还没启动它。按确认键重试，或者重启一次电视")
    else -> TakeoverStatus("未开启", Palette.Warning, "按确认键开启")
}

@Composable
private fun AccountPanel(state: HomeState, modifier: Modifier = Modifier) {
    val name = state.userName?.trim().takeIf { state.loggedIn && !it.isNullOrEmpty() }
    Column(modifier) {
        Box(
            Modifier
                .size(60.dp)
                .background(Palette.FillStrong, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(name?.take(1)?.uppercase() ?: "?", style = TvType.Notice, color = Palette.Text)
        }
        Spacer(Modifier.height(14.dp))
        Text(name ?: "未登录", style = TvType.MenuItem, color = Palette.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(2.dp))
        Text(
            text = state.serverLabel ?: "用手机扫码即可登录",
            style = TvType.Note,
            color = Palette.Subtle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Section(text: String, first: Boolean = false) {
    SectionLabel(text, Modifier.padding(top = if (first) 0.dp else 16.dp, bottom = 4.dp))
}
