package io.github.explorew.firetvhome.push

import io.github.explorew.firetvhome.BuildConfig
import io.github.explorew.firetvhome.data.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** Where the hub is and the TV's own `tv:consume` token. */
data class HubConnection(val baseUrl: String, val token: String)

@Serializable
data class HubMessage(
    val id: String,
    val seq: Long,
    val type: String,
    val ts: String,
    val from: String,
    val body: JsonObject,
)

@Serializable
data class HubPage(val messages: List<HubMessage>, val cursor: Long, val hasMore: Boolean)

class HubException(message: String, val unauthorized: Boolean = false) : IOException(message)

/**
 * The TV's side of the home hub (Explorew/home-hub, docs/DESIGN.md §7): read the `tv`
 * channel from this consumer's cursor, then acknowledge what was handled.
 */
object HubClient {
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonType = "application/json".toMediaType()
    private val userAgent = "firetv-home/${BuildConfig.VERSION_NAME}"

    suspend fun fetch(connection: HubConnection, limit: Int = 100): HubPage = withContext(Dispatchers.IO) {
        val url = "${connection.baseUrl}/v1/tv/messages".toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("limit", "$limit")?.build()
            ?: throw HubException("中枢地址格式不对")
        json.decodeFromString(HubPage.serializer(), call(connection, Request.Builder().url(url).get()))
    }

    suspend fun ack(connection: HubConnection, seq: Long) {
        withContext(Dispatchers.IO) {
            val url = "${connection.baseUrl}/v1/tv/ack".toHttpUrlOrNull() ?: throw HubException("中枢地址格式不对")
            call(connection, Request.Builder().url(url).post("""{"seq":$seq}""".toRequestBody(jsonType)))
        }
    }

    /** Null when the address and token work. Reading does not move the cursor. */
    suspend fun check(connection: HubConnection): String? = try {
        fetch(connection, limit = 1)
        null
    } catch (e: HubException) {
        e.message
    } catch (e: Exception) {
        "连不上中枢：${e.message}"
    }

    private fun call(connection: HubConnection, builder: Request.Builder): String {
        val request = builder
            .header("Authorization", "Bearer ${connection.token}")
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .build()
        Http.client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            val isJson = response.header("Content-Type").orEmpty().contains("json")
            return when {
                response.isSuccessful -> body
                response.code == 401 -> throw HubException("密钥不对，或者已经被作废", unauthorized = true)
                response.code == 403 && !isJson -> throw HubException("请求被 Cloudflare 拦下了（403）")
                response.code == 403 -> throw HubException("这个密钥没有电视频道的权限", unauthorized = true)
                response.code == 404 -> throw HubException("中枢地址不对（404）")
                response.code == 429 -> throw HubException("请求太频繁，稍后再试")
                else -> throw HubException("中枢出错了（HTTP ${response.code}）")
            }
        }
    }
}
