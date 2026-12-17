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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ExitToApp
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
import kotlinx.coroutines.awaitCancellation

/** Everything the settings page shows that comes from the system rather than [HomeState]. */
@Immutable
data class SettingsUi(
    val serviceEnabled: Boolean,
    val serviceRunning: Boolean,
    val canSelfEnable: Boolean,
    val redirectOn: Boolean,
    val clients: List<EmbyClientApp>,
    val chosenClient: String?,
    val crash: String?,
    val events: List<String>,
    val adbCommand: String,
    val adbEnableCommand: String = "",
)

interface SettingsActions {
    fun logout()
    fun refreshRecommendations()
    fun cycleClient()

    /** Tries to switch the Home redirect on; returns a hint for the user if that needs ADB. */
    fun enableRedirect(): String?
    fun toggleRedirect()
    fun openAmazonHome()
    fun setBackdrops(on: Boolean)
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
) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    var tick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            tick++
            awaitCancellation()
        }
    }
    val events by Diagnostics.events.collectAsState()
    val ui = remember(tick, events) {
        SettingsUi(
            serviceEnabled = RedirectControl.isServiceEnabled(context),
            serviceRunning = RedirectControl.isServiceRunning(context),
            canSelfEnable = RedirectControl.canSelfEnable(context),
            redirectOn = prefs.redirectEnabled,
            clients = EmbyLauncher.detectClients(context),
            chosenClient = prefs.embyClientPackage,
            crash = Diagnostics.lastCrash(context),
            events = events,
            adbCommand = RedirectControl.adbGrantCommand(context),
            adbEnableCommand = RedirectControl.adbEnableCommand(context),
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

            override fun enableRedirect(): String? {
                val message = when {
                    RedirectControl.isServiceEnabled(context) -> "已经是开启状态了"
                    RedirectControl.canSelfEnable(context) -> when (val r = RedirectControl.selfEnable(context)) {
                        RedirectControl.EnableResult.Enabled -> "已开启。按一下遥控器 Home 键试试"
                        RedirectControl.EnableResult.NoPermission -> "还没授权，请先运行：" + RedirectControl.adbGrantCommand(context)
                        is RedirectControl.EnableResult.Rejected ->
                            "系统没有接受（${r.reason}）。可以改在电脑上运行：" + RedirectControl.adbEnableCommand(context)
                    }
                    // Fire OS's own accessibility page is blank or missing, so only other TVs get sent there.
                    !RedirectControl.isAmazonDevice && RedirectControl.openAccessibilitySettings(context) ->
                        "在系统的无障碍设置里打开「FireTV Home 主页接管」"
                    else -> "还没授权。在电脑上运行一次：" + RedirectControl.adbGrantCommand(context) + "，再回来按确认键"
                }
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                tick++
                return message
            }

            override fun toggleRedirect() {
                prefs.redirectEnabled = !prefs.redirectEnabled
                tick++
            }

            override fun openAmazonHome() {
                RedirectControl.openAmazonHomeTemporarily(context)
            }

            override fun setBackdrops(on: Boolean) = vm.setShowBackdrops(on)
            override fun checkUpdate() = vm.checkForUpdate(force = true)
            override fun installUpdate() = vm.installUpdate()
            override fun clearCrash() {
                Diagnostics.clearCrash(context)
                tick++
            }
        }
    }
    SettingsScreen(state, ui, actions, onBack, onPhoneLogin, onManualLogin)
}

