package io.github.explorew.firetvhome.push

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import io.github.explorew.firetvhome.core.PushQueue
import io.github.explorew.firetvhome.core.QueueEntry
import io.github.explorew.firetvhome.core.SearchMatcher
import io.github.explorew.firetvhome.data.Diagnostics
import io.github.explorew.firetvhome.data.Prefs
import io.github.explorew.firetvhome.emby.EmbyClient
import io.github.explorew.firetvhome.emby.EmbyItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The TV's 待看 queue: pulled from the home hub, matched against the Emby library, shown
 * as the first home row. Only ever adds to or removes from this list; nothing pushed can
 * start playback, install or change anything.
 */
class PushRepository(context: Context, private val emby: EmbyClient) {
    private val appContext = context.applicationContext
    private val prefs = Prefs(appContext)
    private val config = HubConfig(appContext)
    private val file = File(appContext.filesDir, "push_queue.json")
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(QueueEntry.serializer())

    sealed interface SyncResult {
        data object NotPaired : SyncResult
        data class Done(val added: List<QueueEntry>) : SyncResult
        data class Failed(val message: String) : SyncResult
    }

    /** Pulls new messages, applies them, acknowledges, then matches new titles. */
    suspend fun sync(): SyncResult = mutex.withLock {
        val connection = config.connection() ?: return SyncResult.NotPaired
        try {
            var entries = load()
            val added = mutableListOf<QueueEntry>()
            for (page in 0 until 5) {
                val batch = HubClient.fetch(connection)
                if (batch.messages.isNotEmpty()) {
                    val applied = PushQueue.apply(
                        entries,
                        batch.messages.map { PushQueue.Incoming(it.id, it.type, it.from, it.ts, it.body) },
                        now = System.currentTimeMillis(),
                    )
                    entries = applied.entries
                    added += applied.added
                    save(entries)
                    // Only after the queue is safely on disk: at-least-once, never lost.
                    HubClient.ack(connection, batch.cursor)
                }
                if (!batch.hasMore) break
            }
            val matched = match(entries)
            if (matched != entries) save(matched)
            entries = matched
            prefs.hubLastSyncAt = System.currentTimeMillis()
            prefs.hubLastError = null
            if (added.isNotEmpty()) Diagnostics.log("收到推送 ${added.size} 条")
            SyncResult.Done(added.filter { a -> entries.any { it.id == a.id } })
        } catch (e: Exception) {
            val message = e.message ?: e.javaClass.simpleName
            prefs.hubLastError = message
            Diagnostics.log("推送同步失败：$message")
            SyncResult.Failed(message)
        }
    }

    /**
     * The 待看 row: library items where matched, placeholders otherwise. Entries whose
     * library item is now marked played are dropped for good.
     */
    suspend fun rowItems(): List<EmbyItem> = mutex.withLock {
        val stored = load()
        val entries = PushQueue.expire(stored, System.currentTimeMillis())
        if (entries.size != stored.size) save(entries)
        if (entries.isEmpty()) return emptyList()
        val byId = runCatching { emby.itemsByIds(entries.mapNotNull { it.libraryId }.distinct()) }
            .getOrDefault(emptyList())
            .associateBy { it.id }
        val watched = entries.filter { e -> e.libraryId != null && byId[e.libraryId]?.userData?.played == true }
        val kept = entries - watched.toSet()
        if (watched.isNotEmpty()) save(kept)
        kept.map { e -> e.libraryId?.let(byId::get) ?: placeholder(e) }.distinctBy { it.id }
    }

    suspend fun subtitle(): String? = mutex.withLock { PushQueue.subtitle(load()) }

    /** Removes by placeholder id ("queue:<id>") or by the matched library item. */
    suspend fun remove(item: EmbyItem): Boolean = mutex.withLock {
        val entries = load()
        val kept = entries.filterNot { e -> placeholderId(e) == item.id || e.libraryId == item.id }
        if (kept.size == entries.size) return false
        save(kept)
        true
    }

