package io.github.explorew.firetvhome.ui

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.explorew.firetvhome.art.TmdbConfig
import io.github.explorew.firetvhome.setup.LanServer
import io.github.explorew.firetvhome.setup.QrCode
import io.github.explorew.firetvhome.setup.TmdbSetupServer

/** What the settings row and the TMDb screen show. The key itself never leaves [TmdbConfig]. */
@Immutable
data class TmdbUi(
    val hasKey: Boolean = false,
    val enabled: Boolean = false,
    val rejected: Boolean = false,
    /** Titles whose TMDb art is kept on the TV. */
    val kept: Int = 0,
    val summary: TmdbArt.Summary = TmdbArt.Summary(),
) {
    val label: String
        get() = when {
            !hasKey -> "未设置"
            rejected -> "密钥失效"
            enabled -> "已开启"
            else -> "已关闭"
        }
}

internal fun readTmdbUi(context: Context): TmdbUi {
    val config = TmdbConfig(context)
    return TmdbUi(
        hasKey = config.hasKey,
        enabled = config.enabled,
        rejected = TmdbArt.mode == TmdbArt.Mode.KEY_REJECTED,
        kept = TmdbArt.found.size,
        summary = TmdbArt.summary,
    )
}

/** One line for 设置 → 诊断. */
internal fun tmdbDiagnostics(ui: TmdbUi): String = when {
    !ui.hasKey -> "没有设置密钥"
    !ui.enabled -> "已关闭"
    else -> buildString {
        if (ui.rejected) append("密钥被拒绝，已停止查询；")
        append("存着 ${ui.kept} 部的图")
        val s = ui.summary
        if (s.asked == 0) {
            append("；这次运行还没查过")
        } else {
            append("；这次运行查了 ${s.asked} 次：找到 ${s.found}，没有横版图 ${s.noArt}，没对上 ${s.unmatched}，没查成 ${s.failed}，平均 ${s.averageMs}ms")
        }
    }
}

/** [TmdbScreen] wired to the real switch and key. */
@Composable
fun TmdbRoute(onBack: () -> Unit) {
    val context = LocalContext.current
    val version = TmdbArt.configVersion
    val ui = remember(version, TmdbArt.summary, TmdbArt.found.size) { readTmdbUi(context) }
    TmdbScreen(
        ui = ui,
        configVersion = version,
        onSubmit = { TmdbArt.saveKeyBlocking(context, it) },
        onToggle = { TmdbArt.setEnabled(context, !ui.enabled) },
        onForget = { TmdbArt.forget(context) },
        onBack = onBack,
    )
}

/**
 * TMDb art: without a key, a QR code that opens a one-field page on the phone; with one, the
 * switch, a new key and deleting it. [previewUrl] skips the local server (screenshot tests).
 */
@Composable
fun TmdbScreen(
    ui: TmdbUi,
    configVersion: Int,
    onSubmit: (key: String) -> String?,
    onToggle: () -> Unit,
    onForget: () -> Unit,
    onBack: () -> Unit,
    previewUrl: String? = null,
) {
    var askingKey by remember { mutableStateOf(!ui.hasKey) }
    val versionAtOpen = remember { configVersion }
    // A key saved from the phone flips back to the status view; deleting the key asks again.
    LaunchedEffect(configVersion) {
        if (!ui.hasKey) {
            askingKey = true
        } else if (configVersion != versionAtOpen) {
            askingKey = false
        }
    }
    val back: () -> Unit = if (askingKey && ui.hasKey) ({ askingKey = false }) else onBack
    SafeBackHandler { back() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.Background),
    ) {
        PageClock()
        if (askingKey) {
            KeyView(onSubmit = onSubmit, onBack = back, previewUrl = previewUrl)
        } else {
            StatusView(ui, onToggle = onToggle, onNewKey = { askingKey = true }, onForget = onForget)
        }
    }
}

