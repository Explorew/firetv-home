package io.github.explorew.firetvhome.setup

import io.github.explorew.firetvhome.core.FormCodec

/** Phone-side Emby login: a form served by the TV while the QR screen is open. */
class PhoneSetupServer(
    /** Called on a background thread; returns an error message, or null on success. */
    private val onSubmit: (server: String, username: String, password: String) -> String?,
) {
    private val server = LanServer("phone-setup", PREFERRED_PORT) { request -> handle(request) }

    val token: String get() = server.token

    fun start(): Int = server.start()

    fun stop() = server.stop()

    private fun handle(request: LanRequest): LanResponse = when {
        !server.isAuthorized(request) -> LanResponse(403, LanServer.expiredPage())
        request.method == "GET" && request.path == "/" -> LanResponse(200, formPage())
        request.method == "POST" && request.path == "/submit" -> {
            val host = request.form["server"].orEmpty()
            val user = request.form["user"].orEmpty()
            val error = onSubmit(host, user, request.form["pw"].orEmpty())
            LanResponse(200, if (error == null) donePage() else formPage(error, host, user))
        }
        else -> LanResponse(404, LanServer.page("找不到页面", "<p>请重新扫描电视上的二维码。</p>"))
    }

    internal fun formPage(error: String? = null, host: String = "", user: String = ""): String {
        val esc = FormCodec::escapeHtml
        val errorHtml = error?.let { "<div class=\"err\">${esc(it)}</div>" }.orEmpty()
        return LanServer.page(
            "登录 Emby",
            """
            <p class="sub">填好后点"登录"，电视会自动刷新。</p>
            $errorHtml
            <form method="post" action="/submit" accept-charset="utf-8">
              <input type="hidden" name="t" value="$token">
              <label>服务器地址</label>
              <input name="server" value="${esc(host)}" placeholder="https://emby.example.com" inputmode="url"
                     autocapitalize="off" autocorrect="off" spellcheck="false" required>
              <label>用户名</label>
              <input name="user" value="${esc(user)}" autocapitalize="off" autocorrect="off" spellcheck="false" required>
              <label>密码</label>
              <input name="pw" type="password">
              <button type="submit">登录</button>
            </form>
            <p class="hint">可以直接粘贴网页版的地址，比如 https://emby.example.com/web/index.html。<br>
            这个页面只在电视的"扫码登录"界面打开时可用，密码只发给你的电视。</p>
            """.trimIndent(),
        )
    }

    internal fun donePage() = LanServer.page("登录成功", "<p class=\"ok\">✓ 已登录，看电视吧。</p><p class=\"sub\">可以关掉这个页面了。</p>")

    companion object {
        private const val PREFERRED_PORT = 8765

        fun localIpAddress(): String? = LanServer.localIpAddress()
    }
}
