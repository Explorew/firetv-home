package io.github.explorew.firetvhome.redirect

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Re-arms the Home-button service after a reboot (some Fire OS builds clear it) and after
 * an update (Android always takes a force-stopped app's service off the list).
 */
class TakeoverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reason = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> "开机"
            Intent.ACTION_MY_PACKAGE_REPLACED -> "更新后"
            else -> return
        }
        val pending = goAsync()
        val app = context.applicationContext
        val updated = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        scope.launch {
            try {
                if (updated) restoreForegroundUpdate(app)
                RedirectControl.rearm(app, reason, force = true)
            } finally {
                pending.finish()
            }
        }
    }

    // Android 14 distinguishes a package update from a force-stop. Inspect only
    // our own last exit. If that evidence is missing, just re-arm as usual.
    private suspend fun restoreForegroundUpdate(context: Context) {
        if (Build.VERSION.SDK_INT < 34) return
        val exit = try {
            val manager = context.getSystemService(ActivityManager::class.java) ?: return
            manager.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull()
        } catch (_: RuntimeException) {
            null
        } ?: return
        if (exit.processName != context.packageName || exit.reason != ApplicationExitInfo.REASON_PACKAGE_UPDATED) return
        if (exit.importance != ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) return
        withContext(Dispatchers.Main.immediate) {
            HomeRedirectService.onForegroundUpdate(exit.timestamp)
        }
    }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}