    val isPaired: Boolean get() = config.isPaired

    /** Opens a pushed video link in its app; never falls back to a browser. */
    fun openPlaceholder(item: EmbyItem): String? {
        val entry = load().firstOrNull { placeholderId(it) == item.id } ?: return "这条推送已经不在了"
        val url = entry.url?.takeIf(PushQueue::isAllowedLink) ?: return "片库里没有《${entry.title}》"
        val packages = if (PushQueue.isBilibili(url)) BILIBILI_APPS else YOUTUBE_APPS
        val pm = appContext.packageManager
        for (pkg in packages) {
            if (pm.getLaunchIntentForPackage(pkg) == null && pm.getLeanbackLaunchIntentForPackage(pkg) == null) continue
            val view = Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                appContext.startActivity(view)
                return null
            } catch (_: ActivityNotFoundException) {
                // The app is installed but doesn't take links: open it at least.
                val launch = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg) ?: continue
                appContext.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return "已打开应用，请在里面搜索《${entry.title}》"
            }
        }
        return if (PushQueue.isBilibili(url)) "电视上没有能打开 B站 链接的应用" else "电视上没有 YouTube 应用"
    }

    // ---- matching -----------------------------------------------------------------------

    private suspend fun match(entries: List<QueueEntry>): List<QueueEntry> {
        val now = System.currentTimeMillis()
        var budget = 10 // Emby requests per sync, to stay gentle with the shared server.
        return entries.map { e ->
            val due = e.libraryId == null && e.url == null && now - e.matchedAt > RETRY_MATCH_MS
            if (!due || budget <= 0) return@map e
            budget--
            val found = runCatching { findInLibrary(e) }.getOrNull()
            e.copy(libraryId = found?.id, matchedAt = now)
        }
    }

    private suspend fun findInLibrary(e: QueueEntry): EmbyItem? {
        e.imdb?.let { id -> emby.findByProviderId("imdb", id)?.let { return it } }
        e.tmdb?.let { id -> emby.findByProviderId("tmdb", id.toString())?.let { return it } }
        val wanted = SearchMatcher.normalize(e.title)
        if (wanted.isEmpty()) return null
        val candidates = emby.searchTitles(e.title, limit = 20).filter { SearchMatcher.normalize(it.name) == wanted }
        return candidates.firstOrNull { e.year == null || it.year == null || kotlin.math.abs(it.year - e.year) <= 1 }
    }

    // ---- storage ------------------------------------------------------------------------

    private fun load(): List<QueueEntry> =
        if (!file.exists()) emptyList() else runCatching { json.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList())

    private suspend fun save(entries: List<QueueEntry>) = withContext(Dispatchers.IO) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(serializer, entries))
        tmp.renameTo(file)
    }

    fun clear() {
        file.delete()
    }

    companion object {
        const val PREFIX = "queue:"
        private const val RETRY_MATCH_MS = 6 * 60 * 60 * 1000L
        private val YOUTUBE_APPS = listOf("com.amazon.firetv.youtube", "com.teamsmart.videomanager.tv", "com.liskovsoft.smarttubetv.beta")
        private val BILIBILI_APPS = listOf("com.xiaodianshi.tv.yst")

        private fun placeholderId(e: QueueEntry) = PREFIX + e.id

        /** A card for something not in the library (or a video link). */
        fun placeholder(e: QueueEntry): EmbyItem = EmbyItem(
            id = placeholderId(e),
            name = e.title,
            type = if (e.url != null) "QueuedLink" else "Queued",
            year = e.year,
            overview = listOfNotNull(
                e.note,
                when {
                    e.url != null && PushQueue.isBilibili(e.url) -> "B站 视频 · 来自 ${PushQueue.sourceLabel(e.from)}"
                    e.url != null -> "YouTube 视频 · 来自 ${PushQueue.sourceLabel(e.from)}"
                    else -> "片库里没有这部片 · 来自 ${PushQueue.sourceLabel(e.from)}"
                },
            ).joinToString("\n"),
        )
    }
}
