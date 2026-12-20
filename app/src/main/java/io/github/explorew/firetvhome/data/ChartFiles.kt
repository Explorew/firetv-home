package io.github.explorew.firetvhome.data

import android.content.Context
import io.github.explorew.firetvhome.core.DiscoveryEntry
import io.github.explorew.firetvhome.core.FilmChart
import io.github.explorew.firetvhome.core.MovieSource
import io.github.explorew.firetvhome.core.sha256
import io.github.explorew.firetvhome.emby.EmbyClient
import io.github.explorew.firetvhome.emby.UserData
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable
internal data class ChartMatches(val digest: String, val savedAt: Long, val entries: List<DiscoveryEntry>) {
    fun fresh(now: Long) = now - savedAt in 0 until 24 * 3_600_000L
}

/** Only ID lists can be imported. Account-specific results never leave internal storage. */
internal class ChartFiles(private val root: File, private val inbox: File?) {
    constructor(context: Context) : this(File(context.noBackupFilesDir, "charts"), context.getExternalFilesDir(null))

    private fun write(file: File, content: String) {
        root.mkdirs()
        val tmp = File(root, file.name + ".new")
        tmp.writeText(content)
        check(tmp.renameTo(file))
    }

    private fun read(file: File, source: MovieSource): Pair<FilmChart, String>? = runCatching {
        if (file.length() !in 1L..16_384L) return null
        val text = file.readText()
        FilmChart.parse(source, text) to text
    }.getOrNull()

    @Synchronized
    fun chart(source: MovieSource): FilmChart? {
        val name = source.file ?: return null
        val local = File(root, name)
        val previous = read(local, source)?.first
        val (next, text) = read(File(inbox ?: return previous, name), source) ?: return previous
        if (previous != null && (previous.digest == next.digest || previous.date > next.date)) return previous
        write(local, text)
        return next
    }

    private fun cache(account: String, source: MovieSource) = File(root, "${sha256(account)}-${source.name}.json")

    @Synchronized
    fun load(account: String, source: MovieSource): ChartMatches? = runCatching {
        val file = cache(account, source)
        if (!file.isFile) return null
        EmbyClient.json.decodeFromString(ChartMatches.serializer(), file.readText())
    }.getOrNull()

    @Synchronized
    fun save(account: String, source: MovieSource, matches: ChartMatches) {
        write(cache(account, source), EmbyClient.json.encodeToString(matches))
    }

    @Synchronized
    fun edit(account: String, id: String, change: (UserData) -> UserData) {
        for (source in MovieSource.entries.filter { it.file != null }) {
            val cached = load(account, source) ?: continue
            if (cached.entries.none { it.item.id == id }) continue
            save(account, source, cached.copy(entries = cached.entries.map {
                if (it.item.id == id) it.copy(item = it.item.withUserData(change)) else it
            }))
        }
    }
}
