package io.github.explorew.firetvhome.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import io.github.explorew.firetvhome.core.HomeWindowMatcher

@Immutable
data class AppEntry(
    val packageName: String,
    val label: String,
    /** 16:9 TV banner when the app ships one. */
    val banner: ImageBitmap?,
    /** Square icon, used when there is no banner. */
    val icon: ImageBitmap?,
)

object AppsRepository {
    /** Not useful as tiles: Amazon's own home, and this app. */
    private val hidden = setOf(HomeWindowMatcher.AMAZON_LAUNCHER)

    // Pixel sizes match the card size on a 1080p (xhdpi) screen so no scaling happens at draw time.
    private const val BANNER_W = 320
    private const val BANNER_H = 180
    private const val ICON_SIZE = 112

    fun load(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val byPackage = LinkedHashMap<String, AppEntry>()
        val queries = listOf(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
        )
        for (query in queries) {
            val matches: List<ResolveInfo> = try {
                pm.queryIntentActivities(query, 0)
            } catch (e: RuntimeException) {
                Diagnostics.log("读取应用列表失败：${e.message}")
                emptyList()
            }
            for (info in matches) {
                val activity = info.activityInfo ?: continue
                val pkg = activity.packageName
                if (pkg == context.packageName || pkg in hidden || pkg in byPackage) continue
                val banner = runCatching { activity.loadBanner(pm) ?: activity.applicationInfo.loadBanner(pm) }
                    .getOrNull()
                val icon = if (banner == null) runCatching { info.loadIcon(pm) }.getOrNull() else null
                byPackage[pkg] = AppEntry(
                    packageName = pkg,
                    label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg),
                    banner = banner?.render(BANNER_W, BANNER_H),
                    icon = icon?.render(ICON_SIZE, ICON_SIZE),
                )
            }
        }
        return byPackage.values.sortedBy { it.label.lowercase() }
    }

    fun launch(context: Context, packageName: String): Boolean {
        val pm = context.packageManager
        val intent = pm.getLeanbackLaunchIntentForPackage(packageName)
            ?: pm.getLaunchIntentForPackage(packageName)
            ?: return false
        return startSafely(context, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun openSystemSettings(context: Context): Boolean =
        startSafely(context, Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    fun openAppInfo(context: Context, packageName: String): Boolean = startSafely(
        context,
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    /** Opens the system's own uninstall confirmation; nothing is removed without it. */
    fun uninstall(context: Context, packageName: String): Boolean = startSafely(
        context,
        Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    fun isInstalled(context: Context, packageName: String): Boolean = try {
        context.packageManager.getPackageInfo(packageName, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    fun startSafely(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        Diagnostics.log("无法打开：${intent.component ?: intent.data ?: intent.action}")
        false
    } catch (e: SecurityException) {
        Diagnostics.log("没有权限打开：${e.message}")
        false
    }

    private fun Drawable.render(width: Int, height: Int): ImageBitmap? = runCatching {
        toBitmap(width, height, Bitmap.Config.ARGB_8888).asImageBitmap().also { it.prepareToDraw() }
    }.getOrNull()
}
