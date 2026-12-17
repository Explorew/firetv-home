package io.github.explorew.firetvhome.redirect

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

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
        scope.launch {
            try {
                RedirectControl.rearm(app, reason, force = true)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}
