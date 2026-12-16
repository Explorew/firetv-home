package io.github.explorew.firetvhome.setup

import io.github.explorew.firetvhome.core.FormCodec
import io.github.explorew.firetvhome.data.Diagnostics
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * A tiny LAN-only web page so the Emby login can be typed on a phone instead of
 * with the remote. It runs only while the QR screen is open, answers only
 * requests carrying the one-time token from the QR code, and handles one
 * request at a time.
 */
class PhoneSetupServer(
    /** Called on a background thread; returns an error message, or null on success. */
    private val onSubmit: (server: String, username: String, password: String) -> String?,
) {
    val token: String = SecureRandom().let { rnd ->
        val alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
        (1..12).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("")
    }

    private var socket: ServerSocket? = null
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "phone-setup").apply { isDaemon = true } }

    @Volatile
    private var running = false

    /** Starts listening and returns the port. */
    @Throws(IOException::class)
    fun start(): Int {
        val server = try {
            ServerSocket(PREFERRED_PORT)
        } catch (e: IOException) {
            ServerSocket(0)
        }
        socket = server
        running = true
        worker.execute {
            while (running) {
                val client = try {
                    server.accept()
                } catch (e: IOException) {
                    break
                }
                try {
                    client.use { handle(it) }
                } catch (e: Exception) {
                    Diagnostics.log("扫码登录页出错：${e.message}")
                }
            }
        }
        return server.localPort
    }

    fun stop() {
        running = false
        runCatching { socket?.close() }
        worker.shutdownNow()
        runCatching { worker.awaitTermination(1, TimeUnit.SECONDS) }
    }

    private fun handle(client: Socket) {
        client.soTimeout = 15_000
        val input = BufferedInputStream(client.getInputStream())
        val out = client.getOutputStream()
        val requestLine = readLine(input) ?: return
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val idx = line.indexOf(':')
            if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
        }
        val parts = requestLine.split(' ')
        val method = parts.getOrNull(0).orEmpty()
        val target = parts.getOrNull(1).orEmpty()
        val path = target.substringBefore('?')

        when {
            method == "GET" && path == "/" -> {
                val query = FormCodec.parse(target.substringAfter('?', ""))
                if (query["t"] == token) respond(out, 200, formPage()) else respond(out, 403, expiredPage())
            }
            method == "POST" && path == "/submit" -> {
                val length = headers["content-length"]?.toIntOrNull()?.coerceIn(0, MAX_BODY) ?: 0
                val form = FormCodec.parse(String(readBytes(input, length), Charsets.UTF_8))
                if (form["t"] != token) {
                    respond(out, 403, expiredPage())
                    return
                }
                val server = form["server"].orEmpty()
                val user = form["user"].orEmpty()
                val error = onSubmit(server, user, form["pw"].orEmpty())
                if (error == null) respond(out, 200, donePage()) else respond(out, 200, formPage(error, server, user))
            }
            else -> respond(out, 404, page("找不到页面", "<p>请重新扫描电视上的二维码。</p>"))
        }
    }

    // ---- HTML ---------------------------------------------------------------------

    internal fun formPage(error: String? = null, server: String = "", user: String = ""): String {
        val esc = FormCodec::escapeHtml
        val errorHtml = error?.let { "<div class=\"err\">${esc(it)}</div>" }.orEmpty()
        return page(
            "登录 Emby",
            """
            <p class="sub">填好后点"登录"，电视会自动刷新。</p>
            $errorHtml
            <form method="post" action="/submit" accept-charset="utf-8">
              <input type="hidden" name="t" value="$token">
              <label>服务器地址</label>
              <input name="server" value="${esc(server)}" placeholder="https://emby.example.com" inputmode="url"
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

    internal fun donePage() = page("登录成功", "<p class=\"ok\">✓ 已登录，看电视吧。</p><p class=\"sub\">可以关掉这个页面了。</p>")

    private fun expiredPage() = page("链接已失效", "<p>请重新扫描电视上的二维码。</p>")

    private fun page(title: String, body: String) = """
        <!DOCTYPE html>
        <html lang="zh-CN"><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <title>FireTV Home · $title</title>
        <style>
          :root{color-scheme:dark}
          body{margin:0;font:16px/1.5 -apple-system,system-ui,"PingFang SC","Noto Sans CJK SC",sans-serif;
               background:#0b0d12;color:#e8eaef;display:flex;justify-content:center}
          main{width:100%;max-width:440px;padding:32px 22px}
          h1{font-size:24px;margin:0 0 6px}
          .sub,.hint{color:#9aa0aa;font-size:14px}
          .hint{margin-top:22px}
          label{display:block;margin:16px 0 6px;font-size:14px;color:#c4c8d0}
          input{box-sizing:border-box;width:100%;padding:13px 14px;border-radius:10px;border:1px solid #2a2f3a;
                background:#151922;color:#fff;font-size:16px}
          input:focus{outline:none;border-color:#7cc4ff}
          button{margin-top:24px;width:100%;padding:14px;border:0;border-radius:10px;background:#7cc4ff;
                 color:#08111c;font-size:17px;font-weight:600}
          .err{margin-top:14px;padding:12px 14px;border-radius:10px;background:#3a1418;color:#ffb4b4}
          .ok{font-size:20px;color:#8ee6a8}
        </style></head>
        <body><main><h1>$title</h1>$body</main></body></html>
    """.trimIndent()

    // ---- HTTP plumbing ------------------------------------------------------------------

    private fun respond(out: OutputStream, status: Int, html: String) {
        val bytes = html.toByteArray(Charsets.UTF_8)
        val reason = when (status) {
            200 -> "OK"
            403 -> "Forbidden"
            else -> "Not Found"
        }
        val head = "HTTP/1.1 $status $reason\r\n" +
            "Content-Type: text/html; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Referrer-Policy: no-referrer\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        out.write(bytes)
        out.flush()
    }

    private fun readLine(input: InputStream): String? {
        val buffer = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (buffer.size() == 0) null else buffer.toString("ISO-8859-1")
            if (b == '\n'.code) break
            if (b != '\r'.code) buffer.write(b)
            if (buffer.size() > MAX_LINE) return null
        }
        return buffer.toString("ISO-8859-1")
    }

    private fun readBytes(input: InputStream, length: Int): ByteArray {
        val data = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(data, read, length - read)
            if (n < 0) break
            read += n
        }
        return if (read == length) data else data.copyOf(read)
    }

    companion object {
        private const val PREFERRED_PORT = 8765
        private const val MAX_BODY = 16 * 1024
        private const val MAX_LINE = 8 * 1024

        /** The TV's address on the home network, e.g. 192.168.1.23. */
        fun localIpAddress(): String? = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { it.isSiteLocalAddress }
                ?.hostAddress
        } catch (e: Exception) {
            null
        }
    }
}
