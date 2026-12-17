package io.github.explorew.firetvhome.redirect

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import io.github.explorew.firetvhome.core.HomeWindowMatcher
import io.github.explorew.firetvhome.data.AppsRepository
import io.github.explorew.firetvhome.data.Diagnostics
import io.github.explorew.firetvhome.data.Prefs
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Turns the Home-button service on and keeps it on.
 *
 * Fire OS never lets another app be the real Home app, so [HomeRedirectService] watches for
 * Amazon's home screen and brings FireTV Home back. Getting that service to run differs by
 * system version:
 * - Fire OS hides the accessibility settings page, so the app writes the setting itself
 *   (needs WRITE_SECURE_SETTINGS, granted once over ADB).
 * - Fire OS 14 (Android 13+) silently revokes accessibility for side-loaded apps until
 *   "restricted settings" are allowed for them (one more ADB command).
 * - Android takes the service off the list whenever the app is force-stopped, which every
 *   update does, and doesn't always re-bind it on its own; [rearm] puts it back.
 */
object RedirectControl {
    private const val PAUSE_MS = 5 * 60 * 1000L
    private const val OP_RESTRICTED_SETTINGS = "android:access_restricted_settings"
    private val mutex = Mutex()
    @Volatile private var lastRearmAt = 0L

    fun component(context: Context) = ComponentName(context, HomeRedirectService::class.java)

    // ---- what the user may need to run once ---------------------------------------------

    fun adbGrantCommand(context: Context) =
        "adb shell pm grant ${context.packageName} ${Manifest.permission.WRITE_SECURE_SETTINGS}"

    fun adbRestrictedCommand(context: Context) =
        "adb shell appops set ${context.packageName} ACCESS_RESTRICTED_SETTINGS allow"

    /** Everything this TV needs, as one line to paste into a terminal. */
    fun adbSetupCommand(context: Context): String {
        val pkg = context.packageName
        val parts = buildList {
            add("pm grant $pkg ${Manifest.permission.WRITE_SECURE_SETTINGS}")
            if (Build.VERSION.SDK_INT >= 33) add("appops set $pkg ACCESS_RESTRICTED_SETTINGS allow")
        }
        return "adb shell \"" + parts.joinToString("; ") + "\""
    }

    /** Direct alternative that doesn't depend on the app's permission at all. */
    fun adbEnableCommand(context: Context) =
        "adb shell settings put secure enabled_accessibility_services ${component(context).flattenToString()}"

    // ---- state ----------------------------------------------------------------------------

    val isAmazonDevice: Boolean get() = Build.MANUFACTURER.equals("Amazon", ignoreCase = true)

    /** "Fire OS 14 · Android 14" style label for diagnostics. */
    val systemLabel: String
        get() {
            val api = Build.VERSION.SDK_INT
            val fireOs = when {
                !isAmazonDevice -> null
                api <= 22 -> "Fire OS 5"
                api <= 25 -> "Fire OS 6"
                api <= 28 -> "Fire OS 7"
                api <= 30 -> "Fire OS 8"
                api <= 34 -> "Fire OS 14"
                else -> "Fire OS 16"
            }
            val android = "Android ${Build.VERSION.RELEASE} (API $api)"
            return listOfNotNull(Build.MODEL, fireOs, android).joinToString(" · ")
        }

    /** True when the system has actually bound the service (not just listed it). */
    fun isServiceRunning(context: Context): Boolean {
        if (HomeRedirectService.isConnected) return true
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return false
        val me = component(context)
        return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any {
            val info = it.resolveInfo?.serviceInfo
            info != null && info.packageName == me.packageName && info.name == me.className
        }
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
     * Android 13+ "restricted settings": side-loaded apps may not run accessibility services
     * until this app-op is allowed. False on older systems and wherever it can't be read.
     */
    fun isRestricted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        return try {
            val appOps = context.getSystemService(AppOpsManager::class.java) ?: return false
            appOps.unsafeCheckOpNoThrow(OP_RESTRICTED_SETTINGS, Process.myUid(), context.packageName) != AppOpsManager.MODE_ALLOWED
        } catch (e: RuntimeException) {
            false
        }
    }