@Composable
fun SettingsScreen(
    state: HomeState,
    ui: SettingsUi,
    actions: SettingsActions,
    onBack: () -> Unit,
    onPhoneLogin: () -> Unit,
    onManualLogin: () -> Unit,
) {
    SafeBackHandler { onBack() }
    var confirmLogout by remember { mutableStateOf(false) }
    var redirectHelp by remember { mutableStateOf<String?>(null) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var recMessage by remember { mutableStateOf<String?>(null) }
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }

    Box(Modifier.fillMaxSize()) {
        AmbientBackground(DefaultAmbient, Modifier.fillMaxSize())
        Row(
            Modifier
                .fillMaxSize()
                .padding(start = 60.dp, top = 48.dp, end = 44.dp),
        ) {
            SidePanel(state, Modifier.width(270.dp))
            Spacer(Modifier.width(40.dp))
            LazyColumn(
                state = rememberLazyListState(initialFirstVisibleItemIndex = LocalPreviewScroll.current),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 90.dp, end = 16.dp, start = 10.dp, top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // ---- Emby ------------------------------------------------------------------
                item { Header("Emby") }
                item {
                    SettingRow(
                        title = "账号",
                        icon = Icons.Outlined.AccountCircle,
                        value = if (state.loggedIn) "${state.userName} @ ${state.serverLabel}" else "未登录",
                        valueColor = if (state.loggedIn) Palette.Success else Palette.Warning,
                        description = if (state.loggedIn) "按确认键用手机扫码切换账号" else "按确认键用手机扫码登录",
                        onClick = onPhoneLogin,
                        modifier = Modifier.focusRequester(firstFocus),
                    )
                }
                item {
                    SettingRow(
                        title = "用遥控器输入登录信息",
                        icon = Icons.Outlined.Edit,
                        description = "手机不在身边时用",
                        onClick = onManualLogin,
                    )
                }
                item {
                    val label = when {
                        ui.clients.isEmpty() -> "没找到"
                        ui.chosenClient == null -> "自动 · ${ui.clients.first().label}"
                        else -> ui.clients.firstOrNull { it.packageName == ui.chosenClient }?.label ?: ui.chosenClient
                    }
                    SettingRow(
                        title = "用哪个 Emby 客户端打开",
                        icon = Icons.Outlined.PlayArrow,
                        description = if (ui.clients.isEmpty()) {
                            "没有找到支持跳转的 Emby 客户端，装好后回到这里"
                        } else {
                            "按确认键切换 · 已找到 " + ui.clients.joinToString("、") { it.label }
                        },
                        value = label,
                        onClick = actions::cycleClient,
                    )
                }
                if (state.loggedIn) {
                    item {
                        SettingRow(
                            title = "刷新推荐",
                            icon = Icons.Outlined.Refresh,
                            description = recMessage ?: "推荐每 6 小时自动更新，也可以现在刷新",
                            onClick = {
                                actions.refreshRecommendations()
                                recMessage = "正在刷新，回到主页就能看到"
                            },
                        )
                    }
                    item {
                        SettingRow(
                            title = if (confirmLogout) "再按一次确认退出" else "退出登录",
                            icon = Icons.AutoMirrored.Outlined.ExitToApp,
                            value = if (confirmLogout) "确认" else null,
                            valueColor = Palette.Error,
                            onClick = {
                                if (confirmLogout) {
                                    actions.logout()
                                    confirmLogout = false
                                } else {
                                    confirmLogout = true
                                }
                            },
                        )
                    }
                }

                // ---- Home button -------------------------------------------------------------
                item { Header("主页接管") }
                item {
                    SettingRow(
                        title = "主页接管服务",
                        icon = Icons.Outlined.Home,
                        value = when {
                            ui.serviceEnabled && ui.serviceRunning -> "● 运行中"
                            ui.serviceEnabled -> "● 已开启"
                            ui.canSelfEnable -> "● 未开启"
                            else -> "● 未授权"
                        },
                        valueColor = if (ui.serviceEnabled) Palette.Success else Palette.Warning,
                        description = redirectHelp ?: when {
                            ui.serviceEnabled && ui.serviceRunning -> "按遥控器 Home 键会回到这里"
                            ui.serviceEnabled -> "已开启，但系统还没启动它。等几秒，或者重启一次电视"
                            ui.canSelfEnable -> "已授权，按确认键开启"
                            else -> "还没授权（只需一次）：在电脑上运行 ${ui.adbCommand}，然后回来按确认键"
                        },
                        onClick = { redirectHelp = actions.enableRedirect() },
                    )
                }
                item {
                    SettingRow(
                        title = "接管 Home 键",
                        icon = Icons.Outlined.CheckCircle,
                        value = if (ui.redirectOn) "开" else "关",
                        valueColor = if (ui.redirectOn) Palette.Success else Palette.TextMuted,
                        description = "关掉后 Home 键回到亚马逊主页",
                        onClick = actions::toggleRedirect,
                    )
                }
                item {
                    SettingRow(
                        title = "暂时回到亚马逊主页",
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        description = "5 分钟内不接管，方便用亚马逊自带的功能",
                        onClick = actions::openAmazonHome,
                    )
                }

                // ---- Appearance ----------------------------------------------------------------
                item { Header("外观") }
                item {
                    SettingRow(
                        title = "背景大图",
                        icon = Icons.Outlined.Star,
                        value = if (state.showBackdrops) "开" else "关",
                        description = "关掉能让很旧的电视棒更流畅",
                        onClick = { actions.setBackdrops(!state.showBackdrops) },
                    )
                }

                // ---- Updates --------------------------------------------------------------------
                item { Header("更新") }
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
                        icon = Icons.Outlined.Notifications,
                        value = "当前 ${BuildConfig.VERSION_NAME}",
                        description = state.updateMessage ?: "有新版本时首页右上角也会提示",
                        onClick = { if (update != null) actions.installUpdate() else actions.checkUpdate() },
                        previewKey = "setting:update",
                    )
                }

                // ---- Diagnostics ----------------------------------------------------------------
                item { Header("诊断") }
                item {
                    SettingRow(
                        title = if (showDiagnostics) "收起诊断信息" else "查看诊断信息",
                        icon = Icons.Outlined.Build,
                        description = if (showDiagnostics) {
                            buildString {
                                ui.crash?.let { append("上次崩溃：\n").append(it.lines().take(8).joinToString("\n")).append("\n\n") }
                                append(if (ui.events.isEmpty()) "暂无事件" else ui.events.take(15).joinToString("\n"))
                            }
                        } else {
                            "遇到问题时拍下来发给开发者"
                        },
                        onClick = { showDiagnostics = !showDiagnostics },
                        previewKey = "setting:diagnostics",
                    )
                }
                if (ui.crash != null) {
                    item {
                        SettingRow(title = "清除崩溃记录", icon = Icons.Outlined.Delete, onClick = actions::clearCrash)
                    }
                }
            }
        }
    }
}

