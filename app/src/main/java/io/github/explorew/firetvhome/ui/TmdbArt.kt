package io.github.explorew.firetvhome.ui

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.snapshots.SnapshotStateMap
import coil.imageLoader
import coil.request.ImageRequest
import io.github.explorew.firetvhome.art.ArtEntry
import io.github.explorew.firetvhome.art.CacheUse
import io.github.explorew.firetvhome.art.TmdbClient
import io.github.explorew.firetvhome.art.TmdbConfig
import io.github.explorew.firetvhome.art.TmdbException
import io.github.explorew.firetvhome.art.TmdbKey
import io.github.explorew.firetvhome.art.TmdbRef
import io.github.explorew.firetvhome.art.cacheUse
import io.github.explorew.firetvhome.art.externalIdsOf
import io.github.explorew.firetvhome.art.kindOf
import io.github.explorew.firetvhome.art.pickBackdrop
import io.github.explorew.firetvhome.art.pickSearchHit
import io.github.explorew.firetvhome.art.refFromFind
import io.github.explorew.firetvhome.art.tmdbImageUrl
import io.github.explorew.firetvhome.art.tmdbRefOf
import io.github.explorew.firetvhome.emby.EmbyException
import io.github.explorew.firetvhome.emby.EmbyItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Landscape art from TMDb, once the user has switched it on and given the TV their own key
 * (设置 → TMDb 横版图). Every title on the home screen is looked up; TMDb's backdrop comes
 * first and Emby's own art is the fallback.
 *
 * Order: the title the backdrop settled on, then cards on screen, then (once nothing on screen
 * has needed a lookup for [QUIET_MS], and only while the home screen is in front) everything
 * else, one at a time. Cards on screen run [SCREEN_SLOTS] at a time.
 *
 * Kept on the TV per [io.github.explorew.firetvhome.art.ArtCachePolicy]; image files go to
 * Coil's disk cache like every other image. Network trouble pauses lookups (15 s, doubling up
 * to 10 min); a rejected key stops them. No timers run while there is nothing to do.
 *
 * Every lookup is written to [log] (设置 → 诊断) and to logcat (`adb logcat -s FireTvArt`).
 */
object TmdbArt {
    private const val TAG = "FireTvArt"
    private const val PREFS = "tmdb_art_v1"

    /** Earlier try-outs that asked the Emby server instead. */
    private val OLD_PREFS = listOf("remote_art", "remote_art_v2")
    private const val MAX_LOG = 40
    private const val SCREEN_SLOTS = 3
    private const val QUIET_MS = 1_500L
    private const val BACKGROUND_GAP_MS = 250L
    private const val FIRST_PAUSE_MS = 15_000L
    private const val MAX_PAUSE_MS = 600_000L
    private const val FLUSH_DELAY_MS = 2_000L

    /** A title that failed this many times is left alone until the next start. */
    private const val MAX_TRIES = 3

    enum class Mode { OFF, ON, KEY_REJECTED }

    @Immutable
    data class Summary(
        val asked: Int = 0,
        val found: Int = 0,
        val noArt: Int = 0,
        val unmatched: Int = 0,
        val failed: Int = 0,
        val totalMs: Long = 0,
    ) {
        val averageMs: Long get() = if (asked == 0) 0 else totalMs / asked
    }

    var mode by mutableStateOf(Mode.OFF)
        private set

    /** Bumps when the key or the switch changes, so open screens re-read them. */
    var configVersion by mutableIntStateOf(0)
        private set

    var summary by mutableStateOf(Summary())
        private set

    /** Newest first. */
    val log: SnapshotStateList<String> = mutableStateListOf()

    /** Library id (an episode's show) → available backdrop and its original width. */
    val found: SnapshotStateMap<String, ArtEntry> = mutableStateMapOf()

    /** TMDb's art for [item] at [widthPx], or null to use Emby's. */
    fun url(item: EmbyItem, widthPx: Int): String? {
        val entry = found[artKey(item)] ?: return null
        return tmdbImageUrl(entry.path ?: return null, widthPx, entry.sourceWidth)
    }

    fun cardUrl(item: EmbyItem, widthPx: Int): String? =
        found[artKey(item)]?.cardPath?.let { tmdbImageUrl(it, widthPx) }

    /** Looks up a show's library entry (its TMDb id) for episodes. Set by the home screen. */
    @Volatile
    var library: (suspend (List<String>) -> List<EmbyItem>)? = null

