package io.github.explorew.firetvhome.redirect

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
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
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat
import io.github.explorew.firetvhome.MainActivity
import io.github.explorew.firetvhome.core.HomeWindowMatcher
import io.github.explorew.firetvhome.data.Diagnostics
import io.github.explorew.firetvhome.data.Prefs
import java.lang.ref.WeakReference

/**
 * Direct Home is opt-in. Never process or retain any other key. Window matching and
 * the system Home signal still work on firmware that never delivers the key.
 * No polling or screen content. The fallback cover cannot consume remote input.
 */
class HomeRedirectService : AccessibilityService() {
    private lateinit var prefs: Prefs
    private val main = Handler(Looper.getMainLooper())
    private var lastLaunchAt = 0L
    private var cover: View? = null
    private val removeCover = Runnable { hideCover() }
    private val longPressMs = ViewConfiguration.getLongPressTimeout().toLong()
    private val press = DirectHomePress(longPressMs)
    private var filtering = false
    private var directFailed = false
    private val resumeFilter = Runnable { refreshFilter() }
    private val longPress = Runnable {
        if (press.timeout(SystemClock.uptimeMillis(), canIntercept()) == DirectHomePress.Action.LONG) {
            openQuickSettings()
        }
    }
    private var homeKey: HomeKeyGate? = null
    private val homeFallback = Runnable {
        homeKey?.onTimeout(SystemClock.elapsedRealtime())?.let(::applyHomeAction)
    }

