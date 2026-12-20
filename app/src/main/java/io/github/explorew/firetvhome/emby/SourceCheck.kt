package io.github.explorew.firetvhome.emby

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.Response
import java.util.UUID

internal class CheckFailure(val why: String) : Exception()
internal fun JsonObject.s(k: String) = (get(k) as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject.n(k: String) = s(k).toLongOrNull() ?: 0L
internal fun JsonObject.listed(k: String) = (get(k) as? JsonArray)?.map { it.jsonObject }.orEmpty()
private fun String.safeId() = takeIf { matches(Regex("[a-zA-Z0-9_-]{1,128}")) } ?: throw CheckFailure("bad-id")
private fun String.label() = lowercase().takeIf { it.matches(Regex("[a-z0-9_-]{1,16}")) } ?: "unknown"

internal class Version(val data: JsonObject) {
    val key = data.s("Id")
    val bytes = data.n("Size")
    val duration = data.n("RunTimeTicks")
    val rate = data.n("Bitrate")
    val average = if (duration > 0 && bytes > 0) (bytes * 80_000_000.0 / duration).toLong() else 0L
    val container = data.s("Container").substringBefore(',').label()
    val mime = when (container) {
        "mkv" -> "video/x-matroska"
        "mp4", "m4v" -> "video/mp4"
        else -> "video/*"
    }
    val direct = data.s("SupportsDirectStream") == "true" || data.s("SupportsDirectPlay") == "true"
    private val streams = data.listed("MediaStreams")
    private val video = streams.firstOrNull { it.s("Type") == "Video" } ?: JsonObject(emptyMap())
    private val audio = streams.filter { it.s("Type") == "Audio" }
    private val subs = streams.filter { it.s("Type") == "Subtitle" }
    val textSubs = subs.filter { it.s("IsTextSubtitleStream") == "true" && it.s("Index").toIntOrNull() != null }
    fun info(): String {
        val tags = subs.take(12).joinToString(",") {
            it.s("Language").label() + "-" + it.s("Codec").label() + if (it.s("IsExternal") == "true") "-out" else "-in"
        }
        return "${video.n("Width")}x${video.n("Height")} ${video.s("Codec").label()} $container " +
            "size=$bytes bitrate=$rate avg=$average videoRate=${video.n("BitRate")} " +
            "audio=${audio.size} subtitles=${subs.size} text=${textSubs.size} [$tags] direct=$direct"
    }
}

internal fun matchVersion(key: String, sources: List<Version>): Version =
    sources.singleOrNull { key.isNotBlank() && it.key == key } ?: throw CheckFailure("source-changed")

internal fun validateRange(status: Int, span: String?, expect: Long, start: Long): Long {
    if (status != 206) throw CheckFailure("range-http=$status")
    val groups = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)").matchEntire(span.orEmpty())?.groupValues
        ?: throw CheckFailure("missing-span")
    val size = groups[3].toLong()
    if (groups[1].toLong() != start || groups[2].toLong() !in start until size) throw CheckFailure("wrong-span")
    if (expect > 0 && size != expect) throw CheckFailure("wrong-size")
    return size
}

private class Item(val owner: String, val id: String, val versions: List<Version>, val resumeMs: Long)
private class Entry(val v: Version, val session: String)
internal typealias LaunchCheck = (String, String, String?, Int) -> Unit

