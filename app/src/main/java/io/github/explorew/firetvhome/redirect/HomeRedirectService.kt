package io.github.explorew.firetvhome.redirect

import android.accessibilityservice.AccessibilityService
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat
import io.github.explorew.firetvhome.MainActivity
import io.github.explorew.firetvhome.core.HomeWindowMatcher
import io.github.explorew.firetvhome.data.Diagnostics
import io.github.explorew.firetvhome.data.Prefs
import java.lang.ref.WeakReference

/**
 * Fire OS will not let a third-party app become the Home app, so this service watches for
 * Amazon's home screen coming to the front and immediately brings FireTV Home back on top.
 * Accessibility events are restricted to window-state changes in Amazon's launcher.
 * On TVs where Inputs shares its activity, a system Home signal disambiguates the two.
 * No screen content, key filtering or polling is needed.
 *
 * Where the system lets a bound accessibility service bring its app to the front directly
 * (Fire OS 14 does), that is all it does: no extra drawing, no flash. If FireTV Home isn't
 * on screen shortly after, it falls back to laying a plain cover over Amazon's home (an
 * accessibility overlay, no extra permission) and trying again: on Android 10+ an app with
 * a visible window may always come to the front. The cover lifts as soon as FireTV Home is
 * showing, or after a short timeout.
 */
class HomeRedirectService : AccessibilityService() {
    private lateinit var prefs: Prefs
    private val main = Handler(Looper.getMainLooper())
    private var lastLaunchAt = 0L
    private var cover: View? = null
    private val removeCover = Runnable { hideCover() }
    private var homeKey: HomeKeyGate? = null
    private val homeFallback = Runnable {
        // Pressing Home from the Inputs tab can reuse the window without a new event.
        if (homeKey?.consume(SystemClock.elapsedRealtime()) == true) handleHome()
    }

