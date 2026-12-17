package io.github.explorew.firetvhome.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/** One thing someone pushed to the TV's 待看 row. */
@Serializable
data class QueueEntry(
    /** The hub message id; also what `tv.queue.remove` refers to. */
    val id: String,
    val title: String,
    val year: Int? = null,
    val imdb: String? = null,
    val tmdb: Long? = null,
    val douban: Long? = null,
    val url: String? = null,
    val note: String? = null,
    /** Token name on the hub: claude, phone, muse… */
    val from: String,
    /** When the hub received it (ISO 8601, UTC). */
    val receivedAt: String,
    /** Emby item id once matched against the library. */
    val libraryId: String? = null,
    /** Last time matching ran (ms); unmatched entries are retried after a while. */
    val matchedAt: Long = 0L,
    /** When the TV received it (ms). */
    val addedAt: Long = 0L,
)

/**
 * Pure rules for the push queue, kept apart from I/O so they can be unit-tested.
 * The hub already validates everything strictly; the TV re-checks what it acts on
 * (links in particular) instead of trusting the server.
 */
object PushQueue {
    const val MAX_ENTRIES = 60

    /** Pushes that never showed up in the library (and links) leave the row after this. */
    const val UNMATCHED_TTL_MS = 30L * 24 * 60 * 60 * 1000

    private val VIDEO_HOSTS = setOf(
        "youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be",
        "bilibili.com", "www.bilibili.com", "m.bilibili.com", "b23.tv",
    )

    data class Applied(val entries: List<QueueEntry>, val added: List<QueueEntry>)

    /** Applies hub messages in order. Unknown types are ignored; repeats are harmless. */
    fun apply(current: List<QueueEntry>, messages: List<Incoming>, now: Long = 0L): Applied {
        var entries = current
        val added = mutableListOf<QueueEntry>()
        for (m in messages) {
            when (m.type) {
                "tv.queue.add" -> {
                    if (entries.any { it.id == m.id }) continue
                    val entry = parseAdd(m)?.copy(addedAt = now) ?: continue
                    val existing = entries.firstOrNull { sameTitle(it, entry) }
                    if (existing != null) {
                        // Pushed again (maybe from another app): one card, moved to the front.
                        entries = listOf(merge(existing, entry)) + (entries - existing)
                        continue
                    }
                    entries = listOf(entry) + entries
                    added += entry
                }
                "tv.queue.remove" -> {
                    val target = (m.body["id"] as? JsonPrimitive)?.contentOrNull ?: continue
                    entries = entries.filterNot { it.id == target }
                    added.removeAll { it.id == target }
                }
            }
        }
        return Applied(entries.take(MAX_ENTRIES), added.filter { a -> entries.take(MAX_ENTRIES).any { it.id == a.id } })
    }

    /** Drops unmatched entries (not-in-library titles, video links) older than [UNMATCHED_TTL_MS]. */
    fun expire(entries: List<QueueEntry>, now: Long): List<QueueEntry> =
        entries.filter { it.libraryId != null || it.addedAt == 0L || now - it.addedAt < UNMATCHED_TTL_MS }

    data class Incoming(val id: String, val type: String, val from: String, val ts: String, val body: JsonObject)

    private fun parseAdd(m: Incoming): QueueEntry? {
        val title = m.body.string("title")?.trim()?.take(200)?.takeIf { it.isNotEmpty() } ?: return null
        val ids = runCatching { m.body["ids"]?.jsonObject }.getOrNull()
        return QueueEntry(
            id = m.id,
            title = title,
            year = (m.body["year"] as? JsonPrimitive)?.intOrNull?.takeIf { it in 1870..2100 },
            imdb = ids?.string("imdb")?.takeIf { Regex("^tt\\d{5,10}$").matches(it) },
            tmdb = (ids?.get("tmdb") as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 },
            douban = (ids?.get("douban") as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 },
            url = m.body.string("url")?.takeIf(::isAllowedLink),
            note = m.body.string("note")?.trim()?.take(500)?.takeIf { it.isNotEmpty() },
            from = m.from,
            receivedAt = m.ts,
        )
    }

    /**
     * Whether two pushes mean the same thing. Links compare by link; otherwise matching
     * IMDb/TMDB ids decide, and different ids mean different titles (remakes share names);
     * without ids, the same normalized title and a compatible year.
     */
    fun sameTitle(a: QueueEntry, b: QueueEntry): Boolean {
        if (a.url != null || b.url != null) return a.url == b.url
        if (a.imdb != null && b.imdb != null) return a.imdb == b.imdb
        if (a.tmdb != null && b.tmdb != null) return a.tmdb == b.tmdb
        val title = SearchMatcher.normalize(a.title)
        return title.isNotEmpty() && title == SearchMatcher.normalize(b.title) &&
            (a.year == null || b.year == null || a.year == b.year)
    }

    /** Keeps the card (id, library match) and fills in what the newer push adds. */
    private fun merge(old: QueueEntry, new: QueueEntry): QueueEntry = old.copy(
        year = old.year ?: new.year,
        imdb = old.imdb ?: new.imdb,
        tmdb = old.tmdb ?: new.tmdb,
        douban = old.douban ?: new.douban,
        note = new.note ?: old.note,
        from = new.from,
        receivedAt = new.receivedAt,
        addedAt = new.addedAt,
        // New ids may match where the title didn't: look again soon.
        matchedAt = if (old.libraryId == null && (new.imdb != null || new.tmdb != null)) 0L else old.matchedAt,
    )

    /** Only https links to YouTube or Bilibili; anything else is dropped, never opened. */
    fun isAllowedLink(url: String): Boolean {
        if (url.length > 500 || !url.startsWith("https://")) return false
        val authority = url.removePrefix("https://").substringBefore('/').substringBefore('?').substringBefore('#')
        if ('@' in authority || ':' in authority) return false
        return authority.lowercase() in VIDEO_HOSTS
    }

    fun isBilibili(url: String): Boolean = url.removePrefix("https://").substringBefore('/').let { it.endsWith("bilibili.com") || it == "b23.tv" }

    /** How a pusher's token name is shown on screen. */
    fun sourceLabel(from: String): String = when (from) {
        "claude" -> "Claude"
        "chatgpt" -> "ChatGPT"
        "muse" -> "Muse"
        "phone" -> "iPhone"
        else -> from
    }

    /** "来自 Claude、iPhone" for the row subtitle, most recent sources first. */
    fun subtitle(entries: List<QueueEntry>): String? {
        val sources = entries.map { sourceLabel(it.from) }.distinct()
        return if (sources.isEmpty()) null else "来自 " + sources.take(3).joinToString("、")
    }

    /** One toast for a batch: "Claude 推来了《白夜》" or "收到 3 条推送". */
    fun toast(added: List<QueueEntry>): String? = when (added.size) {
        0 -> null
        1 -> "${sourceLabel(added[0].from)} 推来了《${added[0].title}》"
        else -> "收到 ${added.size} 条推送，已加入“待看”"
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
}