@Composable
private fun KeyView(onSubmit: (String) -> String?, onBack: () -> Unit, previewUrl: String?) {
    val server = remember { TmdbSetupServer(onSubmit) }
    var port by remember { mutableIntStateOf(-1) }
    var startError by remember { mutableStateOf<String?>(null) }
    DisposableEffect(server) {
        if (previewUrl == null) {
            try {
                port = server.start()
            } catch (e: Exception) {
                startError = "无法启动填写页面：${e.message}"
            }
        }
        onDispose { server.stop() }
    }
    val ip = remember { if (previewUrl == null) LanServer.localIpAddress() else null }
    val url = previewUrl ?: if (ip != null && port > 0) "http://$ip:$port/?t=${server.token}" else null
    val qr = remember(url) { url?.let { QrCode.render(it) } }
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (previewUrl == null) runCatching { backFocus.requestFocus() } }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 96.dp, vertical = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(64.dp),
    ) {
        Box(
            modifier = Modifier
                .size(300.dp)
                .background(Color.White, RoundedCornerShape(16.dp))
                .padding(18.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (qr != null) {
                Image(bitmap = qr, contentDescription = "填写密钥的二维码", modifier = Modifier.fillMaxSize())
            } else {
                Text(
                    text = startError ?: if (ip == null) "电视好像没连上网络" else "正在准备…",
                    color = Color.Black,
                    style = TvType.Body,
                )
            }
        }
        Column(Modifier.weight(1f)) {
            PageTitle("TMDb 横版图")
            Spacer(Modifier.height(10.dp))
            Text(
                "横版大图先从 TMDb 取，取不到再用 Emby 的。需要你自己的 TMDb 密钥，免费。",
                style = TvType.Body,
                color = Palette.Subtle,
            )
            Spacer(Modifier.height(26.dp))
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                KeyStep(1, "在 themoviedb.org 登录，打开“设置 → API”")
                KeyStep(2, "手机连上和电视相同的 Wi-Fi，扫左边的二维码")
                KeyStep(3, "把“API 读访问令牌”粘贴进去，点“保存”")
            }
            Spacer(Modifier.height(28.dp))
            if (url != null) {
                Text("扫不了？在手机浏览器里输入", style = TvType.Note, color = Palette.Subtle)
                Spacer(Modifier.height(4.dp))
                Text(url, style = TvType.ResultTitle, color = Palette.Text)
                Spacer(Modifier.height(28.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                PillButton(text = "返回", onClick = onBack, modifier = Modifier.focusRequester(backFocus))
                Spacer(Modifier.width(16.dp))
                Text("密钥只存在这台电视上，加密保存", style = TvType.Note, color = Palette.Faint)
            }
        }
    }
}

@Composable
private fun KeyStep(number: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(28.dp)
                .background(Palette.FillStrong, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text("$number", style = TvType.TabLabel, color = Palette.Text)
        }
        Spacer(Modifier.width(14.dp))
        Text(text, style = TvType.MenuItem, color = Palette.Text)
    }
}

@Composable
private fun StatusView(ui: TmdbUi, onToggle: () -> Unit, onNewKey: () -> Unit, onForget: () -> Unit) {
    var confirmForget by remember { mutableStateOf(false) }
    val firstFocus = remember { FocusRequester() }
    val preview = LocalPreviewImages.current != null
    LaunchedEffect(Unit) { if (!preview) runCatching { firstFocus.requestFocus() } }

    Box(Modifier.fillMaxSize()) {
        PageTitle("TMDb 横版图", Modifier.padding(start = 56.dp, top = 60.dp))
        Column(
            Modifier
                .padding(start = 56.dp, top = 150.dp)
                .width(220.dp),
        ) {
            val statusColor = when {
                ui.rejected -> Palette.Warning
                ui.enabled -> Palette.Success
                else -> Palette.Faint
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(statusColor, CircleShape))
                Spacer(Modifier.width(10.dp))
                Text(ui.label, style = TvType.MenuItem, color = Palette.Text)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = when {
                    ui.rejected -> "TMDb 不再接受这个密钥，换一个就好。已经存着的 ${ui.kept} 部的图照常显示。"
                    ui.enabled -> "存着 ${ui.kept} 部的图。没对上的片子用 Emby 的图。"
                    else -> "现在只用 Emby 的图。"
                },
                style = TvType.Note,
                color = Palette.Subtle,
            )
        }
        Column(
            Modifier
                .fillMaxWidth()
                // Level with the status on the left, and clear of the clock.
                .padding(start = 320.dp, end = 56.dp, top = 140.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            SettingRow(
                title = "使用 TMDb 的图",
                toggle = ui.enabled,
                description = if (ui.enabled) "关掉后只用 Emby 的图，存着的 TMDb 图也会清掉" else "打开后，横版大图先从 TMDb 取",
                onClick = onToggle,
                previewKey = "tmdb:toggle",
                modifier = Modifier.focusRequester(firstFocus),
            )
            SettingRow(
                title = "更换密钥",
                description = "用手机扫码，填一个新的",
                onClick = onNewKey,
                previewKey = "tmdb:new",
            )
            SettingRow(
                title = if (confirmForget) "再按一次，确认删除" else "删除密钥",
                description = "删除后不再连接 TMDb，存着的图也会清掉",
                onClick = {
                    if (confirmForget) {
                        confirmForget = false
                        onForget()
                    } else {
                        confirmForget = true
                    }
                },
                previewKey = "tmdb:forget",
            )
            Spacer(Modifier.height(28.dp))
            Text(
                "横版图来自 TMDB，按片子的 TMDb 编号或片名和年份查找，不会发出 Emby 的地址或账号。\n" +
                    "This product uses the TMDB API but is not endorsed or certified by TMDB.",
                style = TvType.Note,
                color = Palette.Faint,
                modifier = Modifier.padding(horizontal = 18.dp),
            )
        }
    }
}
