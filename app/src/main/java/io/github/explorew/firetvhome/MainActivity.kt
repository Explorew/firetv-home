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

    private val externalCheck = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        vm.emby.sourceCheck.returned(
            result.resultCode == RESULT_OK, result.data?.getIntExtra("position", -1) ?: -1,
        )
    }

    // Explicit ADB diagnostics only. No titles, provider IDs, user data or routine log output.
    override fun dump(prefix: String, fd: FileDescriptor?, writer: PrintWriter, args: Array<String>?) {
        if (args?.contains("--source-check") == true) {
            val command = args.drop(args.indexOf("--source-check") + 1)
            val state = vm.emby.sourceCheck.run(command) { address, mime, sub, start ->
                check(hasWindowFocus() && lifecycle.currentState == Lifecycle.State.RESUMED)
                val view = Intent(Intent.ACTION_VIEW)
                    .setClassName("com.brouken.player", "com.brouken.player.PlayerActivity")
                    .setDataAndType(android.net.Uri.parse(address), mime)
                    .putExtra("title", "播放测试")
                    .putExtra("position", start)
                    .putExtra("return_result", true)
                if (sub != null) {
                    val uris = arrayOf(android.net.Uri.parse(sub))
                    view.putExtra("subs", uris)
                    view.putExtra("subs.enable", uris)
                    view.putExtra("subs.name", arrayOf("测试字幕"))
                }
                externalCheck.launch(view)
            }
            writer.println(prefix + "source-test " + state)
            return
        }
        if (args?.contains("--detail-sources") == true) {
            writer.println(prefix + vm.discovery.detailSources())
            return
        }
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
        val position = vm.recoverDetails()
        if (position != null) android.util.Log.d("DetailReturn", "restore saved position")
        setContent {
            FireTvHomeTheme {
                AppRoot(vm = vm, homeSignal = homeSignal.intValue, position = position)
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
        // Emby is a separate task. Keep the live composition on the first Home back.
        // A subsequent press inside this activity still takes the normal returnToHome path.
        val home = intent.getBooleanExtra(EXTRA_FROM_HOME_BUTTON, false) || intent.hasCategory(Intent.CATEGORY_HOME)
        if (home && vm.returningFromDetails) {
            android.util.Log.d("DetailReturn", "keep current page")
            return
        }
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
