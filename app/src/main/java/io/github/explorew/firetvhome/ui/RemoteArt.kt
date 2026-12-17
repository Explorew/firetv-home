package io.github.explorew.firetvhome.ui

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.snapshots.SnapshotStateMap
import coil.imageLoader
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.SuccessResult
import io.github.explorew.firetvhome.emby.EmbyException
import io.github.explorew.firetvhome.emby.EmbyItem
import io.github.explorew.firetvhome.emby.RemoteImage
import io.github.explorew.firetvhome.emby.RemoteImagesResult
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Landscape art for titles whose library entry has none (only a portrait poster). The Emby
 * server is asked which backdrops its metadata providers (TMDb, fanart.tv) have, and the best
 * 16:9 one is loaded straight from the provider's own image host. Nothing is written to the
 * server, which is shared and not ours.
 *
 * Gentle on that server: one lookup at a time, each title at most once per run, results kept
 * on the TV (found: 30 days, nothing found: 3 days), and no more lookups for the rest of the
 * run once the server refuses. Every lookup is written to [log] (设置 → 诊断) and to logcat
 * (`adb logcat -s FireTvArt`).
 */
internal object RemoteArt {
    private const val TAG = "FireTvArt"
    private const val PREFS = "remote_art_v2"
    /** v0.1.37 also remembered answers where the server had asked no provider at all. */
    private const val OLD_PREFS = "remote_art"
    private const val FOUND_MS = 30L * 24 * 3600 * 1000
    private const val NONE_MS = 3L * 24 * 3600 * 1000
    private const val MAX_LOG = 40

    /** Library id (an episode's series) → the image's address at the provider's full size. */
    val found: SnapshotStateMap<String, String> = mutableStateMapOf()

    /** Newest first. */
    val log: SnapshotStateList<String> = mutableStateListOf()

    var summary by mutableStateOf(Summary())
        private set

    /** Why lookups stopped for this run (the server refused them), or null. */
    var stopped by mutableStateOf<String?>(null)
        private set

    @Immutable
    data class Summary(val asked: Int = 0, val found: Int = 0, val none: Int = 0, val failed: Int = 0, val serverMs: Long = 0) {
        val averageMs: Long get() = if (asked == 0) 0 else serverMs / asked
    }

    private val mutex = Mutex()

    /** Ids already looked up this run, or known to have nothing (guarded by [mutex]). */
    private val attempted = HashSet<String>()
    private var loaded = false

    /** The server's own provider list is asked for once per run, the first time it offers nothing. */
    private var providersChecked = false
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    /** Restores what earlier runs found. Call once when the home screen starts. */
    suspend fun load(context: Context) = mutex.withLock {
        if (loaded) return@withLock
        loaded = true
        val now = System.currentTimeMillis()
        val entries = withContext(Dispatchers.IO) {
            runCatching { context.applicationContext.deleteSharedPreferences(OLD_PREFS) }
            prefs(context).all
        }
        val restored = HashMap<String, String>()
        var none = 0
        entries.forEach { (key, value) ->
            val parts = (value as? String)?.split('|', limit = 3) ?: return@forEach
            val at = parts.getOrNull(1)?.toLongOrNull() ?: return@forEach
            when (parts[0]) {
                "F" -> if (now - at < FOUND_MS) parts.getOrNull(2)?.let { restored[key] = it }
                "N" -> if (now - at < NONE_MS) {
                    attempted += key
                    none++
                }
            }
        }
        found.putAll(restored)
        if (restored.isNotEmpty() || none > 0) {
            note("已存的结果：找到 ${restored.size} 部，没有 $none 部（存着的不会重查）")
        }
    }

