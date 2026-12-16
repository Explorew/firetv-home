package io.github.explorew.firetvhome.redirect

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import io.github.explorew.firetvhome.MainActivity
import io.github.explorew.firetvhome.core.HomeWindowMatcher
import io.github.explorew.firetvhome.data.Diagnostics
import io.github.explorew.firetvhome.data.Prefs

/**
 * Fire OS will not let a third-party app become the Home app, so this service
 * watches for Amazon's home screen coming to the front and immediately brings
 * FireTV Home back on top. It receives only window-state events from Amazon's
 * launcher package (see res/xml/home_redirect_service.xml) and does no polling.
 */
class HomeRedirectService : AccessibilityService() {
    private lateinit var prefs: Prefs
    private var lastLaunchAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = Prefs(this)
        Diagnostics.log("主页接管服务已启动")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString()
        val cls = event.className?.toString()
        val isHome = HomeWindowMatcher.isAmazonHome(pkg, cls)
        Diagnostics.log("${if (isHome) "→ 接管" else "忽略"}  $pkg / $cls")
        if (!isHome || !::prefs.isInitialized) return
        if (!prefs.redirectEnabled) return
        if (System.currentTimeMillis() < prefs.redirectPausedUntil) return
        // Crash-loop guard: if FireTV Home crashed moments ago, let Amazon's home stay up
        // instead of relaunching a possibly broken app on every Home press.
        if (System.currentTimeMillis() - prefs.lastCrashAt in 0 until CRASH_COOLDOWN_MS) {
            Diagnostics.log("刚发生过崩溃，暂停接管")
            return
        }

        val now = SystemClock.elapsedRealtime()
        if (now - lastLaunchAt < DEBOUNCE_MS) return
        lastLaunchAt = now
        try {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    .putExtra(MainActivity.EXTRA_FROM_HOME_BUTTON, true),
            )
        } catch (e: RuntimeException) {
            Diagnostics.log("切回主页失败：${e.message}")
        }
    }

    override fun onInterrupt() = Unit

    private companion object {
        const val DEBOUNCE_MS = 600L
        const val CRASH_COOLDOWN_MS = 2 * 60 * 1000L
    }
}
