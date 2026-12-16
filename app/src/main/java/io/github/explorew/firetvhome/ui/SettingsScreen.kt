package io.github.explorew.firetvhome.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.explorew.firetvhome.BuildConfig
import io.github.explorew.firetvhome.HomeState
import io.github.explorew.firetvhome.HomeViewModel
import io.github.explorew.firetvhome.data.Diagnostics
import io.github.explorew.firetvhome.data.Prefs
import io.github.explorew.firetvhome.emby.EmbyLauncher
import io.github.explorew.firetvhome.redirect.RedirectControl
import kotlinx.coroutines.awaitCancellation

@Composable
fun SettingsScreen(
    state: HomeState,
    vm: HomeViewModel,
    onBack: () -> Unit,
    onPhoneLogin: () -> Unit,
    onManualLogin: () -> Unit,
) {
    BackHandler { onBack() }
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }

    // Re-read system state whenever the screen is resumed (e.g. after an ADB command).
    var resumeTick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            resumeTick++
            awaitCancellation()
        }
    }
    var localTick by remember { mutableIntStateOf(0) }
    val tick = resumeTick + localTick

    val serviceEnabled = remember(tick) { RedirectControl.isServiceEnabled(context) }
    val canSelfEnable = remember(tick) { RedirectControl.canSelfEnable(context) }
    val redirectOn = remember(tick) { prefs.redirectEnabled }
    val clients = remember(tick) { EmbyLauncher.detectClients(context) }
    val chosenClient = remember(tick) { prefs.embyClientPackage }
    val crash = remember(tick) { Diagnostics.lastCrash(context) }
    val events by Diagnostics.events.collectAsState()

    var confirmLogout by remember { mutableStateOf(false) }
    var redirectHelp by remember { mutableStateOf<String?>(null) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var recMessage by remember { mutableStateOf<String?>(null) }

    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }

    Row(
        Modifier
            .fillMaxSize()
            .background(Palette.Background)
            .padding(start = 56.dp, top = 40.dp, end = 40.dp),
    ) {
        Column(Modifier.width(260.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("设置", style = MaterialTheme.typography.displaySmall, color = Palette.Text)
            Text("FireTV Home ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium, color = Palette.TextMuted)
            Spacer(Modifier.height(8.dp))
            Text(
                "按返回键回到主页。",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.TextFaint,
            )
        }
        Spacer(Modifier.width(32.dp))
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 80.dp, end = 16.dp, start = 8.dp, top = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // ---- Emby ------------------------------------------------------------------
            item { Header("Emby") }
            item {
                SettingRow(
                    title = "账号",
                    value = if (state.loggedIn) "${state.userName} @ ${state.serverLabel}" else "未登录",
                    valueColor = if (state.loggedIn) Palette.Success else Palette.Warning,
                    description = "用手机扫码登录最方便",
                    onClick = onPhoneLogin,
                    modifier = Modifier.focusRequester(firstFocus),
                )
            }
            item { SettingRow(title = "用遥控器输入登录信息", onClick = onManualLogin) }
            if (state.loggedIn) {
                item {
                    SettingRow(
                        title = if (confirmLogout) "再按一次确认退出" else "退出登录",
                        valueColor = Palette.Error,
                        value = if (confirmLogout) "确认" else null,
                        onClick = {
                            if (confirmLogout) {
                                vm.logout()
                                confirmLogout = false
                            } else {
                                confirmLogout = true
                            }
                        },
                    )
                }
                item {
                    SettingRow(
                        title = "刷新推荐",
                        description = recMessage ?: "推荐每 6 小时自动更新一次，也可以现在就刷新",
                        onClick = {
                            vm.refreshRows(forceRecommendations = true)
                            recMessage = "正在刷新，回到主页就能看到"
                        },
                    )
                }
            }
            item {
                val label = when {
                    clients.isEmpty() -> "没找到"
                    chosenClient == null -> "自动（${clients.first().label}）"
                    else -> clients.firstOrNull { it.packageName == chosenClient }?.label ?: chosenClient
                }
                SettingRow(
                    title = "用哪个 Emby 客户端打开",
                    description = if (clients.isEmpty()) {
                        "没有找到支持跳转的 Emby 客户端。装好后回到这里。"
                    } else {
                        "按确认键切换。找到 ${clients.size} 个：" + clients.joinToString("、") { it.label }
                    },
                    value = label,
                    onClick = {
                        if (clients.isNotEmpty()) {
                            val options = listOf<String?>(null) + clients.map { it.packageName }
                            val next = options[(options.indexOf(chosenClient) + 1) % options.size]
                            prefs.embyClientPackage = next
                            localTick++
                        }
                    },
                )
            }

            // ---- Home button -------------------------------------------------------------
            item { Header("主页接管") }
            item {
                SettingRow(
                    title = "主页接管服务",
                    value = if (serviceEnabled) "已开启" else "未开启",
                    valueColor = if (serviceEnabled) Palette.Success else Palette.Warning,
                    description = redirectHelp ?: when {
                        serviceEnabled -> "按遥控器 Home 键会回到这里。"
                        canSelfEnable -> "按确认键开启。"
                        else -> "需要先在电脑上运行一次：" + RedirectControl.adbGrantCommand(context) +
                            "，然后回到这里按确认键。"
                    },
                    onClick = {
                        when {
                            serviceEnabled -> Unit
                            canSelfEnable -> {
                                redirectHelp = if (RedirectControl.selfEnable(context)) null else "开启失败，请看下方诊断信息。"
                            }
                            else -> {
                                if (!RedirectControl.openAccessibilitySettings(context)) {
                                    redirectHelp = "这台电视没有无障碍设置页面。请在电脑上运行：" +
                                        RedirectControl.adbGrantCommand(context)
                                }
                            }
                        }
                        localTick++
                    },
                )
            }
            item {
                SettingRow(
                    title = "接管 Home 键",
                    value = if (redirectOn) "开" else "关",
                    valueColor = if (redirectOn) Palette.Success else Palette.TextMuted,
                    description = "关掉后，Home 键会回到亚马逊主页。",
                    onClick = {
                        prefs.redirectEnabled = !prefs.redirectEnabled
                        localTick++
                    },
                )
            }
            item {
                SettingRow(
                    title = "暂时回到亚马逊主页",
                    description = "5 分钟内不接管，方便使用亚马逊自带的功能。",
                    onClick = { RedirectControl.openAmazonHomeTemporarily(context) },
                )
            }

            // ---- Appearance ----------------------------------------------------------------
            item { Header("外观") }
            item {
                SettingRow(
                    title = "背景大图",
                    value = if (state.showBackdrops) "开" else "关",
                    description = "关掉可以让很旧的电视棒更流畅。",
                    onClick = { vm.setShowBackdrops(!state.showBackdrops) },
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
                    value = "当前 ${BuildConfig.VERSION_NAME}",
                    description = state.updateMessage,
                    onClick = {
                        if (update != null) vm.installUpdate() else vm.checkForUpdate(force = true)
                    },
                )
            }

            // ---- Diagnostics ----------------------------------------------------------------
            item { Header("诊断") }
            item {
                SettingRow(
                    title = if (showDiagnostics) "收起诊断信息" else "查看诊断信息",
                    description = if (showDiagnostics) {
                        buildString {
                            if (crash != null) append("上次崩溃：\n").append(crash.lines().take(8).joinToString("\n")).append("\n\n")
                            append(if (events.isEmpty()) "暂无事件" else events.take(15).joinToString("\n"))
                        }
                    } else {
                        "遇到问题时拍下来发给开发者"
                    },
                    onClick = { showDiagnostics = !showDiagnostics },
                )
            }
            if (crash != null) {
                item {
                    SettingRow(
                        title = "清除崩溃记录",
                        onClick = {
                            Diagnostics.clearCrash(context)
                            localTick++
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun Header(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = Palette.Accent,
        modifier = Modifier.padding(top = 14.dp, bottom = 2.dp, start = 4.dp),
    )
}