    sealed interface EnableResult {
        /** Listed and bound: Home will come back here. */
        data object Running : EnableResult
        /** Listed but the system hasn't started it yet. */
        data object Pending : EnableResult
        data object NoPermission : EnableResult
        /** The system took it straight back off because of restricted settings. */
        data object Restricted : EnableResult
        data class Rejected(val reason: String) : EnableResult
    }

    /**
     * Writes the setting, then watches for a few seconds to see what the system does with
     * it: binds it, leaves it pending, or takes it back.
     */
    suspend fun enable(context: Context): EnableResult = mutex.withLock {
        if (!canSelfEnable(context)) return EnableResult.NoPermission
        val written = try {
            writeEnabled(context, on = true)
        } catch (e: SecurityException) {
            Diagnostics.log("开启主页接管失败：${e.message}")
            return EnableResult.Rejected(e.message ?: "没有权限")
        }
        if (!written) return EnableResult.Rejected("系统没有保存这个设置")
        Diagnostics.log("已写入无障碍设置，等待系统启动服务")
        repeat(16) {
            delay(250)
            if (isServiceRunning(context)) return EnableResult.Running.also { Diagnostics.log("主页接管服务已在运行") }
            if (!isServiceEnabled(context)) return revoked(context)
        }
        // Listed but not bound: re-writing the same value changes nothing, so take it off
        // and put it back, which makes Android look at it again.
        toggle(context)
        repeat(12) {
            delay(250)
            if (isServiceRunning(context)) return EnableResult.Running
            if (!isServiceEnabled(context)) return revoked(context)
        }
        Diagnostics.log("无障碍设置还在，但系统没有启动服务")
        EnableResult.Pending
    }

    private fun revoked(context: Context): EnableResult {
        val restricted = isRestricted(context)
        Diagnostics.log(if (restricted) "系统撤销了无障碍设置：受限设置未允许" else "系统撤销了无障碍设置")
        return if (restricted) EnableResult.Restricted else EnableResult.Rejected("系统撤销了这个设置")
    }

    /**
     * Puts the service back after an update, a reboot or a system kill. Cheap when nothing
     * is wrong; called from app start, resume, boot and package-replaced.
     */
    suspend fun rearm(context: Context, reason: String, force: Boolean = false) {
        val prefs = Prefs(context)
        if (!prefs.redirectEnabled || !canSelfEnable(context)) return
        if (isServiceRunning(context)) return
        val now = System.currentTimeMillis()
        if (!force && now - lastRearmAt < 20_000) return
        lastRearmAt = now
        mutex.withLock {
            try {
                if (!isServiceEnabled(context)) {
                    Diagnostics.log("重新开启主页接管（$reason）")
                    writeEnabled(context, on = true)
                } else {
                    Diagnostics.log("主页接管未运行，重新挂上（$reason）")
                    toggle(context)
                }
                prepareLaunchPath(context)
            } catch (e: SecurityException) {
                Diagnostics.log("重新开启失败：${e.message}")
            }
        }
    }

    private suspend fun toggle(context: Context) {
        writeEnabled(context, on = false)
        delay(400)
        writeEnabled(context, on = true)
    }

    /** Adds or removes this app's service in the system list, keeping everyone else's. */
    private fun writeEnabled(context: Context, on: Boolean): Boolean {
        val resolver = context.contentResolver
        val me = component(context)
        val current = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val others = current.split(':').filter { it.isNotBlank() && ComponentName.unflattenFromString(it) != me }
        val updated = if (on) others + me.flattenToString() else others
        Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, updated.joinToString(":"))
        if (on) Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        return isServiceEnabled(context) == on
    }

    /**
     * Fire OS 7 (Android 9) holds back app launches for 5 s after Home is pressed. Launches
     * that AlarmManager delivers aren't held back, but alarms are themselves delayed by
     * "min_futurity" (5 s) unless it is set to 0.
     */
    fun prepareLaunchPath(context: Context) {
        if (Build.VERSION.SDK_INT > 28 || !canSelfEnable(context)) return
        runCatching {
            val resolver = context.contentResolver
            val key = "alarm_manager_constants"
            val current = Settings.Global.getString(resolver, key).orEmpty()
            if (current.split(',').any { it.trim() == "min_futurity=0" }) return
            val others = current.split(',').map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("min_futurity=") }
            Settings.Global.putString(resolver, key, (others + "min_futurity=0").joinToString(","))
            Diagnostics.log("已缩短系统闹钟最小延迟，Home 键可立即切回")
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
