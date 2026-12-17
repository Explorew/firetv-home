package io.github.explorew.firetvhome.data

import android.content.Context
import io.github.explorew.firetvhome.core.IndexedTitle
import io.github.explorew.firetvhome.core.SearchMatcher
import io.github.explorew.firetvhome.emby.EmbyClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/**
 * Every title name with its pinyin initials, kept on the TV so the initials keyboard
 * answers instantly and offline. Rebuilt at most once a day.
 */
class SearchIndex(context: Context, private val emby: EmbyClient) {
    private val file = indexFile(context)
    private val mutex = Mutex()
    private val serializer = ListSerializer(IndexedTitle.serializer())

    @Volatile
    var entries: List<IndexedTitle> = emptyList()
        private set

    val updatedAt: Long get() = if (file.exists()) file.lastModified() else 0L

    fun isStale(now: Long = System.currentTimeMillis()): Boolean =
        entries.isEmpty() || now - updatedAt !in 0 until MAX_AGE_MS

    suspend fun loadFromDisk() = withContext(Dispatchers.IO) {
        if (entries.isEmpty() && file.exists()) {
            entries = runCatching { EmbyClient.json.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList())
        }
    }

    /** Downloads the title list and rebuilds the initials. Returns the number of titles. */
    suspend fun rebuild(): Int = mutex.withLock {
        val items = emby.allTitles()
        val built = withContext(Dispatchers.Default) {
            items.map { SearchMatcher.index(it.id, it.name, it.type, it.year, it.imageTags["Primary"]) }
        }
        withContext(Dispatchers.IO) {
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(EmbyClient.json.encodeToString(serializer, built))
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
        entries = built
        Diagnostics.log("搜索索引已更新：${built.size} 部")
        built.size
    }

    companion object {
        private const val MAX_AGE_MS = 24 * 60 * 60 * 1000L

        private fun indexFile(context: Context) = File(context.filesDir, "search_index.json")

        /** Called on login/logout: the index belongs to one server and account. */
        fun clear(context: Context) {
            runCatching { indexFile(context).delete() }
        }
    }
}
