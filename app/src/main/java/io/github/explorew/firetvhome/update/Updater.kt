package io.github.explorew.firetvhome.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import io.github.explorew.firetvhome.BuildConfig
import io.github.explorew.firetvhome.core.ReleaseVersion
import io.github.explorew.firetvhome.data.AppsRepository
import io.github.explorew.firetvhome.data.Diagnostics
import io.github.explorew.firetvhome.data.Http
import io.github.explorew.firetvhome.emby.EmbyClient
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import okhttp3.Request

@Serializable
private data class GhRelease(
    @SerialName("tag_name") val tag: String = "",
    @SerialName("name") val name: String? = null,
    @SerialName("assets") val assets: List<GhAsset> = emptyList(),
)

@Serializable
private data class GhAsset(
    @SerialName("name") val name: String = "",
    @SerialName("browser_download_url") val url: String = "",
    @SerialName("size") val size: Long = 0,
)

data class UpdateInfo(val versionCode: Int, val versionName: String, val url: String, val sizeBytes: Long)

sealed interface InstallResult {
    data object Started : InstallResult
    data class NeedsPermission(val message: String) : InstallResult
    data class Failed(val message: String) : InstallResult
}

/** Self-update from the repository's latest GitHub release. */
object Updater {
    private const val APK_MIME = "application/vnd.android.package-archive"

    suspend fun check(): UpdateInfo? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "FireTV-Home/${BuildConfig.VERSION_NAME}")
            .build()
        try {
            Http.client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val release = EmbyClient.json.decodeFromString<GhRelease>(response.body?.string().orEmpty())
                val code = ReleaseVersion.codeFromTag(release.tag) ?: return@withContext null
                val asset = release.assets.firstOrNull { it.name.endsWith(".apk") && it.url.isNotBlank() }
                    ?: return@withContext null
                if (code <= BuildConfig.VERSION_CODE) return@withContext null
                UpdateInfo(code, release.name ?: release.tag, asset.url, asset.size)
            }
        } catch (e: IOException) {
            Diagnostics.log("检查更新失败：${e.message}")
            null
        } catch (e: IllegalArgumentException) {
            Diagnostics.log("检查更新失败：返回内容异常")
            null
        }
    }

    suspend fun download(context: Context, info: UpdateInfo, onProgress: (Float) -> Unit): File =
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val target = File(dir, "firetv-home-${info.versionCode}.apk")
            val partial = File(dir, "${target.name}.part")
            val request = Request.Builder().url(info.url).build()
            Http.downloads.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val body = response.body ?: throw IOException("空的响应")
                val total = body.contentLength().takeIf { it > 0 } ?: info.sizeBytes
                var done = 0L
                var lastReported = -1
                body.byteStream().use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            done += read
                            if (total > 0) {
                                val percent = (done * 100 / total).toInt()
                                if (percent != lastReported) {
                                    lastReported = percent
                                    onProgress(percent / 100f)
                                }
                            }
                        }
                    }
                }
                if (total > 0 && done != total) throw IOException("下载不完整")
            }
            if (!partial.renameTo(target)) throw IOException("无法保存安装包")
            target
        }

    fun install(context: Context, apk: File): InstallResult {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            AppsRepository.startSafely(
                context,
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return InstallResult.NeedsPermission(
                "需要允许 FireTV Home 安装应用：设置 → 我的 Fire TV → 开发者选项 → 安装未知应用 → 打开 FireTV Home，然后再点一次更新。",
            )
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (AppsRepository.startSafely(context, intent)) {
            InstallResult.Started
        } else {
            InstallResult.Failed("打不开系统的安装界面")
        }
    }
}
