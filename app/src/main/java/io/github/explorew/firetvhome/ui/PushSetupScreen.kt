package io.github.explorew.firetvhome.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import android.content.Context
import kotlinx.coroutines.delay
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.explorew.firetvhome.HomeState
import io.github.explorew.firetvhome.HomeViewModel
import io.github.explorew.firetvhome.RowKind
import io.github.explorew.firetvhome.data.Prefs
import io.github.explorew.firetvhome.push.HubConfig
import io.github.explorew.firetvhome.setup.LanServer
import io.github.explorew.firetvhome.setup.PushSetupServer
import io.github.explorew.firetvhome.setup.QrCode

/** What the 推送 screen shows about the current pairing. */
data class PushStatus(
    val paired: Boolean,
    /** Hub host, e.g. "home-hub.example.workers.dev". */
    val host: String? = null,
    /** Last successful sync, ms since epoch; 0 if never. */
    val lastSyncAt: Long = 0L,
    val lastError: String? = null,
    val queued: Int = 0,
)

/** Reads the pairing state; the token itself never leaves [HubConfig]. */
internal fun readPushStatus(context: Context, state: HomeState): PushStatus {
    val config = HubConfig(context)
    val prefs = Prefs(context)
    return PushStatus(
        paired = config.isPaired,
        host = config.address?.removePrefix("https://"),
        lastSyncAt = prefs.hubLastSyncAt,
        lastError = prefs.hubLastError,
        queued = state.rows.firstOrNull { it.kind == RowKind.QUEUE }?.items?.size ?: 0,
    )
}

/** [PushSetupScreen] wired to the view model; re-reads the status every few seconds while open. */
@Composable
fun PushSetupRoute(state: HomeState, vm: HomeViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(3_000)
                tick++
            }
        }
    }
    val status = remember(tick, state.pushPairCount, state.rows) { readPushStatus(context, state) }
    PushSetupScreen(
        status = status,
        pairCount = state.pushPairCount,
        onSubmit = vm::pairPushBlocking,
        onUnpair = vm::unpairPush,
        onBack = onBack,
    )
}

/**
 * Pairs the TV with the home hub. Not paired: a QR code that opens a one-field page on
 * the phone (the connection code). Paired: status, re-pair and disconnect.
 * [previewUrl] skips the local server (screenshot tests only).
 */
@Composable
fun PushSetupScreen(
    status: PushStatus,
    pairCount: Int,
    onSubmit: (code: String) -> String?,
    onUnpair: () -> Unit,
    onBack: () -> Unit,
    previewUrl: String? = null,
    now: Long = System.currentTimeMillis(),
) {
    SafeBackHandler { onBack() }
    var pairing by remember { mutableStateOf(!status.paired) }
    val pairCountAtOpen = remember { pairCount }
    // A successful pairing from the phone flips back to the status view.
    LaunchedEffect(pairCount) {
        if (pairCount != pairCountAtOpen && status.paired) pairing = false
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.Background),
    ) {
        PageClock()
        if (pairing) {
            PairingView(
                onSubmit = onSubmit,
                onBack = if (status.paired) ({ pairing = false }) else onBack,
                previewUrl = previewUrl,
            )
        } else {
            StatusView(status, now, onRepair = { pairing = true }, onUnpair = { onUnpair(); pairing = true }, onBack = onBack)
        }
    }
}

