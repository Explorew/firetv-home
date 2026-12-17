package io.github.explorew.firetvhome.setup

/**
 * Phone keyboard for search: the phone page sends what you type (after a short pause,
 * and after Chinese IME composition finishes) and the TV updates its results live.
 */
class PhoneSearchServer(
    /** Called on a background thread with the full text of the phone's search box. */
    private val onQuery: (String) -> Unit,
) {
    private val server = LanServer("phone-search", PREFERRED_PORT) { request -> handle(request) }

    val token: String get() = server.token

    fun start(): Int = server.start()

    fun stop() = server.stop()

    private fun handle(request: LanRequest): LanResponse = when {
        !server.isAuthorized(request) -> LanResponse(403, LanServer.expiredPage())
        request.method == "GET" && request.path == "/" -> LanResponse(200, inputPage())
        request.method == "POST" && request.path == "/q" -> {
            onQuery(request.form["q"].orEmpty().take(MAX_QUERY))
            LanResponse(200, "ok", "text/plain; charset=utf-8")
        }
        else -> LanResponse(404, LanServer.page("找不到页面", "<p>请重新扫描电视上的二维码。</p>"))
    }

    internal fun inputPage(): String = LanServer.page(
        "在手机上搜索",
        """
        <p class="sub">打字的同时，电视上会实时显示结果。</p>
        <form id="f" autocomplete="off">
          <input id="q" class="big" placeholder="片名、演员……" autofocus enterkeyhint="search"
                 autocapitalize="off" autocorrect="off" spellcheck="false">
        </form>
        <p id="st" class="hint">已连接电视</p>
        <script>
          const t = "$token";
          const q = document.getElementById("q");
          const st = document.getElementById("st");
          let timer = null;
          let composing = false;
          function send() {
            fetch("/q", {
              method: "POST",
              headers: {"Content-Type": "application/x-www-form-urlencoded"},
              body: "t=" + t + "&q=" + encodeURIComponent(q.value)
            }).then(function (r) {
              st.textContent = r.ok ? "已同步到电视" : "链接已失效，请重新扫描电视上的二维码";
            }).catch(function () { st.textContent = "连不上电视，确认手机和电视在同一个 Wi-Fi"; });
          }
          function later() { clearTimeout(timer); timer = setTimeout(send, 250); }
          q.addEventListener("compositionstart", function () { composing = true; });
          q.addEventListener("compositionend", function () { composing = false; later(); });
          q.addEventListener("input", function () { if (!composing) later(); });
          document.getElementById("f").addEventListener("submit", function (e) { e.preventDefault(); send(); q.blur(); });
        </script>
        """.trimIndent(),
    )

    companion object {
        private const val PREFERRED_PORT = 8766
        private const val MAX_QUERY = 100
    }
}