@Composable
private fun SidePanel(state: HomeState, modifier: Modifier = Modifier) {
    Column(modifier) {
        Image(
            painter = painterResource(R.mipmap.ic_launcher),
            contentDescription = null,
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(16.dp)),
        )
        Spacer(Modifier.height(20.dp))
        Text("设置", style = MaterialTheme.typography.displaySmall.copy(fontSize = 40.sp), color = Palette.Text)
        Spacer(Modifier.height(6.dp))
        Text("FireTV Home ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium, color = Palette.TextMuted)
        Spacer(Modifier.height(28.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Palette.Surface.copy(alpha = 0.7f))
                .padding(16.dp),
        ) {
            Text("EMBY", style = MaterialTheme.typography.labelSmall, color = Palette.Accent)
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (state.loggedIn) state.userName.orEmpty() else "未登录",
                style = MaterialTheme.typography.titleMedium,
                color = Palette.Text,
            )
            Text(
                text = state.serverLabel ?: "用手机扫码即可登录",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 40.dp)) {
            Text("按 ", style = MaterialTheme.typography.bodySmall, color = Palette.TextFaint)
            Text("返回", style = MaterialTheme.typography.labelMedium, color = Palette.TextMuted)
            Text(" 键回到主页", style = MaterialTheme.typography.bodySmall, color = Palette.TextFaint)
        }
    }
}

@Composable
private fun Header(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = Palette.Accent,
        modifier = Modifier.padding(top = 16.dp, bottom = 2.dp, start = 6.dp),
    )
}
