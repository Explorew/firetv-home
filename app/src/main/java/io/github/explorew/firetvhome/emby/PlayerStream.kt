package io.github.explorew.firetvhome.emby

import kotlinx.coroutines.*
import okhttp3.Response
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** On-device, time-limited handoff for one fixed version. Only the launcher talks to Emby.
 * Never accept destinations, credentials or arbitrary headers from a player. No disk cache. */
internal class PlayerStream(
    extension: String,
    private val size: Long,
    private val subtitles: ByteArray?,
    private val read: (String) -> Response,
) {
    private val socket = ServerSocket(0, 4, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val route = "/${UUID.randomUUID()}"
    private val local = "http://127.0.0.1:${socket.localPort}"
    private val video = "$route/file.$extension"
    val address = local + video
    val sub = if (subtitles != null) "$local$route/selected.srt" else null
    private val clients = ConcurrentHashMap.newKeySet<Socket>()
    private val sent = AtomicLong()
    private val opens = AtomicInteger()
    private val seeks = AtomicInteger()
    private val subs = AtomicInteger()
    @Volatile private var failure = "none"

    init {
        // Bound even an abandoned player that never reports an Activity result.
        scope.launch { delay(8 * 60 * 60 * 1000L); close() }
        scope.launch {
            while (isActive && !socket.isClosed) {
                val c = runCatching { socket.accept() }.getOrNull() ?: break
                if (clients.size >= 4 || socket.isClosed) { c.close(); continue }
                clients.add(c)
                if (socket.isClosed) { c.close(); break }
                launch {
                    try { c.use(::serve) }
                    catch (e: CheckFailure) { failure = e.why }
                    catch (_: java.net.SocketException) { /* player closed or sought */ }
                    catch (e: Exception) { failure = e.javaClass.simpleName }
                    finally { clients.remove(c) }
                }
            }
        }
    }

    fun close() {
        runCatching { socket.close() }
        clients.forEach { c -> runCatching { c.close() } }
        scope.cancel()
    }

    fun stats() = "open=${!socket.isClosed} reads=${opens.get()} seeks=${seeks.get()} " +
        "bytes=${sent.get()} srt=${subs.get()} failure=$failure"

    private fun serve(c: Socket) {
        c.soTimeout = 4000
        val input = c.getInputStream().buffered()
        val raw = StringBuilder()
        while (raw.length < 8192 && !raw.endsWith("\r\n\r\n")) {
            val b = input.read()
            if (b < 0) return
            raw.append(b.toChar())
        }
        if (!raw.endsWith("\r\n\r\n")) return
        val lines = raw.toString().split("\r\n")
        val fields = lines.first().split(' ')
        if (fields.size != 3 || fields[0] !in listOf("GET", "HEAD")) return
        val head = fields[0] == "HEAD"
        val out = c.getOutputStream()
        fun header(type: String, length: Long, extra: String = "") {
            val status = if (extra.isEmpty()) "200 OK" else "206 Partial Content"
            out.write(("HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: $length\r\n" +
                "Accept-Ranges: bytes\r\nConnection: close\r\n$extra\r\n").toByteArray())
        }
        if (fields[1] == "$route/selected.srt" && subtitles != null) {
            header("application/x-subrip", subtitles.size.toLong())
            if (!head) { out.write(subtitles); subs.incrementAndGet() }
            return
        }
        if (fields[1] != video) return
        val range = lines.firstOrNull { it.startsWith("Range:", true) }?.substringAfter(":")?.trim()
        val match = range?.let { Regex("bytes=([0-9]+)-([0-9]*)").matchEntire(it) ?: return }
        val start = match?.groupValues?.get(1)?.toLong() ?: 0L
        val end = (match?.groupValues?.get(2)?.toLongOrNull() ?: size - 1).coerceAtMost(size - 1)
        if (start !in 0..end) return
        val count = end - start + 1
        val responseRange = if (range == null) "" else "Content-Range: bytes $start-$end/$size\r\n"
        val mime = if (video.endsWith(".mkv")) "video/x-matroska" else "video/mp4"
        if (head) { header(mime, count, responseRange); return }
        read("bytes=$start-$end").use { response ->
            validateRange(response.code, response.header("Content-Range"), size, start)
            if (response.header("Content-Range") != "bytes $start-$end/$size") throw CheckFailure("mismatched-end")
            opens.incrementAndGet()
            if (start > 0) seeks.incrementAndGet()
            header(mime, count, responseRange)
            val data = response.body!!.byteStream()
            val buffer = ByteArray(65536)
            var left = count
            while (!socket.isClosed && left > 0) {
                val n = data.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                if (n <= 0) break
                out.write(buffer, 0, n)
                left -= n
                sent.addAndGet(n.toLong())
            }
        }
    }
}