    /** The 接着看 card's size: art for those cards is loaded at this size before it's shown. */
    @Volatile
    private var cardSize: Pair<Int, Int>? = null

    fun setCardSize(width: Int, height: Int) {
        cardSize = width to height
    }

    // ---- state shared with the workers (guarded by [lock]) ----------------------------------------

    private class Job(
        val key: String,
        val item: EmbyItem,
        var probe: Boolean,
        val refresh: Boolean,
        val generation: Int,
        val supplement: ArtEntry?,
    )

    private val lock = Any()
    private var generation = 0
    private val entries = HashMap<String, ArtEntry>()
    private val screenQueue = ArrayDeque<Job>()
    private val laterQueue = ArrayDeque<Job>()
    private val pending = HashMap<String, Job>()
    private val running = HashSet<String>()
    private val settled = HashSet<String>()
    private val shown = HashMap<String, Int>()
    private val tries = HashMap<String, Int>()
    private val seriesInfo = HashMap<String, EmbyItem>()
    private val dirty = HashMap<String, String>()
    private var screenBusy = 0
    private var lastScreenWork = 0L
    private var pausedUntil = 0L
    private var pauseMs = FIRST_PAUSE_MS
    private var active = false
    private var flushScheduled = false
    private var workersStarted = false

    @Volatile
    private var client: TmdbClient? = null

    @Volatile
    private var appContext: Context? = null

