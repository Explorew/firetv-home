package io.github.explorew.firetvhome.art

import io.github.explorew.firetvhome.data.Http
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** A title on TMDb: a movie or a show, by TMDb's own id. Written as "movie:603" / "tv:1399". */
data class TmdbRef(val kind: Kind, val id: Long) {
    enum class Kind(val path: String) { MOVIE("movie"), TV("tv") }

    override fun toString(): String = "${kind.path}:$id"

    companion object {
        fun parse(text: String): TmdbRef? {
            val kind = when (text.substringBefore(':')) {
                "movie" -> Kind.MOVIE
                "tv" -> Kind.TV
                else -> return null
            }
            val id = text.substringAfter(':', "").toLongOrNull()?.takeIf { it > 0 } ?: return null
            return TmdbRef(kind, id)
        }
    }
}

/**
 * A credential the user pasted: the v4 "API 读访问令牌" (sent as a bearer token) or the
 * shorter v3 "API 密钥" (sent as `api_key`). [toString] never shows the value.
 */
class TmdbKey private constructor(val value: String, val bearer: Boolean) {
    override fun toString(): String = if (bearer) "TmdbKey(token)" else "TmdbKey(key)"

    override fun equals(other: Any?): Boolean = other is TmdbKey && other.value == value

    override fun hashCode(): Int = value.hashCode()

    companion object {
        private val V3 = Regex("^[0-9a-fA-F]{32}$")
        private val V4 = Regex("^eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+$")
        private val SPACE = Regex("\\s+")

        /** Null if [input] is neither form (a pasted label or a cut-off token, say). */
        fun parse(input: String): TmdbKey? {
            var text = input.replace(SPACE, " ").trim()
            if (text.startsWith("Bearer ", ignoreCase = true)) text = text.substring(7)
            text = text.replace(" ", "")
            return when {
                text.length in 100..2000 && V4.matches(text) -> TmdbKey(text, bearer = true)
                V3.matches(text) -> TmdbKey(text, bearer = false)
                else -> null
            }
        }
    }
}

@Serializable
data class TmdbImage(
    @SerialName("file_path") val path: String? = null,
    @SerialName("width") val width: Int = 0,
    @SerialName("height") val height: Int = 0,
    @SerialName("iso_639_1") val language: String? = null,
    @SerialName("vote_average") val voteAverage: Double = 0.0,
    @SerialName("vote_count") val voteCount: Int = 0,
)

@Serializable
internal data class TmdbImagesResult(
    @SerialName("backdrops") val backdrops: List<TmdbImage> = emptyList(),
)

/** A search or find hit. Movies fill title/release date, shows name/first air date. */
@Serializable
data class TmdbTitle(
    @SerialName("id") val id: Long = 0,
    @SerialName("title") val title: String? = null,
    @SerialName("name") val name: String? = null,
    @SerialName("original_title") val originalTitle: String? = null,
    @SerialName("original_name") val originalName: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    /** Set on episode hits from /find: the show they belong to. */
    @SerialName("show_id") val showId: Long? = null,
) {
    val year: Int? get() = (releaseDate ?: firstAirDate)?.take(4)?.toIntOrNull()

    val names: List<String> get() = listOfNotNull(title, name, originalTitle, originalName).filter { it.isNotBlank() }
}

@Serializable
data class TmdbFindResult(
    @SerialName("movie_results") val movies: List<TmdbTitle> = emptyList(),
    @SerialName("tv_results") val shows: List<TmdbTitle> = emptyList(),
    @SerialName("tv_episode_results") val episodes: List<TmdbTitle> = emptyList(),
)

@Serializable
internal data class TmdbSearchResult(
    @SerialName("results") val results: List<TmdbTitle> = emptyList(),
)

/** Series votes only. The identically named fields on a backdrop rate that image. */
@Serializable
data class SeriesVotes(
    val id: Long,
    @SerialName("vote_average") val average: Double,
    @SerialName("vote_count") val count: Int,
    val popularity: Double = 0.0,
    val adult: Boolean = false,
)

@Serializable
private data class DiscoveryPage(val results: List<SeriesVotes>)

@Serializable
internal data class MovieVotes(
    val id: Long,
    @SerialName("vote_average") val average: Double,
    @SerialName("vote_count") val count: Int,
    val adult: Boolean = false,
    @SerialName("genre_ids") val genres: List<Int> = emptyList(),
)

@Serializable
private data class MoviePage(val results: List<MovieVotes>)

class TmdbException(val failure: Failure, message: String, val retryAfterMs: Long = 0) : Exception(message) {
    enum class Failure {
        /** 401: the key is wrong or was revoked. Stop asking. */
        KEY_REJECTED,

        /** 404: no such title (an outdated id). */
        NOT_FOUND,

        /** 429 or 5xx: TMDb wants us to wait. */
        BUSY,

        /** No connection, DNS or timeout. */
        NETWORK,

        /** Anything else: an answer we can't use. */
        UNREADABLE,
    }
}

/**
 * Read-only client for TMDb's v3 API, for art and recent series. What it sends: TMDb,
 * IMDb or TVDB ids, or a title and year. Never anything about the Emby server or account.
 * The key travels in a header when it's a read access token, else as TMDb's `api_key`
 * parameter; neither is ever written to a log or a message.
 */
