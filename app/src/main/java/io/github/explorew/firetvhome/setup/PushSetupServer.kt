package io.github.explorew.firetvhome.setup

import io.github.explorew.firetvhome.core.FormCodec

/**
 * Phone-side pairing with the home hub: one field for the connection code
 * (`https://<hub>#<token>`), served by the TV only while the 推送 screen is open.
 */
class PushSetupServer(
    /** Called on a background thread; returns an error message, or null on success. */
    private val onSubmit: (code: String) -> String?,
) {
    private val server = LanServer("push-setup", PREFERRED_PORT) { request -> handle(request) }

    val token: String get() = server.token

    fun start(): Int = server.start()

    fun stop() = server.stop()

    private fun handle(request: LanRequest): LanResponse = when {
        !server.isAuthorized(request) -> LanResponse(403, LanServer.expiredPage())
        request.method == "GET" && request.path == "/" -> LanResponse(200, formPage())
        request.method == "POST" && request.path == "/submit" -> {
            val error = onSubmit(request.form["code"].orEmpty())
            LanResponse(200, if (error == null) donePage() else formPage(error))
        }
        else -> LanResponse(404, LanServer.page("找不到页面", "<p>请重新扫描电视上的二维码。</p>"))
    }

    internal fun formPage(error: String? = null): String {
        val errorHtml = error?.let { "<div class=\"err\">${FormCodec.escapeHtml(it)}</div>" }.orEmpty()
        return LanServer.page(
            "连接推送",
            """
            <p class="sub">把“连接码”粘贴到下面，点“连接”。电视会先试一下能不能连上，再保存。</p>
            $errorHtml
            <form method="post" action="/submit" accept-charset="utf-8">
              <input type="hidden" name="t" value="$token">
              <label>连接码</label>
              <input name="code" type="password" placeholder="https://…#…" autocomplete="off"
                     autocapitalize="off" autocorrect="off" spellcheck="false" required>
              <button type="submit">连接</button>
            </form>
            <p class="hint">连接码是中枢地址加上电视专用的密钥，在 Mac 上用说明里的命令复制。<br>
            它只发给你的电视，电视加密保存，不会再显示出来。这个页面只在电视的“推送”界面打开时可用。</p>
            """.trimIndent(),
        )
    }

    internal fun donePage() = LanServer.page(
        "已连接",
        "<p class=\"ok\">✓ 电视已连上推送中枢。</p><p class=\"sub\">以后推过来的片子会出现在首页的“待看”里。可以关掉这个页面了。</p>",
    )

    companion object {
        private const val PREFERRED_PORT = 8767
    }
}