    @Suppress("DEPRECATION") // We only receive the system broadcast. Never send it.
    private val homeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_CLOSE_SYSTEM_DIALOGS || !canLaunch()) return
            if (homeKey?.arm(intent.getStringExtra("reason"), SystemClock.elapsedRealtime()) != true) return
            main.removeCallbacks(homeFallback)
            main.postDelayed(homeFallback, 320)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = Prefs(this)
        instance = WeakReference(this)
        observeHomeKeyIfNeeded()
        Diagnostics.log("主页接管服务已启动")
        returnAfterUpdateIfNeeded()
        launchAfterBootIfNeeded()
    }

    @Suppress("DEPRECATION")
    private fun observeHomeKeyIfNeeded() {
        if (homeKey != null) return
        try {
            val pkg = HomeWindowMatcher.AMAZON_LAUNCHER
            val inputs = Intent("com.amazon.tv.action.NAVIGATE_TO_INPUTS").setPackage(pkg)
                .resolveActivity(packageManager) ?: return
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .setPackage(pkg).resolveActivity(packageManager)
            if (inputs != home) return
            ContextCompat.registerReceiver(
                this, homeReceiver, IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            homeKey = HomeKeyGate()
            Diagnostics.log("输入源与主页共用窗口，按 Home 键时接管")
        } catch (_: RuntimeException) {
            Diagnostics.log("无法确认系统 Home 信号，继续使用窗口识别")
        }
    }

    /** The stock home window may have appeared while the installer was replacing us. */
    private fun returnAfterUpdateIfNeeded() {
        val shouldReturn = updateReturn.consume(
            now = System.currentTimeMillis(),
            alreadyLaunched = lastHomeShownAt != 0L || lastLaunchAt != 0L,
        ) {
            canLaunch() && getSystemService(PowerManager::class.java)?.isInteractive == true &&
                getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false &&
                getSystemService(AudioManager::class.java)?.isMusicActive == false
        }
        if (!shouldReturn) return
        lastLaunchAt = SystemClock.elapsedRealtime()
        bringBack("更新后")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString()
        val cls = event.className?.toString()
        val isHome = HomeWindowMatcher.isAmazonHome(pkg, cls) &&
            homeKey?.consume(SystemClock.elapsedRealtime()) != false
        Diagnostics.log("${if (isHome) "→ 接管" else "忽略"}  $pkg / $cls")
        if (isHome) handleHome()
    }

    private fun handleHome() {
        main.removeCallbacks(homeFallback)
        if (!canLaunch()) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastLaunchAt < DEBOUNCE_MS) return
        lastLaunchAt = now
        bringBack("Home 键")
    }

    /** Delayed boot and retry callbacks must respect the same escape hatches as Home. */
    private fun canLaunch(): Boolean {
        if (instance?.get() !== this || !prefs.redirectEnabled) return false
        val now = System.currentTimeMillis()
        if (now < prefs.redirectPausedUntil) return false
        // Crash-loop guard: if FireTV Home crashed moments ago, let Amazon's home stay up
        // instead of relaunching a possibly broken app on every Home press.
        if (now - prefs.lastCrashAt in 0 until CRASH_COOLDOWN_MS) {
            Diagnostics.log("刚发生过崩溃，暂停接管")
            return false
        }
        return true
    }

    /** Fire TV shows Amazon's home after a cold boot; take over once per boot. */
    private fun launchAfterBootIfNeeded() {
        if (!canLaunch()) return
        val uptime = SystemClock.elapsedRealtime()
        if (uptime > BOOT_WINDOW_MS) return
        val bootId = (System.currentTimeMillis() - uptime) / 60_000
        if (prefs.bootLaunchedFor == bootId) return
        prefs.bootLaunchedFor = bootId
        // The launcher's window event can win this race. Avoid a second intent
        // that would reset the user's focus after the home screen already appeared.
        main.postDelayed({ if (lastHomeShownAt == 0L && canLaunch()) bringBack("开机") }, 1_500)
    }

    private fun bringBack(reason: String) {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            .putExtra(MainActivity.EXTRA_FROM_HOME_BUTTON, true)
        if (Build.VERSION.SDK_INT >= 29) {
            val launchedAt = SystemClock.elapsedRealtime()
            start(intent, reason)
            main.postDelayed({
                if (lastHomeShownAt >= launchedAt || !canLaunch()) return@postDelayed
                Diagnostics.log("直接切回没有成功，改用遮罩再试")
                // Retry once the cover has been drawn: from then on the app counts as visible.
                if (showCover()) main.postDelayed({
                    if (lastHomeShownAt < launchedAt && canLaunch()) {
                        start(intent, "$reason·重试")
                    } else {
                        hideCover()
                    }
                }, 120)
            }, FALLBACK_AFTER_MS)
        } else {
            // Android 9 and older hold direct launches for 5 s after Home; a launch that
            // AlarmManager delivers is not held (see RedirectControl.prepareLaunchPath).
            val alarm = getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            val pending = PendingIntent.getActivity(
                this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            if (alarm != null) {
                // Due immediately; with min_futurity=0 an inexact alarm fires at once too.
                alarm.set(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime(), pending)
                Diagnostics.log("切回主页（$reason）")
            } else {
                start(intent, reason)
            }
        }
    }

    private fun start(intent: Intent, reason: String) {
        try {
            startActivity(intent)
            Diagnostics.log("切回主页（$reason）")
        } catch (e: RuntimeException) {
            Diagnostics.log("切回主页失败：${e.message}")
        }
    }

    private fun showCover(): Boolean {
        if (cover != null) {
            main.removeCallbacks(removeCover)
            main.postDelayed(removeCover, COVER_TIMEOUT_MS)
            return true
        }
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return false
        val view = View(this).apply { setBackgroundColor(COVER_COLOR) }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.OPAQUE,
        )
        return try {
            wm.addView(view, params)
            cover = view
            main.postDelayed(removeCover, COVER_TIMEOUT_MS)
            true
        } catch (e: RuntimeException) {
            Diagnostics.log("无法显示过渡遮罩：${e.message}")
            false
        }
    }

    private fun hideCover() {
        main.removeCallbacks(removeCover)
        val view = cover ?: return
        cover = null
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        runCatching { wm.removeView(view) }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        release()
        Diagnostics.log("主页接管服务被系统停止")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    private fun release() {
        if (homeKey != null) {
            homeKey = null
            unregisterReceiver(homeReceiver)
        }
        hideCover()
        main.removeCallbacksAndMessages(null)
        if (instance?.get() === this) instance = null
    }

    companion object {
        private const val DEBOUNCE_MS = 600L
        private const val CRASH_COOLDOWN_MS = 2 * 60 * 1000L
        private const val COVER_TIMEOUT_MS = 2_500L
        private const val FALLBACK_AFTER_MS = 700L
        private const val BOOT_WINDOW_MS = 4 * 60 * 1000L
        private const val COVER_COLOR = 0xFF0B0D12.toInt()

        @Volatile private var instance: WeakReference<HomeRedirectService>? = null
        @Volatile private var lastHomeShownAt = 0L
        private val updateReturn = UpdateReturn()

        /** Called on the main thread only after an update interrupted our own foreground process. */
        internal fun onForegroundUpdate(exitAt: Long) {
            updateReturn.request(exitAt)
            instance?.get()?.returnAfterUpdateIfNeeded()
        }

        val isConnected: Boolean get() = instance?.get() != null

        /** Called when FireTV Home is on screen: lift the cover once our first frame is up. */
        fun onHomeShown() {
            lastHomeShownAt = SystemClock.elapsedRealtime()
            val service = instance?.get() ?: return
            if (service.cover == null) return
            service.main.postDelayed({ service.hideCover() }, 90)
        }
    }
}
