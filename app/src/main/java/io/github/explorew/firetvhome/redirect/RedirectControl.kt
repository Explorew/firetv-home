package io.github.explorew.firetvhome.redirect

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.view.accessibility.AccessibilityManager
import android.provider.Settings
import io.github.explorew.firetvhome.core.HomeWindowMatcher
import io.github.explorew.firetvhome.data.AppsRepository
import io.github.explorew.firetvhome.data.Diagnostics
import io.github.explorew.firetvhome.data.Prefs

object RedirectControl {
    private const val PAUSE_MS = 5 * 60 * 1000L

    fun component(context: Context) = ComponentName(context, HomeRedirectService::class.java)

    fun adbGrantCommand(context: Context) =
        "adb shell pm grant ${context.packageName} ${Manifest.permission.WRITE_SECURE_SETTINGS}"

    /** Direct alternative that doesn't depend on the app's permission at all. */
    fun adbEnableCommand(context: Context) =
        "adb shell settings put secure enabled_accessibility_services ${component(context).flattenToString()}"

    val isAmazonDevice: Boolean get() = Build.MANUFACTURER.equals("Amazon", ignoreCase = true)

    /** True when the system has actually bound the service (not just listed it). */
    fun isServiceRunning(context: Context): Boolean {
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return false
        val me = component(context)
        return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any {
            val info = it.resolveInfo?.serviceInfo
            info != null && info.packageName == me.packageName && info.name == me.className
        }
    }

    sealed interface EnableResult {
        data object Enabled : EnableResult
        data object NoPermission : EnableResult
        data class Rejected(val reason: String) : EnableResult
    }

    fun isServiceEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        val me = component(context)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    fun canSelfEnable(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /**
     * Turns the service on without the accessibility settings page (blank or missing on
     * most Fire OS builds), then reads the setting back to confirm the system kept it.
     */
    fun selfEnable(context: Context): EnableResult {
        if (!canSelfEnable(context)) return EnableResult.NoPermission
        return try {
            val resolver = context.contentResolver
            val me = component(context).flattenToString()
            val current = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            val services = current.split(':').filter { it.isNotBlank() }.toMutableList()
            if (services.none { ComponentName.unflattenFromString(it) == component(context) }) services += me
            Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, services.joinToString(":"))
            Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            if (isServiceEnabled(context)) {
                Diagnostics.log("已开启主页接管服务")
                EnableResult.Enabled
            } else {
                Diagnostics.log("开启主页接管：写入后读回不一致")
                EnableResult.Rejected("系统没有保存这个设置")
            }
        } catch (e: SecurityException) {
            Diagnostics.log("开启主页接管失败：${e.message}")
            EnableResult.Rejected(e.message ?: "没有权限")
        }
    }

    fun openAccessibilitySettings(context: Context): Boolean = AppsRepository.startSafely(
        context,
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    /** Escape hatch: pauses the redirect for a few minutes and shows Amazon's home. */
    fun openAmazonHomeTemporarily(context: Context): Boolean {
        Prefs(context).redirectPausedUntil = System.currentTimeMillis() + PAUSE_MS
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .setPackage(HomeWindowMatcher.AMAZON_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return AppsRepository.startSafely(context, intent)
    }
}
