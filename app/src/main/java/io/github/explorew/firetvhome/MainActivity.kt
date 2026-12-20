package io.github.explorew.firetvhome

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.mutableIntStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.explorew.firetvhome.redirect.HomeRedirectService
import io.github.explorew.firetvhome.redirect.RedirectControl
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.explorew.firetvhome.ui.AppRoot
import io.github.explorew.firetvhome.ui.FireTvHomeTheme
import java.io.FileDescriptor
import java.io.PrintWriter

class MainActivity : ComponentActivity() {
    private val vm: HomeViewModel by viewModels()

    /** Bumped whenever Home is pressed so the UI returns to the home screen. */
    private val homeSignal = mutableIntStateOf(0)

    // Explicit ADB diagnostics only. No titles, provider IDs, user data or routine log output.
    override fun dump(prefix: String, fd: FileDescriptor?, writer: PrintWriter, args: Array<String>?) {
        if (args?.contains("--chart-gaps") != true) {
            super.dump(prefix, fd, writer, args)
            return
        }
        vm.discovery.chartGaps().forEach { writer.println(prefix + it) }
    }

    private val packageChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            vm.refreshApps(force = false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            FireTvHomeTheme {
                AppRoot(vm = vm, homeSignal = homeSignal.intValue)
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(this, packageChanges, filter, ContextCompat.RECEIVER_EXPORTED)
        // New pushes arrive while the home screen is in front; nothing runs once it's left.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    delay(PUSH_POLL_MS)
                    vm.syncPush()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        returnToHome()
    }

    internal fun returnToHome() {
        vm.enterHome()
        homeSignal.intValue++
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        vm.recordInteraction()
    }

    override fun onResume() {
        super.onResume()
        vm.onResume()
        HomeRedirectService.onHomeShown(this)
        lifecycleScope.launch { RedirectControl.rearm(applicationContext, "回到主页") }
    }

    override fun onPause() {
        vm.onPause()
        HomeRedirectService.onHomeHidden(this)
        super.onPause()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(packageChanges) }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_FROM_HOME_BUTTON = "from_home_button"
        private const val PUSH_POLL_MS = 60_000L
    }
}