class TmdbClient(private val key: TmdbKey, private val http: OkHttpClient = Http.client) {
    /** Throws unless TMDb accepts the key. */
    suspend fun check() {
        get("/3/authentication", emptyMap())
    }

    suspend fun newSeries(from: String, until: String, page: Int, score: Double, votes: Int): List<SeriesVotes> =
        decode<DiscoveryPage>(get("/3/discover/tv", mapOf(
            "first_air_date.gte" to from, "first_air_date.lte" to until,
            "vote_average.gte" to score.toString(), "vote_count.gte" to votes.toString(),
            "include_adult" to "false", "sort_by" to "popularity.desc", "page" to page.toString(),
        ))).results

    internal suspend fun movies(genre: Int?, page: Int, score: Double, votes: Int): List<MovieVotes> =
        decode<MoviePage>(get("/3/discover/movie", buildMap {
            put("sort_by", "vote_average.desc")
            put("vote_average.gte", score.toString())
            put("vote_count.gte", votes.toString())
            put("include_adult", "false")
            put("page", page.toString())
            if (genre != null) put("with_genres", genre.toString())
        })).results

    suspend fun seriesVotes(id: Long): SeriesVotes? {
        require(id > 0)
        return try {
            decode<SeriesVotes>(get("/3/tv/$id", emptyMap())).takeIf { it.id == id }
        } catch (e: TmdbException) {
            if (e.failure == TmdbException.Failure.NOT_FOUND) null else throw e
        }
    }

    /** Ask for unlabelled backgrounds and localized covers in the same request. */
    suspend fun backdrops(ref: TmdbRef): List<TmdbImage> =
        decode<TmdbImagesResult>(
            get("/3/${ref.kind.path}/${ref.id}/images", mapOf("include_image_language" to imageLanguages)),
        ).backdrops

    /** [source] is `imdb_id` or `tvdb_id`. */
    suspend fun find(externalId: String, source: String): TmdbFindResult =
        decode(get("/3/find/$externalId", mapOf("external_source" to source)))

    suspend fun search(kind: TmdbRef.Kind, query: String, year: Int?): List<TmdbTitle> {
        val params = buildMap {
            put("query", query)
            put("include_adult", "false")
            put("language", "zh-CN")
            if (year != null) put(if (kind == TmdbRef.Kind.MOVIE) "year" else "first_air_date_year", "$year")
        }
        return decode<TmdbSearchResult>(get("/3/search/${kind.path}", params)).results
    }

    private suspend fun get(path: String, params: Map<String, String>): String = withContext(Dispatchers.IO) {
        val url = HttpUrl.Builder()
            .scheme("https")
            .host(HOST)
            .encodedPath(path)
            .apply {
                params.forEach { (k, v) -> addQueryParameter(k, v) }
                if (!key.bearer) addQueryParameter("api_key", key.value)
            }
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .apply { if (key.bearer) header("Authorization", "Bearer ${key.value}") }
            .get()
            .build()
        try {
            http.newCall(request).execute().use { response -> read(response) }
        } catch (e: TmdbException) {
            throw e
        } catch (e: UnknownHostException) {
            throw TmdbException(TmdbException.Failure.NETWORK, "找不到 TMDb 的服务器")
        } catch (e: SocketTimeoutException) {
            throw TmdbException(TmdbException.Failure.NETWORK, "连接 TMDb 超时")
        } catch (e: SSLException) {
            throw TmdbException(TmdbException.Failure.NETWORK, "和 TMDb 的安全连接失败")
        } catch (e: IOException) {
            // Only the class name: some OkHttp messages quote the request address.
            throw TmdbException(TmdbException.Failure.NETWORK, "连不上 TMDb（${e.javaClass.simpleName}）")
        }
    }

    private fun read(response: Response): String {
        val body = response.body?.string().orEmpty()
        return when {
            response.isSuccessful -> body
            response.code == 401 -> throw TmdbException(TmdbException.Failure.KEY_REJECTED, "TMDb 不接受这个密钥（401）")
            response.code == 404 -> throw TmdbException(TmdbException.Failure.NOT_FOUND, "TMDb 上没有这一项（404）")
            response.code == 429 -> throw TmdbException(
                TmdbException.Failure.BUSY,
                "TMDb 说请求太频繁（429）",
                retryAfterMs = (response.header("Retry-After")?.toLongOrNull() ?: 0L).coerceIn(0L, 600L) * 1000,
            )
            response.code >= 500 -> throw TmdbException(TmdbException.Failure.BUSY, "TMDb 出错了（${response.code}）")
            else -> throw TmdbException(TmdbException.Failure.UNREADABLE, "TMDb 请求失败（HTTP ${response.code}）")
        }
    }

    private inline fun <reified T> decode(body: String): T = try {
        json.decodeFromString<T>(body)
    } catch (e: SerializationException) {
        throw TmdbException(TmdbException.Failure.UNREADABLE, "TMDb 返回的内容看不懂")
    } catch (e: IllegalArgumentException) {
        throw TmdbException(TmdbException.Failure.UNREADABLE, "TMDb 返回的内容看不懂")
    }

    companion object {
        private const val HOST = "api.themoviedb.org"

        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            isLenient = true
            explicitNulls = false
        }
    }
}
