package io.github.explorew.firetvhome.emby

import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal class TrialError(val reason: String) : Exception()

/** Temporary on-TV diagnostic for the signed test build. One operation per explicit ADB request.
 * No stored IDs, no raw response or metadata output, no background polling. */
internal class PlayerTrial(
    private val user: () -> String,
    private val localDevice: () -> String,
    private val request: (String, Map<String, String>, String?) -> String,
) {
    private class Target(val owner: String, val session: String, val device: String, val time: Long)
    private class Film(val owner: String, val id: String, val sources: List<JsonObject>, val ticks: Long)
    private var target: Target? = null
    private var film: Film? = null
    @Volatile private var report = "idle"

    @Synchronized fun run(args: List<String>): String {
        if (args.isEmpty() || args.first() == "result" || report == "pending") return report
        report = "pending"
        CoroutineScope(Dispatchers.IO).launch {
            report = try { execute(args) }
            catch (e: TrialError) { e.reason }
            catch (e: Exception) { "failed " + e.javaClass.simpleName }
        }
        return "pending"
    }

    private fun JsonObject.s(k: String) = (get(k) as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.o(k: String) = (get(k) as? JsonObject) ?: JsonObject(emptyMap())
    private fun JsonObject.a(k: String) = (get(k) as? JsonArray) ?: JsonArray(emptyList())
    private fun JsonObject.has(k: String, name: String) =
        a(k).any { it.jsonPrimitive.content.equals(name, true) }
    private fun String.safe(): String =
        takeIf { matches(Regex("[A-Za-z0-9_-]{1,128}")) } ?: throw TrialError("bad-id")
    private fun get(path: String, params: Map<String, String> = emptyMap()) =
        Json.parseToJsonElement(request(path, params, null))

    private fun sessions(owner: String): List<JsonObject> =
        get("Sessions", mapOf("ControllableByUserId" to owner)).jsonArray.map { it.jsonObject }.filter {
            it.s("UserId") == owner && it.s("DeviceId").isNotEmpty() &&
                it.s("DeviceId") != localDevice() && it.s("Id").isNotEmpty()
        }

    private fun inspect(owner: String, which: String): String {
        film = null
        val id = if (which == "resume") {
            val items = get("Users/$owner/Items/Resume", mapOf("MediaTypes" to "Video", "Limit" to "12",
                "Fields" to "RunTimeTicks", "EnableUserData" to "true")).jsonObject.a("Items")
            items.map { it.jsonObject }.firstOrNull {
                val start = it.o("UserData").s("PlaybackPositionTicks").toLongOrNull() ?: 0
                val duration = it.s("RunTimeTicks").toLongOrNull() ?: 0
                start > 600_000_000L && duration - start > 6_000_000_000L && start < duration * .75
            }?.s("Id")?.safe() ?: throw TrialError("no-safe-resume")
        } else which.safe()
        val item = get("Users/$owner/Items/$id", mapOf("Fields" to "MediaSources,MediaStreams",
            "EnableUserData" to "true")).jsonObject
        if (item.s("Id") != id || item.s("Type") !in listOf("Movie", "Episode")) throw TrialError("invalid-item")
        val versions = item.a("MediaSources").map { it.jsonObject }.filter { it.s("Id").isNotEmpty() }
        val pos = item.o("UserData").s("PlaybackPositionTicks").toLongOrNull() ?: 0
        if (which == "resume" && pos <= 0) throw TrialError("missing-progress")
        if (pos < 0 || (pos > 0 && pos >= (item.s("RunTimeTicks").toLongOrNull() ?: 0) * .80)) {
            throw TrialError("near-end")
        }
        film = Film(owner, id, versions, pos)
        val info = versions.map { version ->
            val streams = version.a("MediaStreams").map { it.jsonObject }
            val height = streams.find { it.s("Type") == "Video" }?.s("Height")?.toIntOrNull() ?: 0
            val audio = streams.count { it.s("Type") == "Audio" }
            val sub = streams.count { it.s("Type") == "Subtitle" }
            "${height}p/${audio}a/${sub}s"
        }
        return "versions=${versions.size} distinct=${versions.distinctBy { it.s("Id") }.size} " +
            "resume=${pos > 0} tracks=${info.take(6)}"
    }

    internal fun execute(args: List<String>): String {
        val owner = user().safe()
        val cmd = args.first()
        if (cmd == "inspect") return inspect(owner, args[1])
        if (cmd == "clear") { film = null; target = null; return "cleared" }
        if (cmd !in listOf("scan", "bind", "read", "play")) throw TrialError("unknown")
        if (cmd == "bind") target = null
        val rows = sessions(owner)
        if (cmd == "scan") {
            return "otherOwnSessions=${rows.size} remote=${rows.count { it.s("SupportsRemoteControl") == "true" }} " +
                "video=${rows.count { it.has("PlayableMediaTypes", "Video") }} " +
                "selectable=${rows.count { it.has("SupportedCommands", "PlayMediaSource") }} " +
                "playing=${rows.count { it.o("NowPlayingItem").isNotEmpty() }}"
        }
        val sample = film?.takeIf { it.owner == owner } ?: throw TrialError("inspect-first")
        // Bind only during a short, independently observed local playback of the calibration item.
        if (cmd == "bind") {
            val match = rows.singleOrNull {
                it.o("NowPlayingItem").s("Id") == sample.id &&
                    it.o("PlayState").s("PositionTicks").toLongOrNull()?.let { p ->
                        p - sample.ticks in -100_000_000L..900_000_000L
                    } == true
            } ?: throw TrialError("no-unique-playback")
            if (match.s("SupportsRemoteControl") != "true" || !match.has("PlayableMediaTypes", "Video"))
                throw TrialError("not-controllable")
            target = Target(owner, match.s("Id").safe(), match.s("DeviceId"), System.nanoTime())
        }
        val t = target?.takeIf { it.owner == owner && System.nanoTime() - it.time in 0..600_000_000_000L }
            ?: throw TrialError("not-bound")
        val dst = rows.singleOrNull { it.s("DeviceId") == t.device && it.s("Id") == t.session }
            ?: throw TrialError("target-lost")
        val now = dst.o("NowPlayingItem")
        val state = dst.o("PlayState")
        if (cmd != "play") {
            val version = sample.sources.indexOfFirst { it.s("Id") == state.s("MediaSourceId") }
            val delta = state.s("PositionTicks").toLongOrNull()?.let { (it - sample.ticks) / 10_000_000L }
            return "bound selectable=${dst.has("SupportedCommands", "PlayMediaSource")} " +
                "active=${now.isNotEmpty()} same=${now.s("Id") == sample.id} version=$version " +
                "offsetSeconds=$delta paused=${state.s("IsPaused") == "true"} " +
                "direct=${state.s("PlayMethod") == "DirectPlay"}"
        }
        if (now.isNotEmpty() || dst.s("SupportsRemoteControl") != "true" ||
            !dst.has("PlayableMediaTypes", "Video") || user() != owner) throw TrialError("not-idle-or-allowed")
        val index = args[1].toInt()
        val source = if (index == -1) null else sample.sources.getOrNull(index)?.s("Id")?.safe()
            ?: throw TrialError("missing-source")
        val query = buildMap {
            put("ItemIds", sample.id)
            put("PlayCommand", "PlayNow")
            put("StartPositionTicks", sample.ticks.toString())
            if (source != null) put("MediaSourceId", source)
        }
        val body = buildJsonObject {
            if (source != null) put("MediaSourceId", source)
            put("StartPositionTicks", sample.ticks)
            put("PlayCommand", "PlayNow")
        }
        request("Sessions/${t.session}/Playing", query, body.toString())
        return "sent version=$index resume=${sample.ticks > 0}"
    }
}