    /**
     * Looks up landscape art for library item [key] once. The chosen image is fetched at
     * [probeWidth] x [probeHeight] before it is published, so a card shows it at once and a
     * broken image is never shown.
     */
    suspend fun lookUp(
        context: Context,
        key: String,
        title: String,
        probeWidth: Int,
        probeHeight: Int,
        fetch: suspend (String) -> RemoteImagesResult,
        providers: suspend (String) -> String,
    ) {
        if (stopped != null || found.containsKey(key)) return
        mutex.withLock {
            if (stopped != null || found.containsKey(key) || !attempted.add(key)) return
            val started = SystemClock.elapsedRealtime()
            val result = try {
                fetch(key)
            } catch (e: CancellationException) {
                attempted -= key
                throw e
            } catch (e: EmbyException) {
                val message = e.message.orEmpty()
                val refused = "401" in message || "403" in message || "404" in message || "登录已失效" in message
                count(failed = 1, ms = SystemClock.elapsedRealtime() - started)
                if (refused) {
                    stopped = message
                    note("《$title》服务器不让查，这次运行不再查：$message")
                } else {
                    note("《$title》查询失败：$message")
                }
                return
            } catch (e: Exception) {
                count(failed = 1, ms = SystemClock.elapsedRealtime() - started)
                note("《$title》查询出错（可能是代码问题）：${e.javaClass.simpleName} ${e.message.orEmpty()}")
                return
            }
            val serverMs = SystemClock.elapsedRealtime() - started
            val url = pickLandscape(result.images)
            if (url == null) {
                count(none = 1, ms = serverMs)
                // Worth remembering only if the server actually asked its providers.
                val checked = result.providers.isNotEmpty() || result.images.isNotEmpty()
                if (checked) persist(context, key, null)
                val sources = result.providers.joinToString("、").ifEmpty { "未注明" }
                var line = "《$title》没有可用的横版图：服务器给了 ${result.images.size} 张候选（来源：$sources），${serverMs}ms"
                if (!checked && !providersChecked) {
                    providersChecked = true
                    val offered = try {
                        providers(key)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        "查询失败：${e.message.orEmpty()}"
                    }
                    line += "。服务器原始回答：${oneLine(result.raw)}。这部片可用的图片来源：${oneLine(offered)}"
                }
                note(line)
                return
            }
            val imageStarted = SystemClock.elapsedRealtime()
            val probe = ImageRequest.Builder(context)
                .data(sizedArtUrl(url, probeWidth))
                .size(probeWidth, probeHeight)
                .build()
            when (val image = context.imageLoader.execute(probe)) {
                is SuccessResult -> {
                    val imageMs = SystemClock.elapsedRealtime() - imageStarted
                    count(found = 1, ms = serverMs)
                    persist(context, key, url)
                    withContext(Dispatchers.Main) { found[key] = url }
                    note("《$title》找到了（${hostOf(url)}），服务器 ${serverMs}ms，图片 ${imageMs}ms")
                }
                is ErrorResult -> {
                    count(failed = 1, ms = serverMs)
                    val reason = image.throwable.let { "${it.javaClass.simpleName} ${it.message.orEmpty()}" }
                    note("《$title》有候选图（${hostOf(url)}），但图片下载失败：$reason")
                }
            }
        }
    }

    private suspend fun count(found: Int = 0, none: Int = 0, failed: Int = 0, ms: Long) = withContext(Dispatchers.Main) {
        val s = summary
        summary = s.copy(
            asked = s.asked + 1,
            found = s.found + found,
            none = s.none + none,
            failed = s.failed + failed,
            serverMs = s.serverMs + ms,
        )
    }

    private suspend fun note(message: String) {
        Log.i(TAG, message)
        val line = "${timeFormat.format(Date())}  $message"
        withContext(Dispatchers.Main) {
            log.add(0, line)
            while (log.size > MAX_LOG) log.removeAt(log.lastIndex)
        }
    }

    private suspend fun persist(context: Context, key: String, url: String?) = withContext(Dispatchers.IO) {
        val value = if (url == null) "N|${System.currentTimeMillis()}" else "F|${System.currentTimeMillis()}|$url"
        prefs(context).edit().putString(key, value).apply()
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** The library id whose art stands for [item]: an episode borrows its series'. */
internal fun artKey(item: EmbyItem): String = if (item.isEpisode) item.seriesId ?: item.id else item.id

/**
 * The best landscape backdrop among [images]: only from the providers' own image hosts, about
 * 16:9 and at least 960 px wide when the size is known, preferring images without text
 * (no language), then Chinese, then English. Within a language the server's order (by
 * rating) is kept.
 */
internal fun pickLandscape(images: List<RemoteImage>): String? = images
    .mapNotNull { image ->
        val url = image.url?.let(::trustedImageUrl) ?: return@mapNotNull null
        if (!image.isLandscape()) return@mapNotNull null
        url to languageRank(image.language)
    }
    .sortedBy { it.second }
    .firstOrNull()
    ?.first

private fun RemoteImage.isLandscape(): Boolean {
    val w = width ?: return true
    val h = height ?: return true
    if (w <= 0 || h <= 0) return true
    return w.toFloat() / h in 1.5f..2.0f && w >= 960
}

internal fun languageRank(language: String?): Int = when {
    language.isNullOrBlank() -> 0
    language.startsWith("zh", ignoreCase = true) -> 1
    language.startsWith("en", ignoreCase = true) -> 2
    else -> 3
}

/** [url] as https if it points at TMDb's or fanart.tv's image host, else null. */
internal fun trustedImageUrl(url: String): String? {
    val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
    val host = uri.host?.lowercase() ?: return null
    if (host != "image.tmdb.org" && host != "assets.fanart.tv") return null
    return when (uri.scheme?.lowercase()) {
        "https" -> url.trim()
        "http" -> "https" + url.trim().substring(4)
        else -> null
    }
}

/** TMDb serves fixed widths: ask for the one a [width] px slot needs instead of the original. */
internal fun sizedArtUrl(url: String, width: Int): String {
    val marker = "image.tmdb.org/t/p/"
    val at = url.indexOf(marker)
    if (at < 0) return url
    val start = at + marker.length
    val end = url.indexOf('/', start)
    if (end < 0) return url
    val size = when {
        width <= 300 -> "w300"
        width <= 780 -> "w780"
        else -> "w1280"
    }
    return url.substring(0, start) + size + url.substring(end)
}

private fun oneLine(text: String): String = text.replace(Regex("\\s+"), " ").take(200).ifEmpty { "（空）" }

private fun hostOf(url: String): String = runCatching { URI(url).host }.getOrNull() ?: "?"
