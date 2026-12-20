package io.github.explorew.firetvhome.setup

import io.github.explorew.firetvhome.core.FormCodec

/**
 * Phone-side page for the user's TMDb key: one field, served by the TV only while the
 * TMDb screen asks for a key. The TV checks the key with TMDb before saving it.
 */
class TmdbSetupServer(
    /** Called on a background thread; returns an error message, or null on success. */
    private val onSubmit: (key: String) -> String?,
) {
    private val server = LanServer("tmdb-setup", PREFERRED_PORT) { request -> handle(request) }

    val token: String get() = server.token

    fun start(): Int = server.start()

    fun stop() = server.stop()

    private fun handle(request: LanRequest): LanResponse = when {
        !server.isAuthorized(request) -> LanResponse(403, LanServer.expiredPage())
        request.method == "GET" && request.path == "/" -> LanResponse(200, formPage())
        request.method == "POST" && request.path == "/submit" -> {
            val error = onSubmit(request.form["key"].orEmpty())
            LanResponse(200, if (error == null) donePage() else formPage(error))
        }
        else -> LanResponse(404, LanServer.page("找不到页面", "<p>请重新扫描电视上的二维码。</p>"))
    }

    internal fun formPage(error: String? = null): String {
        val errorHtml = error?.let { "<div class=\"err\">${FormCodec.escapeHtml(it)}</div>" }.orEmpty()
        return LanServer.page(
            "TMDb 密钥",
            """
            <p class="sub">把 TMDb 的“API 读访问令牌”粘贴到下面，点“保存”。电视会先用它试一次，能用才保存。</p>
            $errorHtml
            <form method="post" action="/submit" accept-charset="utf-8">
              <input type="hidden" name="t" value="$token">
              <label>API 读访问令牌（或 API 密钥）</label>
              <input name="key" type="password" placeholder="eyJ…" autocomplete="off"
                     autocapitalize="off" autocorrect="off" spellcheck="false" required>
              <button type="submit">保存</button>
            </form>
            <p class="hint">在 <a href="https://www.themoviedb.org/settings/api" style="color:#9aa0aa">themoviedb.org → 设置 → API</a>
            里可以看到。没有的话，先免费注册，再申请一个“开发者”密钥。<br>
            电视会加密保存密钥，用它向 TMDb 查询横版图和整剧口碑。请保持电视的“TMDb 横版图与评分”界面打开。</p>
            """.trimIndent(),
        )
    }

    internal fun donePage() = LanServer.page(
        "已保存",
        "<p class=\"ok\">✓ 已开启 TMDb 横版图与评分。</p><p class=\"sub\">回到电视主页后会陆续更新。可以关掉这个页面了。</p>",
    )

    companion object {
        private const val PREFERRED_PORT = 8768
    }
}
