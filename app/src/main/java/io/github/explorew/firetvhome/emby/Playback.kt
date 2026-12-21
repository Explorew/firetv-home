package io.github.explorew.firetvhome.emby

import java.util.Locale
import kotlinx.serialization.json.*
import okhttp3.Response
import java.util.UUID

internal class CheckFailure(val why: String) : Exception()
internal fun JsonObject.s(k: String) = (get(k) as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject.n(k: String) = s(k).toLongOrNull() ?: 0L
internal fun JsonObject.listed(k: String) = (get(k) as? JsonArray)?.map { it.jsonObject }.orEmpty()
private fun String.safeId() = takeIf { matches(Regex("[a-zA-Z0-9_-]{1,128}")) } ?: throw CheckFailure("bad-id")
private fun String.label() = lowercase().takeIf { it.matches(Regex("[a-z0-9_-]{1,16}")) } ?: "unknown"

internal class Version(data: JsonObject) {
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
    val audio = streams.filter { it.s("Type") == "Audio" }
    val subs = streams.filter { it.s("Type") == "Subtitle" }
    val textSubs = subs.filter { sub ->
        val index = sub.s("Index").toIntOrNull()
        index != null && index >= 0 && sub.s("IsExternal") == "true" &&
            sub.s("Codec").lowercase() in listOf("subrip", "srt") &&
            subs.count { it.s("Index").toIntOrNull() == index } == 1
    }
    val chinese = textSubs.firstOrNull {
        it.s("Language").lowercase().replace('_', '-').substringBefore('-') in setOf("zh", "zho", "chi", "chs", "cht")
    }
    val width = video.n("Width")
    val height = video.n("Height")
    val codec = video.trackCodec
    val dimensions = if (width > 0 && height > 0) "${width}×$height" else "分辨率未知"
    val format = when {
        video.s("ExtendedVideoType") == "DolbyVision" || video.s("ExtendedVideoSubType").startsWith("Dovi") -> "Dolby Vision"
        video.s("ExtendedVideoType") == "Hdr10Plus" -> "HDR10+"
        video.s("ExtendedVideoType") == "Hdr10" -> "HDR10"
        video.s("ExtendedVideoType") == "HyperLogGamma" || video.s("ColorTransfer") == "arib-std-b67" -> "HLG"
        video.s("ColorTransfer") == "smpte2084" -> "HDR PQ"
        video.s("VideoRange") == "HDR" -> "HDR"
        video.s("VideoRange") == "SDR" || video.s("ColorTransfer") == "bt709" -> "SDR"
        else -> ""
    }
    val label = listOf(dimensions, format, codec).filter { it.isNotEmpty() }.joinToString(" · ")
    private fun decimal(n: Double) = String.format(Locale.ROOT, "%.2f", n)
    val detail = listOfNotNull(
        if (bytes > 0) "${decimal(bytes / 1e9)} GB" else null,
        if (rate > 0) "${decimal(rate / 1e6)} Mbps" else if (average > 0) "约 ${decimal(average / 1e6)} Mbps" else null,
        container.uppercase(),
    ).joinToString("  ·  ")
    val sound = audio.map { a ->
        a.s("Codec").label().uppercase() + a.n("Channels").takeIf { it > 0 }?.let { " ${it}ch" }.orEmpty()
    }.distinct().joinToString(" / ").ifEmpty { "音轨未知" }
    val subCount = subs.size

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

internal class Playable(
    val owner: String, val host: String, val id: String, val versions: List<Version>, val resumeMs: Int,
    val metadata: EmbyItem? = null,
)

internal enum class VideoPlayer(val label: String, val packageName: String) {
    KODI("Kodi", "org.xbmc.kodi"),
    VIMU("ViMu", "net.gtvbox.videoplayer"),
    JUST("Just Player", "com.brouken.player"),
}

internal class PlayRequest(val player: VideoPlayer, val startMs: Int = 0, val subtitleIndex: Int? = null) {
    init {
        require(startMs >= 0)
        require(subtitleIndex == null || subtitleIndex >= 0)
        require(player != VideoPlayer.KODI || (startMs == 0 && subtitleIndex == null))
    }
}

// A different cut may be shorter than the current Emby bookmark.
internal fun canResume(startMs: Int, durationTicks: Long): Boolean =
    startMs > 0 && (durationTicks <= 0 || startMs * 10_000L < durationTicks)

private class Entry(val v: Version, val session: String)

internal class Playback(
    private val user: () -> String,
    private val server: () -> String,
    private val fetch: (String, Map<String, String>, String?) -> Response,
) {
    private fun read(path: String, query: Map<String, String>): JsonObject =
        fetch(path, query, null).use { response ->
            if (!response.isSuccessful) throw CheckFailure("metadata-http=${response.code}")
            Json.parseToJsonElement(response.body!!.string()).jsonObject
        }
    fun inspect(id: String): Playable {
        val host = server()
        val owner = user().safeId()
        val data = read("Users/$owner/Items/${id.safeId()}", mapOf("Fields" to "MediaSources,MediaStreams,Overview,Genres,ProviderIds",
            "EnableUserData" to "true"))
        if (data.s("Id") != id || data.s("Type") !in listOf("Movie", "Episode")) throw CheckFailure("invalid")
        val versions = data.listed("MediaSources").map(::Version)
        val ms = ((data["UserData"] as? JsonObject)?.n("PlaybackPositionTicks") ?: 0L) / 10_000
        val eligible = versions.filter { v ->
            v.container in setOf("mkv", "mp4", "m4v") && v.key.isNotBlank() && versions.count { it.key == v.key } == 1
        }
        if (eligible.isEmpty()) throw CheckFailure("no-versions")
        val metadata = runCatching { EmbyClient.json.decodeFromJsonElement<EmbyItem>(data) }.getOrNull()
        return Playable(owner, host, id, eligible, ms.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(), metadata)
    }

    /** Single, bounded developer request for the visible chart. No titles, URLs or identifiers. */
    fun formats(ids: List<String>): String {
        require(ids.size in 1..40)
        val data = read("Users/${user().safeId()}/Items", mapOf(
            "Ids" to ids.joinToString(",") { it.safeId() }, "Fields" to "MediaSources,MediaStreams",
            "EnableUserData" to "false", "EnableImages" to "false",
        ))
        val rows = data.listed("Items").associateBy { it.s("Id") }
        return ids.mapIndexedNotNull { index, id ->
            val labels = rows[id]?.listed("MediaSources")?.map(::Version)?.mapIndexedNotNull { n, v ->
                if (v.format.isEmpty() || v.format == "SDR") null else "$n ${v.label} ${v.sound.take(50)}"
            }.orEmpty()
            if (labels.isEmpty()) null else "$index " + labels.joinToString(" | ")
        }.joinToString("\n").ifEmpty { "checked=${rows.size} no-hdr-tags" }
    }

    private fun refresh(it: Playable, v: Version): Entry {
        val data = read("Items/${it.id}/PlaybackInfo", mapOf("UserId" to it.owner))
        if (data.s("ErrorCode").isNotEmpty()) throw CheckFailure("not-playable")
        val current = matchVersion(v.key, data.listed("MediaSources").map(::Version))
        if (!current.direct) throw CheckFailure("no-direct-source")
        if (v.bytes > 0 && current.bytes > 0 && v.bytes != current.bytes) throw CheckFailure("version-changed")
        val session = data.s("PlaySessionId").ifBlank { UUID.randomUUID().toString().replace("-", "") }.safeId()
        return Entry(current, session)
    }

    private fun subtitle(it: Playable, v: Version, index: Int): ByteArray {
        val path = "Videos/${it.id}/${v.key.safeId()}/Subtitles/$index/Stream.srt"
        return fetch(path, emptyMap(), null).use { r ->
            if (!r.isSuccessful) throw CheckFailure("subtitle-http=${r.code}")
            val b = r.peekBody(2_097_152).bytes()
            if (b.size >= 2_097_152 || !String(b, Charsets.UTF_8).contains("-->")) throw CheckFailure("invalid-srt")
            b
        }
    }

    /** Run on IO. Opening the local socket is deferred until the user is still in the foreground. */
    fun prepare(it: Playable, choice: Version, subtitleIndex: Int?): () -> PlayerStream {
        fun sameAccount() = user() == it.owner && server() == it.host
        if (!sameAccount()) throw CheckFailure("account-changed")
        val key = choice.key.safeId()
        val original = matchVersion(key, it.versions)
        val entry = refresh(it, choice)
        if (subtitleIndex != null) validateSubtitle(original, entry.v, subtitleIndex)
        val path = "Videos/${it.id}/stream.${choice.container}"
        val params = mapOf("Static" to "true", "MediaSourceId" to key, "PlaySessionId" to entry.session)
        fun stream(span: String): Response {
            if (!sameAccount()) throw CheckFailure("account-changed")
            return fetch(path, params, span)
        }
        val expect = choice.bytes.takeIf { n -> n > 0 } ?: entry.v.bytes
        val length = stream("bytes=0-1023").use { r ->
            val count = validateRange(r.code, r.header("Content-Range"), expect, 0)
            val b = r.peekBody(1024).bytes()
            val ok = b.size == 1024 && when (choice.container) {
                "mkv" -> b.take(4) == listOf<Byte>(26,69,-33,-93)
                "mp4","m4v" -> String(b, 4, 4, Charsets.US_ASCII) == "ftyp"
                else -> false
            }
            if (!ok) throw CheckFailure("unknown-container")
            count
        }
        if (!sameAccount()) throw CheckFailure("account-changed")
        val sub = subtitleIndex?.let { index -> subtitle(it, choice, index) }
        if (!sameAccount()) throw CheckFailure("account-changed")
        return { PlayerStream(choice.container, length, sub, ::stream) }
    }
}
