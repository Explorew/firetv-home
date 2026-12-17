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

class LanRequest(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val form: Map<String, String>,
)

class LanResponse(val status: Int, val body: String, val contentType: String = "text/html; charset=utf-8")

/**
 * A tiny LAN-only HTTP server used for phone-assisted input (login, search). It runs
 * only while its screen is open, rejects any request without the one-time token that
 * the QR code carries, and serves one request at a time.
 */
class LanServer(
    private val name: String,
    private val preferredPort: Int,
    private val handler: (LanRequest) -> LanResponse,
) {
    val token: String = SecureRandom().let { rnd ->
        val alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
        (1..12).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("")
    }

    private var socket: ServerSocket? = null
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, name).apply { isDaemon = true } }

    @Volatile
    private var running = false

    /** Starts listening and returns the port. */
    @Throws(IOException::class)
    fun start(): Int {
        val server = try {
            ServerSocket(preferredPort)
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
                    Diagnostics.log("$name 出错：${e.message}")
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

    fun isAuthorized(request: LanRequest): Boolean = request.query["t"] == token || request.form["t"] == token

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
        val form = if (method == "POST") {
            val length = headers["content-length"]?.toIntOrNull()?.coerceIn(0, MAX_BODY) ?: 0
            FormCodec.parse(String(readBytes(input, length), Charsets.UTF_8))
        } else {
            emptyMap()
        }
        val request = LanRequest(method, target.substringBefore('?'), FormCodec.parse(target.substringAfter('?', "")), form)
        respond(out, handler(request))
    }

    private fun respond(out: OutputStream, response: LanResponse) {
        val bytes = response.body.toByteArray(Charsets.UTF_8)
        val reason = when (response.status) {
            200 -> "OK"
            204 -> "No Content"
            403 -> "Forbidden"
            else -> "Not Found"
        }
        val head = "HTTP/1.1 ${response.status} $reason\r\n" +
            "Content-Type: ${response.contentType}\r\n" +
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

        /** Shared look for every phone-side page. */
        fun page(title: String, body: String) = """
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
              .big{font-size:22px;padding:16px}
            </style></head>
            <body><main><h1>$title</h1>$body</main></body></html>
        """.trimIndent()

        fun expiredPage() = page("链接已失效", "<p>请重新扫描电视上的二维码。</p>")
    }
}