@Composable
private fun PairingView(onSubmit: (String) -> String?, onBack: () -> Unit, previewUrl: String?) {
    val server = remember { PushSetupServer(onSubmit) }
    var port by remember { mutableIntStateOf(-1) }
    var startError by remember { mutableStateOf<String?>(null) }
    DisposableEffect(server) {
        if (previewUrl == null) {
            try {
                port = server.start()
            } catch (e: Exception) {
                startError = "无法启动配对页面：${e.message}"
            }
        }
        onDispose { server.stop() }
    }
    val ip = remember { if (previewUrl == null) LanServer.localIpAddress() else null }
    val url = previewUrl ?: if (ip != null && port > 0) "http://$ip:$port/?t=${server.token}" else null
    val qr = remember(url) { url?.let { QrCode.render(it) } }
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { backFocus.requestFocus() } }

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
                .clip(RoundedCornerShape(24.dp))
                .background(Color.White)
                .padding(18.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (qr != null) {
                Image(bitmap = qr, contentDescription = "配对二维码", modifier = Modifier.fillMaxSize())
            } else {
                Text(
                    text = startError ?: if (ip == null) "电视好像没连上网络" else "正在准备…",
                    color = Color.Black,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Eyebrow("推送")
            Spacer(Modifier.height(8.dp))
            Text("把想看的片子推到电视", style = MaterialTheme.typography.displaySmall.copy(fontSize = 36.sp), color = Palette.Text)
            Spacer(Modifier.height(26.dp))
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                NumberedStep(1, "在 Mac 上按说明复制“连接码”")
                NumberedStep(2, "手机连上和电视相同的 Wi-Fi，扫左边的二维码")
                NumberedStep(3, "把连接码粘贴到打开的网页里，点“连接”")
            }
            Spacer(Modifier.height(26.dp))
            if (url != null) {
                Column(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(Palette.Surface.copy(alpha = 0.7f))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text("也可以在电脑或手机浏览器里打开", style = MaterialTheme.typography.labelSmall, color = Palette.TextMuted)
                    Spacer(Modifier.height(4.dp))
                    Text(url, style = MaterialTheme.typography.titleSmall, color = Palette.Accent)
                }
                Spacer(Modifier.height(22.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                PillButton(text = "返回", onClick = onBack, modifier = Modifier.focusRequester(backFocus))
                Spacer(Modifier.width(16.dp))
                Text("推过来的片子只会进“待看”，不会自动播放", style = MaterialTheme.typography.bodySmall, color = Palette.TextFaint)
            }
        }
    }
}

@Composable
private fun StatusView(status: PushStatus, now: Long, onRepair: () -> Unit, onUnpair: () -> Unit, onBack: () -> Unit) {
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { backFocus.requestFocus() } }
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 120.dp, vertical = 72.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Eyebrow("推送")
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(14.dp).clip(CircleShape).background(if (status.lastError == null) Palette.Success else Palette.Warning))
            Spacer(Modifier.width(14.dp))
            Text(
                if (status.lastError == null) "已连接推送中枢" else "已配对，但最近一次没连上",
                style = MaterialTheme.typography.displaySmall.copy(fontSize = 36.sp),
                color = Palette.Text,
            )
        }
        Spacer(Modifier.height(28.dp))
        Column(
            Modifier
                .widthIn(max = 760.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Palette.Surface.copy(alpha = 0.75f))
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            InfoLine("中枢", status.host ?: "—")
            InfoLine("上次同步", if (status.lastSyncAt > 0) relativeTime(status.lastSyncAt, now) else "还没有同步过")
            InfoLine("待看", if (status.queued > 0) "${status.queued} 部" else "空")
            status.lastError?.let { InfoLine("问题", it, Palette.Warning) }
        }
        Spacer(Modifier.height(18.dp))
        Text(
            "电视回到主页时取一次推送，停在主页时每分钟取一次。推过来的片子只会进“待看”，不会自动播放。",
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.TextMuted,
            modifier = Modifier.widthIn(max = 760.dp),
        )
        Spacer(Modifier.height(30.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            PillButton(text = "返回", onClick = onBack, modifier = Modifier.focusRequester(backFocus))
            PillButton(text = "重新配对", onClick = onRepair)
            PillButton(text = "断开", onClick = onUnpair)
        }
    }
}

@Composable
private fun Eyebrow(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.5.sp), color = Palette.Accent)
}

@Composable
private fun InfoLine(label: String, value: String, color: Color = Palette.Text) {
    Row {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = Palette.TextMuted, modifier = Modifier.width(110.dp))
        Text(value, style = MaterialTheme.typography.bodyLarge, color = color)
    }
}

@Composable
private fun NumberedStep(number: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(Palette.Accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Text("$number", style = MaterialTheme.typography.labelLarge, color = Palette.Accent)
        }
        Spacer(Modifier.width(16.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp), color = Palette.Text)
    }
}

internal fun relativeTime(thenMs: Long, nowMs: Long): String {
    val minutes = (nowMs - thenMs).coerceAtLeast(0) / 60_000
    return when {
        minutes < 1 -> "刚刚"
        minutes < 60 -> "$minutes 分钟前"
        minutes < 24 * 60 -> "${minutes / 60} 小时前"
        else -> "${minutes / (24 * 60)} 天前"
    }
}
