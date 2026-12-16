package io.github.explorew.firetvhome.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.explorew.firetvhome.HomeState
import io.github.explorew.firetvhome.HomeViewModel
import io.github.explorew.firetvhome.setup.PhoneSetupServer
import io.github.explorew.firetvhome.setup.QrCode
import kotlinx.coroutines.launch

/** Shows a QR code; the phone opens a small form served by the TV itself. */
@Composable
fun PhoneLoginScreen(state: HomeState, vm: HomeViewModel, onDone: () -> Unit, onBack: () -> Unit) {
    BackHandler { onBack() }
    val loginCountAtOpen = remember { state.loginCount }
    LaunchedEffect(state.loginCount) {
        if (state.loginCount != loginCountAtOpen) onDone()
    }

    val server = remember { PhoneSetupServer { s, u, p -> vm.loginBlocking(s, u, p) } }
    var port by remember { mutableIntStateOf(-1) }
    var startError by remember { mutableStateOf<String?>(null) }
    DisposableEffect(server) {
        try {
            port = server.start()
        } catch (e: Exception) {
            startError = "无法启动扫码登录：${e.message}"
        }
        onDispose { server.stop() }
    }
    val ip = remember { PhoneSetupServer.localIpAddress() }
    val url = if (ip != null && port > 0) "http://$ip:$port/?t=${server.token}" else null
    val qr = remember(url) { url?.let { QrCode.render(it) } }
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { backFocus.requestFocus() } }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(Palette.Background)
            .padding(horizontal = 72.dp, vertical = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(56.dp),
    ) {
        Box(
            modifier = Modifier
                .size(300.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color.White)
                .padding(14.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (qr != null) {
                Image(bitmap = qr, contentDescription = "登录二维码", modifier = Modifier.fillMaxSize())
            } else {
                Text(
                    text = startError ?: if (ip == null) "没连上网络" else "正在准备…",
                    color = Color.Black,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("用手机扫码登录 Emby", style = MaterialTheme.typography.displaySmall, color = Palette.Text)
            Step(1, "手机连上和电视相同的 Wi-Fi")
            Step(2, "用相机扫左边的二维码，打开登录页")
            Step(3, "填服务器地址、用户名和密码，点“登录”")
            Spacer(Modifier.height(4.dp))
            if (url != null) {
                Text("扫不了的话，在手机浏览器里输入：", style = MaterialTheme.typography.bodyMedium, color = Palette.TextMuted)
                Text(url, style = MaterialTheme.typography.titleMedium, color = Palette.Accent)
            }
            Spacer(Modifier.height(10.dp))
            PillButton(text = "返回", onClick = onBack, modifier = Modifier.focusRequester(backFocus))
        }
    }
}

@Composable
private fun Step(number: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(Palette.SurfaceRaised),
            contentAlignment = Alignment.Center,
        ) {
            Text("$number", style = MaterialTheme.typography.labelLarge, color = Palette.Accent)
        }
        Spacer(Modifier.width(14.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = Palette.Text)
    }
}

/** Fallback login with the remote and on-screen keyboard. */
@Composable
fun ManualLoginScreen(vm: HomeViewModel, onDone: () -> Unit, onBack: () -> Unit) {
    BackHandler { onBack() }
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
                val result = vm.login(server, user, password)
                busy = false
                if (result == null) onDone() else error = result
            }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(Palette.Background)
            .padding(horizontal = 72.dp, vertical = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(56.dp),
    ) {
        Column(Modifier.width(300.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("登录 Emby", style = MaterialTheme.typography.displaySmall, color = Palette.Text)
            Text(
                "按确认键打开键盘。服务器地址可以直接用网页版的地址。",
                style = MaterialTheme.typography.bodyLarge,
                color = Palette.TextMuted,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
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
                Text(error.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = Palette.Error)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton(text = if (busy) "正在登录…" else "登录", onClick = submit, highlighted = true)
                PillButton(text = "取消", onClick = onBack)
            }
        }
    }
}
