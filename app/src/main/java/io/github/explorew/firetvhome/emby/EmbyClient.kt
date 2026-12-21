package io.github.explorew.firetvhome.emby

import android.net.Uri
import io.github.explorew.firetvhome.core.Premieres

import io.github.explorew.firetvhome.BuildConfig
import io.github.explorew.firetvhome.core.Recommender
import io.github.explorew.firetvhome.core.ServerUrl
import io.github.explorew.firetvhome.data.Http
import io.github.explorew.firetvhome.data.Prefs
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class EmbyException(message: String) : Exception(message)

/**
 * Read-only Emby API client. It never plays anything: it only lists items for the
 * home screen, then hands off to the user's Emby app. Request volume is kept low on
 * purpose because the server may be shared.
 */
class EmbyClient(
    private val prefs: Prefs,
    private val http: OkHttpClient = Http.client,
) {
    companion object {
        const val CLIENT_NAME = "FireTV Home"
        const val DEVICE_NAME = "Fire TV"

        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            isLenient = true
            explicitNulls = false
        }

        private val listFields = mapOf(
            "Fields" to "Overview,Genres,ProductionYear,CommunityRating,OfficialRating,RunTimeTicks,BackdropImageTags,PrimaryImageAspectRatio,ProviderIds",
            "EnableImageTypes" to "Primary,Backdrop,Thumb,Logo",
            "ImageTypeLimit" to "1",
            "EnableUserData" to "true",
        )
    }

    private val userId: String get() = prefs.embyUserId ?: throw EmbyException("还没有登录 Emby")
    private val base: String get() = prefs.embyServer ?: throw EmbyException("还没有登录 Emby")

    internal val playback by lazy {
        val media = http.newBuilder().followRedirects(false).retryOnConnectionFailure(false)
            .callTimeout(0, java.util.concurrent.TimeUnit.SECONDS).build()
        val metadata = media.newBuilder().callTimeout(12, java.util.concurrent.TimeUnit.SECONDS).build()
        Playback({ userId }, { base }) { path, params, range ->
            val client = if (range == null || range == "bytes=0-1023") metadata else media
            val url = (base + "/emby/" + path).toHttpUrlOrNull()!!.newBuilder().apply {
                params.forEach { (k, v) -> addQueryParameter(k, v) }
            }.build()
            val initial = authed(Request.Builder().url(url)).header("Accept", "*/*")
                .header("Accept-Encoding", "identity")
            range?.let { initial.header("Range", it) }
            var response = client.newCall(initial.build()).execute()
            // Never forward the session headers on a signed CDN redirect.
            repeat(3) {
                if (!response.isRedirect) return@Playback response
                val target = response.use { r ->
                    r.header("Location")?.let { r.request.url.resolve(it) }?.takeIf {
                        it.isHttps && it.username.isEmpty() && it.password.isEmpty() &&
                            !it.toString().contains(prefs.embyToken.orEmpty())
                    } ?: throw CheckFailure("redirect-rejected")
                }
                val redirected = Request.Builder().url(target).header("Accept-Encoding", "identity")
                range?.let { redirected.header("Range", it) }
                response = client.newCall(redirected.build()).execute()
            }
            response
        }
    }

    private fun authorization(userId: String): String =
        "Emby UserId=\"$userId\", Client=\"$CLIENT_NAME\", Device=\"$DEVICE_NAME\", " +
            "DeviceId=\"${prefs.deviceId}\", Version=\"${BuildConfig.VERSION_NAME}\""

    suspend fun login(serverInput: String, username: String, password: String): AuthResult =
        withContext(Dispatchers.IO) {
            val server = ServerUrl.normalize(serverInput)
            if (!ServerUrl.isValid(server)) throw EmbyException("服务器地址格式不对")
            if (username.isBlank()) throw EmbyException("请填写用户名")
            val url = "$server/emby/Users/AuthenticateByName".toHttpUrlOrNull()
                ?: throw EmbyException("服务器地址格式不对")
            val payload = buildJsonObject {
                put("Username", username.trim())
                put("Pw", password)
            }.toString()
            val request = Request.Builder()
                .url(url)
                .header("X-Emby-Authorization", authorization(""))
                .header("Accept", "application/json")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            val body = execute(request, isLogin = true)
            val result = decode<AuthResult>(body)
            if (server != prefs.embyServer || result.user.id != prefs.embyUserId) prefs.dismissedIds = emptyList()
            prefs.premieresJson = null
            prefs.embyServer = server
            prefs.embyUserId = result.user.id
            prefs.embyUserName = result.user.name.ifBlank { username.trim() }
            prefs.embyToken = result.accessToken
            prefs.embyServerId = result.serverId ?: result.user.serverId
            prefs.recommendationsJson = null
            prefs.recommendationsTime = 0L
            result
        }

    /** Best effort: tells the server to drop this device's session. */
    suspend fun logout() = withContext(Dispatchers.IO) {
        runCatching {
            val url = "$base/emby/Sessions/Logout".toHttpUrlOrNull() ?: return@runCatching
            val request = authed(Request.Builder().url(url)).post(ByteArray(0).toRequestBody()).build()
            http.newCall(request).execute().close()
        }
        prefs.clearEmbySession()
    }

    suspend fun resume(limit: Int = 20): List<EmbyItem> = items(
        "/emby/Users/$userId/Items/Resume",
        listFields + mapOf("Limit" to "$limit", "MediaTypes" to "Video", "Recursive" to "true"),
    )

    suspend fun nextUp(limit: Int = 20): List<EmbyItem> = items(
        "/emby/Shows/NextUp",
        listFields + mapOf("UserId" to userId, "Limit" to "$limit"),
    )

    suspend fun recentPremieres(type: String, from: String, until: String, useTmdb: Boolean): List<EmbyItem> {
        require(type == "Season" || type == "Series")
        val limit = if (type == "Season" && useTmdb) 120 else 60
        val params = mutableMapOf(
            "Recursive" to "true", "IncludeItemTypes" to type, "Limit" to limit.toString(),
            "SortBy" to "PremiereDate", "SortOrder" to "Descending",
            "MinPremiereDate" to "${from}T00:00:00Z", "MaxPremiereDate" to "${until}T23:59:59Z",
        )
        // A season often has no score even when its parent series does.
        if (type == "Series") params["MinCommunityRating"] = Premieres.MIN_SCORE.toString()
        return items("/emby/Users/$userId/Items", listFields + params)
    }

    /** One bounded join for the whole discovery list, including shows with no Emby rating. */
    suspend fun seriesByTmdb(ids: List<Long>): List<EmbyItem> = byTmdb(ids, "Series")

    internal suspend fun moviesByTmdb(ids: List<Long>): List<EmbyItem> = byTmdb(ids, "Movie")

    internal suspend fun chartMovies(ids: List<io.github.explorew.firetvhome.core.FilmId>): List<EmbyItem> {
        require(ids.size in 1..20)
        return byProviders(ids.joinToString(",") { "tmdb.${it.tmdb},imdb.${it.imdb}" }, "Movie")
    }

    private suspend fun byTmdb(ids: List<Long>, type: String): List<EmbyItem> {
        require(ids.size in 1..40 && ids.all { it > 0 })
        return byProviders(ids.joinToString(",") { "tmdb.$it" }, type)
    }

    private suspend fun byProviders(providers: String, type: String): List<EmbyItem> {
        val fields = if (type == "Movie") listFields + mapOf(
            "Fields" to listFields.getValue("Fields") + ",MediaSourceCount",
            "IsPlaceHolder" to "false", "IsUnaired" to "false", "MediaTypes" to "Video",
        ) else listFields
        return items("/emby/Users/$userId/Items", fields + mapOf(
            "Recursive" to "true", "IncludeItemTypes" to type,
            "AnyProviderIdEquals" to providers, "Limit" to "60",
        ))
    }

    // The detail page loads the season index and only the requested season. No video
    // sources, cast or subtitle bodies are requested while browsing the episode list.
    internal suspend fun seasons(seriesId: String): List<EmbyItem> = items(
        "/emby/Shows/${Uri.encode(seriesId)}/Seasons",
        mapOf("UserId" to userId, "EnableImages" to "false", "IsUnaired" to "false"),
    ).filter { it.type == "Season" && it.id.isNotBlank() && !it.virtual && !it.missing }
        .sortedBy { it.episodeNumber ?: Int.MAX_VALUE }

    internal suspend fun episodes(seriesId: String, season: EmbyItem): List<EmbyItem> = items(
        "/emby/Shows/${Uri.encode(seriesId)}/Episodes",
        listFields + mapOf(
            "UserId" to userId, "SeasonId" to season.id, "IsUnaired" to "false",
            "IsPlaceHolder" to "false", "MediaTypes" to "Video",
        ),
    ).filter { it.isAvailableEpisode(seriesId, season.episodeNumber) }.distinctBy { it.id }

    suspend fun seasonOpening(seriesId: String, season: Int): List<EmbyItem> = items(
        "/emby/Shows/${Uri.encode(seriesId)}/Episodes",
        listFields + mapOf(
            "UserId" to userId, "Season" to season.toString(), "IsUnaired" to "false",
            "IsPlaceHolder" to "false", "MediaTypes" to "Video", "Limit" to "3",
        ),
    )

    // ---- search ---------------------------------------------------------------------

    /**
     * Every movie and show (names, years, poster tags only) for the on-device search
     * index. Paged, and called at most once a day, to stay light on a shared server.
     */
    suspend fun allTitles(pageSize: Int = 4000, max: Int = 60_000): List<EmbyItem> {
        val out = ArrayList<EmbyItem>()
        var start = 0
        while (out.size < max) {
            val page = items(
                "/emby/Users/$userId/Items",
                mapOf(
                    "Recursive" to "true",
                    "IncludeItemTypes" to "Movie,Series",
                    "Fields" to "ProductionYear",
                    "EnableImageTypes" to "Primary",
                    "ImageTypeLimit" to "1",
                    "EnableUserData" to "false",
                    "SortBy" to "SortName",
                    "StartIndex" to "$start",
                    "Limit" to "$pageSize",
                ),
            )
            out += page
            if (page.size < pageSize) break
            start += pageSize
        }
        return out
    }

    /** Server-side full-text search: used for Chinese text typed on the phone. */
    suspend fun searchTitles(term: String, limit: Int = 40): List<EmbyItem> = items(
        "/emby/Users/$userId/Items",
        listFields + mapOf(
            "SearchTerm" to term,
            "Recursive" to "true",
            "IncludeItemTypes" to "Movie,Series",
            "Limit" to "$limit",
        ),
    )

    /** Movie or series with this provider id, e.g. ("imdb", "tt0111161"); first match only. */
    suspend fun findByProviderId(provider: String, id: String): EmbyItem? = items(
        "/emby/Users/$userId/Items",
        listFields + mapOf(
            "AnyProviderIdEquals" to "$provider.$id",
            "Recursive" to "true",
            "IncludeItemTypes" to "Movie,Series",
            "Limit" to "1",
        ),
    ).firstOrNull()

    suspend fun searchPeople(term: String, limit: Int = 12): List<EmbyItem> = items(
        "/emby/Persons",
        mapOf(
            "SearchTerm" to term,
            "UserId" to userId,
            "Limit" to "$limit",
            "EnableImageTypes" to "Primary",
            "ImageTypeLimit" to "1",
        ),
    )

    /** A person's movies and shows in this library, newest first. */
    suspend fun titlesWithPerson(personId: String, limit: Int = 80): List<EmbyItem> = items(
        "/emby/Users/$userId/Items",
        listFields + mapOf(
            "PersonIds" to personId,
            "Recursive" to "true",
            "IncludeItemTypes" to "Movie,Series",
            "SortBy" to "ProductionYear,SortName",
            "SortOrder" to "Descending",
            "Limit" to "$limit",
        ),
    )

    /** Full details (overview, user data…) for items first found in the local index. */
    suspend fun itemsByIds(ids: List<String>): List<EmbyItem> {
        if (ids.isEmpty()) return emptyList()
        val found = items("/emby/Users/$userId/Items", listFields + mapOf("Ids" to ids.joinToString(",")))
        val byId = found.associateBy { it.id }
        return ids.mapNotNull { byId[it] }
    }

    /** The user's Emby favourites (shared with every other Emby app). */
    suspend fun favorites(limit: Int = 40): List<EmbyItem> = items(
        "/emby/Users/$userId/Items",
        listFields + mapOf(
            "Filters" to "IsFavorite",
            "Recursive" to "true",
            "IncludeItemTypes" to "Movie,Series,Episode",
            "SortBy" to "DateCreated,SortName",
            "SortOrder" to "Descending",
            "Limit" to "$limit",
        ),
    )

    suspend fun setFavorite(itemId: String, favorite: Boolean) =
        userDataCall("/emby/Users/$userId/FavoriteItems/$itemId", add = favorite)

    suspend fun setPlayed(itemId: String, played: Boolean) =
        userDataCall("/emby/Users/$userId/PlayedItems/$itemId", add = played)

    /**
     * POST adds, DELETE removes. Some reverse proxies block DELETE, so removal falls
     * back to Emby's `POST …/Delete` alias.
     */
    private suspend fun userDataCall(path: String, add: Boolean) = withContext(Dispatchers.IO) {
        val url = (base + path).toHttpUrlOrNull() ?: throw EmbyException("服务器地址格式不对")
        val empty = ByteArray(0).toRequestBody()
        if (add) {
            execute(authed(Request.Builder().url(url)).post(empty).build(), isLogin = false)
        } else {
            try {
                execute(authed(Request.Builder().url(url)).delete().build(), isLogin = false)
            } catch (e: EmbyException) {
                val alias = ("$base$path/Delete").toHttpUrlOrNull() ?: throw e
                execute(authed(Request.Builder().url(alias)).post(empty).build(), isLogin = false)
            }
        }
        Unit
    }

    /**
     * "Because you watched": similar titles to the last few things the user
     * finished, interleaved, minus anything already watched. At most six requests.
     */
    suspend fun recommendations(limit: Int = 24, dismissed: Set<String> = emptySet()): Recommendations = coroutineScope {
        val recent = items(
            "/emby/Users/$userId/Items",
            mapOf(
                "SortBy" to "DatePlayed",
                "SortOrder" to "Descending",
                "Filters" to "IsPlayed",
                "Recursive" to "true",
                "IncludeItemTypes" to "Movie,Episode",
                "Limit" to "20",
                "Fields" to "SeriesId,SeriesName",
                "EnableImages" to "false",
            ),
        )
        val seedItems = recent
            .map { item ->
                val id = item.seriesId?.takeIf { item.isEpisode && it.isNotBlank() } ?: item.id
                id to item.displayTitle
            }
            .distinctBy { it.first }
            .take(5)
        val seeds = seedItems.map { it.first }
        val basedOn = seedItems.map { it.second }.filter { it.isNotBlank() }.take(2)
        val similar = seeds.map { seed ->
            async {
                runCatching {
                    items("/emby/Items/$seed/Similar", listFields + mapOf("UserId" to userId, "Limit" to "12"))
                }.getOrDefault(emptyList())
            }
        }.awaitAll()
        val picked = Recommender.interleave(
            lists = similar,
            limit = limit,
            exclude = seeds.toSet() + dismissed,
            id = { it.id },
            reject = { it.userData?.played == true || it.seriesId in dismissed },
        )
        if (picked.size >= 8) return@coroutineScope Recommendations(picked, basedOn)
        // New account or no history yet: fill with unwatched titles at random.
        val filler = runCatching {
            items(
                "/emby/Users/$userId/Items",
                listFields + mapOf(
                    "SortBy" to "Random",
                    "Filters" to "IsUnplayed",
                    "Recursive" to "true",
                    "IncludeItemTypes" to "Movie,Series",
                    "Limit" to "${limit - picked.size}",
                ),
            )
        }.getOrDefault(emptyList())
        Recommendations(
            (picked + filler.filterNot { it.id in dismissed }).distinctBy { it.id }.take(limit),
            if (picked.isEmpty()) emptyList() else basedOn,
        )
    }

    // ---- images -------------------------------------------------------------------

    fun posterUrl(item: EmbyItem, heightPx: Int): String? {
        val server = prefs.embyServer ?: return null
        val seriesTag = item.seriesPrimaryImageTag
        return when {
            item.isEpisode && item.seriesId != null && seriesTag != null ->
                "$server/emby/Items/${item.seriesId}/Images/Primary?maxHeight=$heightPx&quality=85&tag=$seriesTag"
            item.imageTags["Primary"] != null ->
                "$server/emby/Items/${item.id}/Images/Primary?maxHeight=$heightPx&quality=85&tag=${item.imageTags["Primary"]}"
            else -> null
        }
    }

    /** Transparent title artwork ("logo"); for episodes, the show's logo. */
    fun logoUrl(item: EmbyItem, heightPx: Int): String? {
        val server = prefs.embyServer ?: return null
        val own = item.imageTags["Logo"]
        return when {
            own != null -> "$server/emby/Items/${item.id}/Images/Logo?maxHeight=$heightPx&quality=90&tag=$own"
            item.parentLogoItemId != null && item.parentLogoImageTag != null ->
                "$server/emby/Items/${item.parentLogoItemId}/Images/Logo?maxHeight=$heightPx&quality=90" +
                    "&tag=${item.parentLogoImageTag}"
            else -> null
        }
    }

    /** 16:9 artwork: the episode still for episodes, Thumb or backdrop for everything else. */
    fun thumbUrl(item: EmbyItem, widthPx: Int): String? {
        val server = prefs.embyServer ?: return null
        val primary = item.imageTags["Primary"]
        val thumb = item.imageTags["Thumb"]
        return when {
            item.isEpisode && primary != null ->
                "$server/emby/Items/${item.id}/Images/Primary?maxWidth=$widthPx&quality=85&tag=$primary"
            thumb != null ->
                "$server/emby/Items/${item.id}/Images/Thumb?maxWidth=$widthPx&quality=85&tag=$thumb"
            else -> backdropUrl(item, widthPx)
        }
    }

    fun backdropUrl(item: EmbyItem, widthPx: Int): String? {
        val server = prefs.embyServer ?: return null
        val quality = if (widthPx >= 1280) 90 else 75
        return when {
            item.backdropImageTags.isNotEmpty() ->
                "$server/emby/Items/${item.id}/Images/Backdrop/0?maxWidth=$widthPx&quality=$quality&tag=${item.backdropImageTags[0]}"
            item.parentBackdropItemId != null && item.parentBackdropImageTags.isNotEmpty() ->
                "$server/emby/Items/${item.parentBackdropItemId}/Images/Backdrop/0?maxWidth=$widthPx&quality=$quality" +
                    "&tag=${item.parentBackdropImageTags[0]}"
            else -> null
        }
    }

    // ---- plumbing -----------------------------------------------------------------

    private suspend fun items(path: String, params: Map<String, String>): List<EmbyItem> =
        decode<ItemsResult>(get(path, params)).items

    private suspend fun get(path: String, params: Map<String, String>): String = withContext(Dispatchers.IO) {
        val url = (base + path).toHttpUrlOrNull()?.newBuilder()?.apply {
            params.forEach { (k, v) -> addQueryParameter(k, v) }
        }?.build() ?: throw EmbyException("服务器地址格式不对")
        execute(authed(Request.Builder().url(url)).get().build(), isLogin = false)
    }

    private fun authed(builder: Request.Builder): Request.Builder = builder
        .header("X-Emby-Authorization", authorization(prefs.embyUserId.orEmpty()))
        .header("X-Emby-Token", prefs.embyToken.orEmpty())
        .header("Accept", "application/json")

    private fun execute(request: Request, isLogin: Boolean): String {
        try {
            http.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                when {
                    response.isSuccessful -> return body
                    response.code == 401 && isLogin -> throw EmbyException("用户名或密码不对")
                    response.code == 401 -> throw EmbyException("登录已失效，请在设置里重新登录")
                    response.code == 403 -> throw EmbyException("服务器拒绝了请求（403），这条线路可能不允许这个客户端")
                    response.code == 404 -> throw EmbyException("服务器上找不到这个接口（404），地址对吗？")
                    response.code >= 500 -> throw EmbyException("服务器出错了（${response.code}），稍后再试")
                    else -> throw EmbyException("请求失败（HTTP ${response.code}）")
                }
            }
        } catch (e: EmbyException) {
            throw e
        } catch (e: UnknownHostException) {
            throw EmbyException("找不到服务器，检查一下地址或网络")
        } catch (e: SocketTimeoutException) {
            throw EmbyException("服务器响应超时")
        } catch (e: SSLException) {
            throw EmbyException("安全连接失败，地址是不是应该用 http://？")
        } catch (e: IOException) {
            throw EmbyException("连不上服务器：${e.message ?: e.javaClass.simpleName}")
        }
    }

    private inline fun <reified T> decode(body: String): T = try {
        json.decodeFromString<T>(body)
    } catch (e: SerializationException) {
        throw EmbyException("服务器返回的内容看不懂，地址是 Emby 服务器吗？")
    } catch (e: IllegalArgumentException) {
        throw EmbyException("服务器返回的内容看不懂，地址是 Emby 服务器吗？")
    }
}