    @Suppress("DEPRECATION") // We only receive the system broadcast. Never send it.
    private val homeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_CLOSE_SYSTEM_DIALOGS || !canLaunch()) return
            homeKey?.onSignal(intent.getStringExtra("reason"), SystemClock.elapsedRealtime())
                ?.let(::applyHomeAction)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = Prefs(this)
        instance = WeakReference(this)
        observeHomeKeyIfNeeded()
        refreshFilter()
        Diagnostics.log("主页接管服务已启动")
        returnAfterUpdateIfNeeded()
        launchAfterBootIfNeeded()
    }

    private fun refreshFilter() {
        main.removeCallbacks(resumeFilter)
        val pause = prefs.redirectPausedUntil - System.currentTimeMillis()
        val wanted = supportsDirectHome && prefs.directHome && prefs.redirectEnabled && !directFailed
        if (wanted && pause > 0) main.postDelayed(resumeFilter, pause)
        val enable = wanted && pause <= 0
        if (enable == filtering) return
        main.removeCallbacks(longPress)
        press.reset()
        filtering = false
        try {
            val info = serviceInfo ?: return
            val flag = AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
            info.flags = if (enable) info.flags or flag else info.flags and flag.inv()
            serviceInfo = info
            filtering = enable
        } catch (_: RuntimeException) {
            Diagnostics.log("按键服务不可用，使用窗口接管")
        }
    }

    private fun canIntercept(): Boolean =
        filtering && prefs.directHome && canLaunch() &&
            getSystemService(PowerManager::class.java)?.isInteractive == true &&
            getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_HOME || !filtering) return false
        val action = when (event.action) {
            KeyEvent.ACTION_DOWN -> press.down(event.downTime, event.repeatCount != 0, canIntercept())
            KeyEvent.ACTION_UP -> press.up(event.downTime, event.eventTime, event.isCanceled, canIntercept())
            else -> return false
        }
        if (action == DirectHomePress.Action.PASS) return false
        if (event.action == KeyEvent.ACTION_UP) main.removeCallbacks(longPress)
        when (action) {
            DirectHomePress.Action.ARM -> {
                main.removeCallbacks(longPress)
                main.postAtTime(longPress, event.downTime + longPressMs)
            }
            DirectHomePress.Action.SHORT -> returnDirectly()
            DirectHomePress.Action.LONG -> openQuickSettings()
            else -> Unit
        }
        return true
    }

    private fun returnDirectly() {
        main.removeCallbacks(homeFallback)
        homeKey?.reset()
        hideCover()
        val activity = resumed?.get()
        if (activity != null && activity.hasWindowFocus() && !activity.isFinishing) {
            activity.returnToHome()
            return
        }
        lastLaunchAt = SystemClock.elapsedRealtime()
        bringBack("直接返回", direct = true)
    }

    private fun openQuickSettings() {
        // The framework never saw the down event. Forwarding just the up cannot restore
        // its long-press gesture, so use the public action instead.
        if (runCatching { performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS) }.getOrDefault(false)) return
        try {
            startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: RuntimeException) {
            Diagnostics.log("无法打开系统设置")
        }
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
            // Request earlier delivery where supported. The gate also handles
            // late delivery, and the receiver never aborts the broadcast.
            val filter = IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS).apply {
                priority = IntentFilter.SYSTEM_HIGH_PRIORITY - 1
            }
            ContextCompat.registerReceiver(
                this, homeReceiver, filter,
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
        if (!HomeWindowMatcher.isAmazonHome(pkg, cls) || !canLaunch()) {
            Diagnostics.log("忽略  $pkg / $cls")
            return
        }
        val gate = homeKey
        if (gate == null) handleHome() else applyHomeAction(gate.onWindow(SystemClock.elapsedRealtime()))
    }

    private fun applyHomeAction(action: HomeKeyGate.Action) {
        when (action) {
            HomeKeyGate.Action.NONE -> Unit
            // With the direct path, an unconfirmed shared window is usually Inputs.
            HomeKeyGate.Action.COVER_WINDOW -> if (!filtering) showCover(HomeKeyGate.INPUT_COVER_MS)
            HomeKeyGate.Action.WAIT_FOR_WINDOW -> {
                showCover(HomeKeyGate.INPUT_COVER_MS)
                main.removeCallbacks(homeFallback)
                main.postDelayed(homeFallback, HomeKeyGate.WINDOW_WAIT_MS)
            }
            HomeKeyGate.Action.RETURN_HOME -> handleHome()
        }
    }

    private fun handleHome() {
        main.removeCallbacks(homeFallback)
        if (!canLaunch()) {
            hideCover()
            return
        }
        val now = SystemClock.elapsedRealtime()
        // Shared windows already consume exactly one signal per press.
        if (homeKey == null && now - lastLaunchAt < DEBOUNCE_MS) return
        lastLaunchAt = now
        if (homeKey != null) showCover()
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

    private fun bringBack(reason: String, direct: Boolean = false) {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            .putExtra(MainActivity.EXTRA_FROM_HOME_BUTTON, true)
        if (Build.VERSION.SDK_INT >= 29) {
            val launchedAt = SystemClock.elapsedRealtime()
            if (direct) intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            start(intent, reason)
            main.postDelayed({
                if (lastHomeShownAt >= launchedAt || lastLaunchAt > launchedAt || !canLaunch()) return@postDelayed
                if (direct) {
                    // A background launch can be silently refused. Never swallow subsequent
                    // Home presses if this TV needs the system transition to bring us back.
                    directFailed = true
                    refreshFilter()
                }
                Diagnostics.log("直接切回没有成功，改用遮罩再试")
                // Retry once the cover has been drawn: from then on the app counts as visible.
                if (showCover()) main.postDelayed({
                    if (lastHomeShownAt < launchedAt && lastLaunchAt <= launchedAt && canLaunch()) {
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

    private fun showCover(timeoutMs: Long = COVER_TIMEOUT_MS): Boolean {
        if (cover != null) {
            main.removeCallbacks(removeCover)
            main.postDelayed(removeCover, timeoutMs)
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
            main.postDelayed(removeCover, timeoutMs)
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
        filtering = false
        press.reset()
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
        private const val COVER_COLOR = 0xFF000000.toInt()

        @Volatile private var instance: WeakReference<HomeRedirectService>? = null
        private var resumed: WeakReference<MainActivity>? = null
        @Volatile private var lastHomeShownAt = 0L
        private val updateReturn = UpdateReturn()

        /** Called on the main thread only after an update interrupted our own foreground process. */
        internal fun onForegroundUpdate(exitAt: Long) {
            updateReturn.request(exitAt)
            instance?.get()?.returnAfterUpdateIfNeeded()
        }

        val isConnected: Boolean get() = instance?.get() != null
        val supportsDirectHome: Boolean get() = Build.VERSION.SDK_INT >= 29
        val directActive: Boolean get() = instance?.get()?.filtering == true

        /** Main-thread setting changes take effect without restarting the service. */
        fun onSettingsChanged() {
            val service = instance?.get() ?: return
            service.directFailed = false
            service.refreshFilter()
            if (!service.canLaunch()) {
                service.main.removeCallbacks(service.homeFallback)
                service.homeKey?.reset()
                service.hideCover()
            }
        }

        fun onHomeHidden(activity: MainActivity) {
            if (resumed?.get() === activity) resumed = null
        }

        fun onHomeShown(activity: MainActivity) {
            resumed = WeakReference(activity)
            lastHomeShownAt = SystemClock.elapsedRealtime()
            val service = instance?.get() ?: return
            if (service.cover == null) return
            service.main.removeCallbacks(service.removeCover)
            service.main.postDelayed(service.removeCover, 60)
        }
    }
}