    // A bug in here must never crash the launcher (a crash also pauses the Home takeover):
    // log it and carry on without TMDb art.
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> Log.e(TAG, "TMDb art stopped", e) },
    )
    private val configLock = Mutex()
    private val seriesLock = Mutex()
    private val screenSignal = Channel<Unit>(Channel.CONFLATED)
    private val laterSignal = Channel<Unit>(Channel.CONFLATED)
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    // ---- setup ------------------------------------------------------------------------------

    /**
     * Reads the switch, key and kept answers, once. Called from Application.onCreate, so kept
     * art is ready before the first rows are drawn; calling it again does nothing.
     */
    fun preload(context: Context) {
        scope.launch { if (adopt(context)) reconfigure() }
    }

    /** Remembers the app context; true the first time. */
    private suspend fun adopt(context: Context): Boolean = withContext(Dispatchers.IO) {
        configLock.withLock {
            if (appContext != null) return@withLock false
            appContext = context.applicationContext
            OLD_PREFS.forEach { runCatching { context.applicationContext.deleteSharedPreferences(it) } }
            true
        }
    }

    /** Validates [input] with TMDb and saves it. Blocking: called on the phone page's thread. */
    fun saveKeyBlocking(context: Context, input: String): String? = runBlocking {
        val key = TmdbKey.parse(input)
            ?: return@runBlocking "格式不对：请粘贴 TMDb 的“API 读访问令牌”（很长，以 eyJ 开头），或 32 位的“API 密钥”"
        try {
            TmdbClient(key).check()
        } catch (e: TmdbException) {
            return@runBlocking when (e.failure) {
                TmdbException.Failure.KEY_REJECTED -> "TMDb 不接受这个密钥。复制的时候是不是少了一段？"
                TmdbException.Failure.NETWORK -> "电视连不上 TMDb（${e.message}），检查一下网络再试"
                else -> "TMDb 暂时没回应（${e.message}），稍后再试"
            }
        }
        withContext(Dispatchers.IO) { TmdbConfig(context).save(key) }
        note("已保存新的 TMDb 密钥")
        adopt(context)
        reconfigure()
        null
    }

    fun setEnabled(context: Context, on: Boolean) {
        scope.launch {
            TmdbConfig(context).enabled = on
            adopt(context)
            reconfigure()
        }
    }

    /** Deletes the key; TMDb art goes away with it. */
    fun forget(context: Context) {
        scope.launch {
            TmdbConfig(context).clear()
            note("已删除 TMDb 密钥")
            adopt(context)
            reconfigure()
        }
    }

    /** The home screen is in front (lookups beyond what's on screen only run then). */
    fun setActive(on: Boolean) {
        synchronized(lock) { active = on }
        if (on) wake()
    }

    /** Reads the switch and key again, and the kept answers. */
    private suspend fun reconfigure() = withContext(Dispatchers.IO) { configLock.withLock { reconfigureLocked() } }

    private suspend fun reconfigureLocked() {
        val context = appContext ?: return
        val config = TmdbConfig(context)
        val key = if (config.enabled) config.key() else null
        if (key == null) {
            client = null
            synchronized(lock) {
                reset()
                entries.clear()
                dirty.clear()
            }
            // TMDb's art isn't kept once the switch is off or the key is gone.
            prefs(context).edit().clear().commit()
            withContext(Dispatchers.Main) {
                found.clear()
                summary = Summary()
                mode = Mode.OFF
                configVersion++
            }
            if (config.enabled) note("TMDb 密钥打不开了（可能被系统清掉），请重新填一次")
            return
        }
        val now = System.currentTimeMillis()
        val stored = prefs(context).all
        val show = HashMap<String, ArtEntry>()
        var stale = 0
        synchronized(lock) {
            reset()
            entries.clear()
            stored.forEach { (k, v) -> (v as? String)?.let(ArtEntry::decode)?.let { entries[k] = it } }
            for ((k, entry) in entries) {
                when (cacheUse(entry, now)) {
                    CacheUse.SHOW, CacheUse.ADD_CARD -> {
                        show[k] = entry
                        // A fresh legacy entry needs no work until it appears in 接着看.
                        if (entry.cardChecked) settled += k
                    }
                    CacheUse.SHOW_AND_REFRESH -> {
                        show[k] = entry
                        stale++
                    }
                    CacheUse.SKIP -> settled += k
                    CacheUse.LOOK_UP -> Unit
                }
            }
        }
        client = TmdbClient(key)
        withContext(Dispatchers.Main) {
            found.clear()
            found.putAll(show)
            mode = Mode.ON
            configVersion++
        }
        note("TMDb 横版图已开启：存着 ${show.size} 部的图" + if (stale > 0) "，其中 $stale 部超过 30 天，会在后台更新" else "")
        startWorkers()
        wake()
    }

    /** Forgets this run's queues (guarded by [lock]). */
    private fun reset() {
        generation++
        screenQueue.clear()
        laterQueue.clear()
        pending.clear()
        settled.clear()
        shown.clear()
        tries.clear()
        pausedUntil = 0L
        pauseMs = FIRST_PAUSE_MS
    }

    // ---- wants --------------------------------------------------------------------------------

    /** A card for [item] came on screen. [probe]: the card itself shows the art (接着看). */
    fun onScreen(item: EmbyItem, probe: Boolean) {
        if (item.isPlaceholder || mode != Mode.ON) return
        val key = artKey(item)
        synchronized(lock) {
            shown[key] = (shown[key] ?: 0) + 1
            enqueue(key, item, probe, toScreen = true, first = false)
        }
        wake()
    }

    fun offScreen(item: EmbyItem) {
        val key = artKey(item)
        synchronized(lock) {
            val count = (shown[key] ?: 0) - 1
            if (count > 0) {
                shown[key] = count
                return
            }
            shown.remove(key)
            val job = pending[key] ?: return
            if (screenQueue.remove(job)) laterQueue.addFirst(job)
        }
    }

    /** The backdrop settled on [item]: it goes before everything else. */
    fun focused(item: EmbyItem) {
        if (item.isPlaceholder || mode != Mode.ON) return
        synchronized(lock) { enqueue(artKey(item), item, probe = false, toScreen = true, first = true) }
        wake()
    }

    /** Every title on the home screen. Those not on screen wait their turn. */
    fun everything(items: List<EmbyItem>) {
        if (mode != Mode.ON) return
        synchronized(lock) {
            for (item in items) {
                if (item.isPlaceholder) continue
                val key = artKey(item)
                enqueue(key, item, probe = false, toScreen = false, first = false)
            }
        }
        wake()
    }

    /** Guarded by [lock]. */
    private fun enqueue(key: String, item: EmbyItem, probe: Boolean, toScreen: Boolean, first: Boolean) {
        if (key in running || key in settled) return
        val entry = entries[key]
        val use = cacheUse(entry, System.currentTimeMillis(), visibleWideCard = toScreen && probe)
        if (use == CacheUse.SHOW || use == CacheUse.SKIP) return
        val refresh = use == CacheUse.SHOW_AND_REFRESH
        val existing = pending[key]
        if (existing != null) {
            existing.probe = existing.probe || probe
            // A refresh never jumps the queue: the card already shows the kept image.
            if (toScreen && !existing.refresh) {
                if (laterQueue.remove(existing) || (first && screenQueue.remove(existing))) {
                    if (first) screenQueue.addFirst(existing) else screenQueue.addLast(existing)
                }
            }
            return
        }
        val job = Job(key, item, probe, refresh, generation, entry.takeIf { use == CacheUse.ADD_CARD })
        pending[key] = job
        when {
            refresh || !toScreen -> laterQueue.addLast(job)
            first -> screenQueue.addFirst(job)
            else -> screenQueue.addLast(job)
        }
    }

    // ---- workers ------------------------------------------------------------------------------

    private fun wake() {
        screenSignal.trySend(Unit)
        laterSignal.trySend(Unit)
    }

    private fun startWorkers() {
        synchronized(lock) {
            if (workersStarted) return
            workersStarted = true
        }
        repeat(SCREEN_SLOTS) { scope.launch { screenWorker() } }
        scope.launch { laterWorker() }
    }

    private suspend fun screenWorker() {
        while (true) {
            val job = takeScreenJob()
            if (job == null) {
                screenSignal.receive()
                continue
            }
            try {
                process(job)
            } finally {
                synchronized(lock) {
                    screenBusy--
                    lastScreenWork = System.currentTimeMillis()
                }
                laterSignal.trySend(Unit)
            }
        }
    }

    private fun takeScreenJob(): Job? {
        synchronized(lock) {
            if (client == null || System.currentTimeMillis() < pausedUntil) return null
            val job = screenQueue.removeFirstOrNull() ?: return null
            pending.remove(job.key)
            running += job.key
            screenBusy++
            // Wake the next worker too: the signal holds one wake-up only.
            if (screenQueue.isNotEmpty()) screenSignal.trySend(Unit)
            return job
        }
    }

    private suspend fun laterWorker() {
        while (true) {
            val wait = laterWait()
            when {
                wait < 0 -> laterSignal.receive()
                wait > 0 -> delay(wait)
                else -> {
                    val job = takeLaterJob() ?: continue
                    process(job)
                    delay(BACKGROUND_GAP_MS)
                }
            }
        }
    }

    /** -1: nothing to do (sleep until woken); 0: go; else wait this long and look again. */
    private fun laterWait(): Long = synchronized(lock) {
        val now = System.currentTimeMillis()
        when {
            client == null || !active || laterQueue.isEmpty() -> -1L
            now < pausedUntil -> pausedUntil - now
            screenBusy > 0 || screenQueue.isNotEmpty() -> QUIET_MS
            else -> (lastScreenWork + QUIET_MS - now).coerceAtLeast(0L)
        }
    }

    private fun takeLaterJob(): Job? {
        synchronized(lock) {
            val job = laterQueue.removeFirstOrNull() ?: return null
            pending.remove(job.key)
            running += job.key
            return job
        }
    }

    // ---- one lookup -----------------------------------------------------------------------------

    private sealed interface Outcome {
        data class Found(val entry: ArtEntry, val candidates: Int) : Outcome

        data class NoArt(val ref: TmdbRef) : Outcome

        data class Unmatched(val why: String) : Outcome

        /** Not kept: tried again later. [pause] pauses every lookup (network trouble). */
        data class Retry(val reason: String, val pause: Boolean = false, val retryAfterMs: Long = 0) : Outcome

        data class Rejected(val reason: String) : Outcome
    }

    private suspend fun process(job: Job) {
        val client = client
        val started = SystemClock.elapsedRealtime()
        val outcome = if (client == null) {
            Outcome.Retry("TMDb 已关闭")
        } else {
            try {
                lookUp(client, job)
            } catch (e: CancellationException) {
                synchronized(lock) { running.remove(job.key) }
                throw e
            } catch (e: TmdbException) {
                when (e.failure) {
                    TmdbException.Failure.KEY_REJECTED -> Outcome.Rejected(e.message.orEmpty())
                    TmdbException.Failure.NETWORK, TmdbException.Failure.BUSY ->
                        Outcome.Retry(e.message.orEmpty(), pause = true, retryAfterMs = e.retryAfterMs)
                    else -> Outcome.Retry(e.message.orEmpty())
                }
            } catch (e: EmbyException) {
                Outcome.Retry("Emby：${e.message.orEmpty()}", pause = true)
            } catch (e: Exception) {
                Outcome.Retry("出错（可能是代码问题）：${e.javaClass.simpleName} ${e.message.orEmpty()}")
            }
        }
        finish(job, outcome, SystemClock.elapsedRealtime() - started)
    }

    private suspend fun lookUp(client: TmdbClient, job: Job): Outcome {
        val known = synchronized(lock) { entries[job.key]?.ref }
        val ref = known ?: match(client, job) ?: return Outcome.Unmatched(unmatchedWhy(job))
        val images = try {
            client.backdrops(ref)
        } catch (e: TmdbException) {
            if (e.failure == TmdbException.Failure.NOT_FOUND) {
                job.supplement?.let { return Outcome.Found(it.withCard(emptyList()), 0) }
                return Outcome.Unmatched("TMDb 上已经没有 $ref")
            }
            throw e
        }
        val hero = job.supplement ?: run {
            val image = pickBackdrop(images) ?: return Outcome.NoArt(ref)
            val path = image.path ?: return Outcome.NoArt(ref)
            ArtEntry.found(System.currentTimeMillis(), ref, path, image.width)
        }
        val entry = hero.withCard(images)
        // A failed card download must not discard a good full-size backdrop.
        if (job.probe && !job.refresh && synchronized(lock) { job.key in shown }) {
            entry.cardPath?.let { warmCard(it) }
        }
        return Outcome.Found(entry, images.size)
    }

    /** Which TMDb title this is: Emby's TMDb id, else IMDb/TVDB through /find, else a careful search. */
    private suspend fun match(client: TmdbClient, job: Job): TmdbRef? {
        val subject = if (job.item.isEpisode) seriesOf(job) ?: return null else job.item
        val kind = kindOf(subject.type) ?: return null
        tmdbRefOf(subject.type, subject.providerIds)?.let { return it }
        for ((id, source) in externalIdsOf(kind, subject.providerIds)) {
            refFromFind(kind, client.find(id, source))?.let { return it }
        }
        val name = subject.name.trim()
        if (name.isEmpty()) return null
        pickSearchHit(kind, client.search(kind, name, subject.year), name, subject.year)?.let { return it }
        // TMDb's year can differ from the library's by one (festival vs release).
        if (subject.year != null) {
            pickSearchHit(kind, client.search(kind, name, null), name, subject.year)?.let { return it }
        }
        return null
    }

    private fun unmatchedWhy(job: Job): String = when {
        job.item.isEpisode && job.item.seriesId == null -> "这一集不知道属于哪部剧"
        !job.item.isEpisode && kindOf(job.item.type) == null -> "这种条目（${job.item.type}）TMDb 上没有"
        else -> "Emby 没有它的 TMDb 编号，按片名和年份也没对上"
    }

    /** An episode's show, with its ids. Asks Emby once for every show still waiting. */
    private suspend fun seriesOf(job: Job): EmbyItem? {
        val seriesId = job.item.seriesId ?: return null
        synchronized(lock) { seriesInfo[seriesId] }?.let { return it }
        val lookup = library ?: return null
        return seriesLock.withLock {
            synchronized(lock) { seriesInfo[seriesId] }?.let { return@withLock it }
            val ids = synchronized(lock) {
                (sequenceOf(seriesId) + (screenQueue.asSequence() + laterQueue.asSequence()).mapNotNull { it.item.seriesId })
                    .distinct()
                    .filter { it !in seriesInfo }
                    .take(40)
                    .toList()
            }
            val items = lookup(ids)
            synchronized(lock) {
                items.forEach { seriesInfo[it.id] = it }
                seriesInfo[seriesId]
            }
        }
    }

    /** Loads the image at the card's size first, so the card swaps to it at once. */
    private suspend fun warmCard(path: String) {
        val context = appContext ?: return
        val (w, h) = cardSize ?: return
        val request = ImageRequest.Builder(context).data(tmdbImageUrl(path, w)).size(w, h).build()
        context.imageLoader.execute(request)
    }

    private suspend fun finish(job: Job, outcome: Outcome, ms: Long) {
        val title = job.item.displayTitle
        val now = System.currentTimeMillis()
        val current = synchronized(lock) {
            running.remove(job.key)
            job.generation == generation
        }
        // The switch or the key changed meanwhile: this answer belongs to the old setup.
        if (!current) return
        when (outcome) {
            is Outcome.Found -> {
                val entry = outcome.entry
                keep(job.key, entry)
                synchronized(lock) { pauseMs = FIRST_PAUSE_MS }
                count(ms) { it.copy(found = it.found + 1) }
                if (job.refresh) {
                    note("《$title》在后台更新了 TMDb 的图（${entry.ref}），下次启动换上，${ms}ms")
                } else {
                    withContext(Dispatchers.Main) { found[job.key] = entry }
                    val card = if (entry.cardPath != null) "有独立横卡" else "无第二张横图"
                    note("《$title》用 TMDb 的图（${entry.ref}，${outcome.candidates} 张里挑的，$card），${ms}ms")
                }
            }
            is Outcome.NoArt -> {
                keep(job.key, ArtEntry.noArt(now, outcome.ref))
                count(ms) { it.copy(noArt = it.noArt + 1) }
                note("《$title》TMDb 上有（${outcome.ref}），但没有合适的横版图，用 Emby 的，3 天后再看")
            }
            is Outcome.Unmatched -> {
                keep(job.key, ArtEntry.unmatched(now))
                count(ms) { it.copy(unmatched = it.unmatched + 1) }
                note("《$title》在 TMDb 上没对上：${outcome.why}。用 Emby 的，7 天后再试")
            }
            is Outcome.Retry -> {
                count(ms) { it.copy(failed = it.failed + 1) }
                val wait = retry(job, outcome)
                val then = when {
                    wait == null -> "这次运行不再查它"
                    wait > 0 -> "${wait / 1000} 秒后再试"
                    else -> "稍后再试"
                }
                note("《$title》这次没查成：${outcome.reason}，$then")
            }
            is Outcome.Rejected -> reject(outcome.reason)
        }
    }

    /** Puts [job] back, pausing everything on network trouble. Null if it's given up for this run. */
    private fun retry(job: Job, outcome: Outcome.Retry): Long? {
        val wait: Long = synchronized(lock) {
            val count = (tries[job.key] ?: 0) + 1
            tries[job.key] = count
            if (count >= MAX_TRIES) {
                settled += job.key
                return null
            }
            pending[job.key] = job
            if (job.key in shown && !job.refresh) screenQueue.addLast(job) else laterQueue.addLast(job)
            if (outcome.pause) {
                val ms = maxOf(pauseMs, outcome.retryAfterMs)
                pausedUntil = System.currentTimeMillis() + ms
                pauseMs = (pauseMs * 2).coerceAtMost(MAX_PAUSE_MS)
                ms
            } else {
                0L
            }
        }
        if (wait > 0) {
            scope.launch {
                delay(wait)
                wake()
            }
        } else {
            wake()
        }
        return wait
    }

    private suspend fun reject(reason: String) {
        client = null
        synchronized(lock) { reset() }
        withContext(Dispatchers.Main) {
            mode = Mode.KEY_REJECTED
            configVersion++
        }
        note("$reason。已停止查询：请在 设置 → TMDb 横版图 里换一个密钥。已经存着的图照常显示")
    }

    // ---- keeping and telling ------------------------------------------------------------------------

    private fun keep(key: String, entry: ArtEntry) {
        val schedule = synchronized(lock) {
            entries[key] = entry
            settled += key
            dirty[key] = entry.encode()
            val first = !flushScheduled
            flushScheduled = true
            first
        }
        // Batched: one write for a burst of answers.
        if (schedule) {
            scope.launch {
                delay(FLUSH_DELAY_MS)
                val batch = synchronized(lock) {
                    flushScheduled = false
                    HashMap(dirty).also { dirty.clear() }
                }
                val context = appContext ?: return@launch
                if (batch.isNotEmpty()) {
                    prefs(context).edit().apply { batch.forEach { (k, v) -> putString(k, v) } }.apply()
                }
            }
        }
    }

    private suspend fun count(ms: Long, change: (Summary) -> Summary) = withContext(Dispatchers.Main) {
        val s = change(summary)
        summary = s.copy(asked = s.asked + 1, totalMs = s.totalMs + ms)
    }

    private suspend fun note(message: String) {
        Log.i(TAG, message)
        val line = "${synchronized(timeFormat) { timeFormat.format(Date()) }}  $message"
        withContext(Dispatchers.Main) {
            log.add(0, line)
            while (log.size > MAX_LOG) log.removeAt(log.lastIndex)
        }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** The library id whose art stands for [item]: an episode borrows its show's. */
internal fun artKey(item: EmbyItem): String = if (item.isEpisode) item.seriesId ?: item.id else item.id

/** True when a 接着看 card shows TMDb's art: an episode with its own still keeps the still. */
internal fun usesTmdbCardArt(item: EmbyItem): Boolean = !(item.isEpisode && item.imageTags["Primary"] != null)
