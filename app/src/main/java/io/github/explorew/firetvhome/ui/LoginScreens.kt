package io.github.explorew.firetvhome.ui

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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.explorew.firetvhome.setup.PhoneSetupServer
import io.github.explorew.firetvhome.setup.QrCode
import kotlinx.coroutines.launch

/**
 * Shows a QR code; the phone opens a small form served by the TV itself.
 * [previewUrl] skips the local server (screenshot tests only).
 */
@Composable
fun PhoneLoginScreen(
    loginCount: Int,
    onSubmit: (server: String, username: String, password: String) -> String?,
    onDone: () -> Unit,
    onBack: () -> Unit,
    previewUrl: String? = null,
) {
    SafeBackHandler { onBack() }
    val loginCountAtOpen = remember { loginCount }
    LaunchedEffect(loginCount) {
        if (loginCount != loginCountAtOpen) onDone()
    }

    val server = remember { PhoneSetupServer(onSubmit) }
    var port by remember { mutableIntStateOf(-1) }
    var startError by remember { mutableStateOf<String?>(null) }
    DisposableEffect(server) {
        if (previewUrl == null) {
            try {
                port = server.start()
            } catch (e: Exception) {
                startError = "无法启动扫码登录：${e.message}"
            }
        }
        onDispose { server.stop() }
    }
    val ip = remember { if (previewUrl == null) PhoneSetupServer.localIpAddress() else null }
    val url = previewUrl ?: if (ip != null && port > 0) "http://$ip:$port/?t=${server.token}" else null
    val qr = remember(url) { url?.let { QrCode.render(it) } }
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { backFocus.requestFocus() } }

    Box(Modifier.fillMaxSize()) {
        AmbientBackground(Color(0xFF1C4A6E), Modifier.fillMaxSize())
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 96.dp, vertical = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(64.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(320.dp)
                    .shadow(30.dp, RoundedCornerShape(24.dp))
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.White)
                    .padding(18.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (qr != null) {
                    Image(bitmap = qr, contentDescription = "登录二维码", modifier = Modifier.fillMaxSize())
                } else {
                    Text(
                        text = startError ?: if (ip == null) "电视好像没连上网络" else "正在准备…",
                        color = Color.Black,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    "扫码登录",
                    style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.5.sp),
                    color = Palette.Accent,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "用手机登录 Emby",
                    style = MaterialTheme.typography.displaySmall.copy(fontSize = 40.sp),
                    color = Palette.Text,
                )
                Spacer(Modifier.height(28.dp))
                Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    Step(1, "手机连上和电视相同的 Wi-Fi")
                    Step(2, "用相机扫左边的二维码")
                    Step(3, "在打开的网页里填服务器、用户名和密码")
                }
                Spacer(Modifier.height(28.dp))
                if (url != null) {
                    Column(
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Palette.Surface.copy(alpha = 0.7f))
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Text("扫不了？在手机浏览器里输入", style = MaterialTheme.typography.labelSmall, color = Palette.TextMuted)
                        Spacer(Modifier.height(4.dp))
                        Text(url, style = MaterialTheme.typography.titleSmall, color = Palette.Accent)
                    }
                    Spacer(Modifier.height(24.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PillButton(text = "返回", onClick = onBack, modifier = Modifier.focusRequester(backFocus))
                    Spacer(Modifier.width(16.dp))
                    Text("登录成功后会自动回到主页", style = MaterialTheme.typography.bodySmall, color = Palette.TextFaint)
                }
            }
        }
    }
}

@Composable
private fun Step(number: Int, text: String) {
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

/** Fallback login with the remote and on-screen keyboard. */
@Composable
fun ManualLoginScreen(
    onSubmit: suspend (server: String, username: String, password: String) -> String?,
    onDone: () -> Unit,
    onBack: () -> Unit,
) {
    SafeBackHandler { onBack() }
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val firstField = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstField.requestFocus() } }

    val submit: () -> Unit = {
        if (!busy) {
            busy = true
            error = null
            scope.launch {
                val result = onSubmit(server, user, password)
                busy = false
                if (result == null) onDone() else error = result
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        AmbientBackground(DefaultAmbient, Modifier.fillMaxSize())
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 96.dp, vertical = 56.dp),
            horizontalArrangement = Arrangement.spacedBy(64.dp),
        ) {
            Column(Modifier.width(300.dp)) {
                Text(
                    "手动登录",
                    style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.5.sp),
                    color = Palette.Accent,
                )
                Spacer(Modifier.height(8.dp))
                Text("登录 Emby", style = MaterialTheme.typography.displaySmall.copy(fontSize = 40.sp), color = Palette.Text)
                Spacer(Modifier.height(16.dp))
                Text(
                    "按确认键打开键盘。服务器地址可以直接用网页版的地址，比如 https://emby.example.com/web/index.html。",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Palette.TextMuted,
                )
            }
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Palette.Surface.copy(alpha = 0.6f))
                    .padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                TvTextField(
                    value = server,
                    onValueChange = { server = it },
                    label = "服务器地址",
                    placeholder = "https://emby.example.com",
                    keyboardType = KeyboardType.Uri,
                    modifier = Modifier.focusRequester(firstField),
                )
                TvTextField(value = user, onValueChange = { user = it }, label = "用户名")
                TvTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = "密码",
                    password = true,
                    imeAction = ImeAction.Done,
                    onImeAction = submit,
                )
                if (error != null) {
                    Text(
                        error.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Error,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PillButton(text = if (busy) "正在登录…" else "登录", onClick = submit, highlighted = true)
                    PillButton(text = "取消", onClick = onBack)
                }
            }
        }
    }
}