/** Only in the disposable branch. No media URLs, titles, authentication or identifiers in reports. */
internal class SourceCheck(
    val user: () -> String,
    val fetch: (String, Map<String, String>, String?) -> Response,
) {
    private var item: Item? = null
    private var verified = mutableMapOf<String, Long>()
    @Volatile private var status = "idle"
    @Volatile private var server: ShortStream? = null
    @Volatile private var result = "none"

    fun returned(ok: Boolean, position: Int) {
        result = if (ok) "ok-ms=$position" else "cancelled"
    }

    @Synchronized fun run(args: List<String>, launch: LaunchCheck): String {
        if (args.firstOrNull() == "result" || args.isEmpty()) return "$status return=$result " + (server?.stats() ?: "")
        if (status == "pending") return "pending"
        status = "pending"
        CoroutineScope(Dispatchers.IO).launch {
            status = try { doCheck(args, launch) }
            catch (e: CheckFailure) { e.why }
            catch (e: Exception) { "error=" + e.javaClass.simpleName }
        }
        return status
    }

    private fun read(path: String, query: Map<String, String>): JsonObject =
        fetch(path, query, null).use { response ->
            if (!response.isSuccessful) throw CheckFailure("metadata-http=${response.code}")
            Json.parseToJsonElement(response.body!!.string()).jsonObject
        }
    private fun inspect(id: String): String {
        item = null
        verified.clear()
        val owner = user().safeId()
        val data = read("Users/$owner/Items/${id.safeId()}", mapOf("Fields" to "MediaSources,MediaStreams",
            "EnableUserData" to "true"))
        if (data.s("Id") != id || data.s("Type") !in listOf("Movie", "Episode")) throw CheckFailure("invalid")
        val versions = data.listed("MediaSources").map(::Version)
        val ms = ((data["UserData"] as? JsonObject)?.n("PlaybackPositionTicks") ?: 0L) / 10_000
        item = Item(owner, id, versions, ms)
        return "versions=${versions.size} distinct=${versions.distinctBy { it.key }.size} resume=${ms > 0} " +
            versions.take(6).mapIndexed { i, v -> "v$i ${v.info()}" }.joinToString(" | ")
    }

    private fun refresh(it: Item, v: Version): Entry {
        val data = read("Items/${it.id}/PlaybackInfo", mapOf("UserId" to it.owner))
        if (data.s("ErrorCode").isNotEmpty()) throw CheckFailure("not-playable")
        val current = matchVersion(v.key, data.listed("MediaSources").map(::Version))
        if (!current.direct) throw CheckFailure("no-direct-source")
        if (v.bytes > 0 && current.bytes > 0 && v.bytes != current.bytes) throw CheckFailure("version-changed")
        val session = data.s("PlaySessionId").ifBlank { UUID.randomUUID().toString().replace("-", "") }.safeId()
        return Entry(current, session)
    }

    private fun subtitle(it: Item, v: Version): ByteArray {
        val list = v.textSubs
        val track = list.firstOrNull { it.s("Language").lowercase() in setOf("zh","zho","chi","chs","cht") }
            ?: list.firstOrNull() ?: throw CheckFailure("no-text")
        val path = "Videos/${it.id}/${v.key.safeId()}/Subtitles/${track.n("Index")}/Stream.srt"
        return fetch(path, emptyMap(), null).use { r ->
            if (!r.isSuccessful) throw CheckFailure("subtitle-http=${r.code}")
            val b = r.peekBody(2_097_152).bytes()
            if (b.size >= 2_097_152 || !String(b, Charsets.UTF_8).contains("-->")) throw CheckFailure("invalid-srt")
            b
        }
    }

    private suspend fun doCheck(args: List<String>, launch: LaunchCheck): String {
        val cmd = args[0]
        server?.close()
        server = null
        if (cmd == "clear") { item = null; verified.clear(); return "cleared" }
        if (cmd == "inspect") return inspect(args[1])
        val it = item?.takeIf { candidate -> candidate.owner == user() } ?: throw CheckFailure("inspect-first")
        val index = args[1].toInt()
        val choice = it.versions[index]
        val key = choice.key.safeId()
        matchVersion(key, it.versions)
        if (cmd == "subtitle") return "v$index srt=${subtitle(it, choice).size} bytes"
        if (cmd !in listOf("range", "start")) throw CheckFailure("unknown")
        val entry = refresh(it, choice)
        val path = "Videos/${it.id}/stream.${choice.container}"
        val params = mapOf("Static" to "true", "MediaSourceId" to key, "PlaySessionId" to entry.session)
        fun stream(span: String): Response {
            if (user() != it.owner) throw CheckFailure("account-changed")
            return fetch(path, params, span)
        }
        if (cmd == "range") {
            verified.remove(key)
            val expect = choice.bytes.takeIf { n -> n > 0 } ?: entry.v.bytes
            val total = stream("bytes=0-1023").use { r ->
                val count = validateRange(r.code, r.header("Content-Range"), expect, 0)
                val b = r.peekBody(1024).bytes()
                val ok = b.size == 1024 && when (choice.container) {
                    "mkv","webm" -> b.take(4) == listOf<Byte>(26,69,-33,-93)
                    "mp4","m4v" -> String(b, 4, 4, Charsets.US_ASCII) == "ftyp"
                    else -> false
                }
                if (!ok) throw CheckFailure("unknown-container")
                count
            }
            verified[key] = total
            return "v$index matched-id=true bytes=$total size-known=${expect > 0} header=${choice.container} 206"
        }
        val length = verified[key] ?: throw CheckFailure("range-first")
        if (it.resumeMs != 0L) throw CheckFailure("existing-progress")
        val start = args[2].toInt().also { ms -> require(ms in 0..30000) }
        val sub = if (args.getOrNull(3) == "srt") subtitle(it, choice) else null
        val live = ShortStream(choice.container, length, sub, ::stream)
        server = live
        result = "waiting"
        try {
            withContext(Dispatchers.Main) { launch(live.address, choice.mime, live.sub, start) }
        } catch (e: Exception) { live.close(); throw e }
        return "v$index start=$start"
    }
}
