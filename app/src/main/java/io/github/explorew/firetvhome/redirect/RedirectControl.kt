package io.github.explorew.firetvhome.redirect

import android.Manifest
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import io.github.explorew.firetvhome.core.HomeWindowMatcher
import io.github.explorew.firetvhome.data.AppsRepository
import io.github.explorew.firetvhome.data.Diagnostics
import io.github.explorew.firetvhome.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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
    private var lastRearmAt: Long? = null // elapsed realtime, guarded by mutex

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

    /** Use the same connection callback for the settings page and automatic repair. */
    val isServiceRunning: Boolean get() = HomeRedirectService.isConnected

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

    suspend fun enable(context: Context): EnableResult = withContext(Dispatchers.IO) {
        mutex.withLock { recover(context, "手动开启") { true } }
    }

    /** Never queue a second repair behind a slow bind, especially inside a boot receiver. */
    suspend fun rearm(context: Context, reason: String, force: Boolean = false) {
        if (isServiceRunning || !mutex.tryLock()) return
        try {
            withContext(Dispatchers.IO) {
                val prefs = Prefs(context)
                fun wanted() = prefs.redirectEnabled && System.currentTimeMillis() >= prefs.redirectPausedUntil
                if (!wanted() || isServiceRunning) return@withContext
                val now = SystemClock.elapsedRealtime()
                val last = lastRearmAt
                if (!force && last != null && now - last < 20_000) return@withContext
                recover(context, reason, ::wanted)
                lastRearmAt = now
            }
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun recover(context: Context, reason: String, wanted: () -> Boolean): EnableResult {
        val result = try {
            if (!canSelfEnable(context)) {
                EnableResult.NoPermission
            } else {
                // The service runs in this process. Wait for its callback, even if the
                // system's enabled-service list is ahead of it during startup.
                val recovery = HomeRecovery(
                    allowed = wanted,
                    listed = { isServiceEnabled(context) },
                    connected = { isServiceRunning },
                    write = { writeEnabled(context, it) },
                )
                when (recovery.run()) {
                    HomeRecovery.Result.CONNECTED -> EnableResult.Running
                    HomeRecovery.Result.PENDING -> EnableResult.Pending
                    HomeRecovery.Result.STOPPED -> return EnableResult.Rejected("已暂停或关闭接管")
                    HomeRecovery.Result.REVOKED -> if (isRestricted(context)) {
                        EnableResult.Restricted
                    } else {
                        EnableResult.Rejected("系统撤销了这个设置")
                    }
                    HomeRecovery.Result.REJECTED -> EnableResult.Rejected("系统没有保存这个设置")
                }
            }
        } catch (e: SecurityException) {
            EnableResult.Rejected("系统拒绝访问无障碍设置")
        }
        val status = when (result) {
            EnableResult.Running -> "服务已连接"
            EnableResult.Pending -> "设置仍在，重试后服务仍未连接"
            EnableResult.NoPermission -> "没有写设置权限"
            EnableResult.Restricted -> "受限设置未允许，系统已撤销服务"
            is EnableResult.Rejected -> result.reason
        }
        Diagnostics.logHomeRecovery(context, "主页接管（$reason）$status")
        if (result == EnableResult.Running) prepareLaunchPath(context)
        return result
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
        HomeRedirectService.onSettingsChanged()
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .setPackage(HomeWindowMatcher.AMAZON_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return AppsRepository.startSafely(context, intent)
    }
}
