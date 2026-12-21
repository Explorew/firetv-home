package io.github.explorew.firetvhome

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.activity.result.contract.ActivityResultContracts
import io.github.explorew.firetvhome.emby.PlayerStream
import io.github.explorew.firetvhome.emby.Playable
import io.github.explorew.firetvhome.emby.PlayRequest
import io.github.explorew.firetvhome.emby.Version
import io.github.explorew.firetvhome.emby.VideoPlayer
import io.github.explorew.firetvhome.core.BrowsePosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

    private var formats = "idle"
    private var stream: PlayerStream? = null
    private var lastPlayer = "idle"
    private var onViMuReturn: ((Int, Int) -> Unit)? = null
    private val external = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val ms = result.data?.getIntExtra("position", -1) ?: -1
        // ViMu uses 0 for an interruption, 1 for completion and 4 for failure.
        // The active detail may resume this file in memory. Never persist a URL or update Emby.
        val summary = if (result.data?.action == "net.gtvbox.videoplayer.result") {
            onViMuReturn?.invoke(result.resultCode, ms)
            val duration = result.data?.getIntExtra("duration", -1) ?: -1
            "vimu=${result.resultCode} ms=$ms duration=$duration"
        } else "returned=${result.resultCode == RESULT_OK} ms=$ms"
        lastPlayer = "$summary " + stream?.stats().orEmpty()
        stopStream()
    }

    private fun stopStream() {
        onViMuReturn = null
        stream?.close()
        stream = null
    }

    internal suspend fun versions(id: String) = withContext(Dispatchers.IO) {
        vm.emby.playback.inspect(id)
    }

    internal suspend fun play(
        item: Playable, choice: Version, request: PlayRequest, position: BrowsePosition?,
        onReturn: ((Int, Int) -> Unit)? = null,
    ) {
        val open = withContext(Dispatchers.IO) { vm.emby.playback.prepare(item, choice, request.subtitleIndex) }
        check(hasWindowFocus() && lifecycle.currentState == Lifecycle.State.RESUMED)
        stopStream()
        val live = open()
        stream = live
        try {
            val view = Intent(Intent.ACTION_VIEW)
                .setDataAndType(android.net.Uri.parse(live.address), choice.mime)
            val pkg = request.player.packageName
            when (request.player) {
                // Kodi's splash activity can return early. Close its relay on resume.
                VideoPlayer.KODI -> startActivity(view.setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                VideoPlayer.VIMU -> {
                    // https://vimu.tv/player-api/ — milliseconds and a single SRT URL.
                    view.setPackage(pkg)
                        .putExtra("forcename", "原片播放")
                        .putExtra("startfrom", request.startMs)
                        .putExtra("forceresume", false)
                    live.sub?.let { view.putExtra("forcedsrt", it) }
                    onViMuReturn = onReturn
                    external.launch(view)
                }
                VideoPlayer.JUST -> {
                    view.setClassName(pkg, "$pkg.PlayerActivity")
                        .putExtra("title", "原片播放")
                        .putExtra("position", request.startMs)
                        .putExtra("return_result", true)
                    live.sub?.let {
                        val uris = arrayOf(android.net.Uri.parse(it))
                        view.putExtra("subs", uris)
                        view.putExtra("subs.enable", uris)
                        view.putExtra("subs.name", arrayOf("外挂字幕 · SRT"))
                    }
                    external.launch(view)
                }
            }
            lastPlayer = "launched"
            vm.openingDetails(position)
        } catch (e: Exception) {
            stopStream()
            throw e
        }
    }

    // Explicit ADB diagnostics only. No titles, provider IDs, user data or routine log output.
    override fun dump(prefix: String, fd: FileDescriptor?, writer: PrintWriter, args: Array<String>?) {
        if (args?.contains("--player-status") == true) {
            writer.println(prefix + "player " + (stream?.stats() ?: lastPlayer))
            return
        }
        if (args?.contains("--video-formats") == true) {
            val offset = args.getOrNull(args.indexOf("--video-formats") + 1)?.toIntOrNull()
            if (offset != null && offset in 0..240 && formats != "pending" && hasWindowFocus()) {
                val sample = vm.discovery.formatSample(offset)
                formats = "pending"
                lifecycleScope.launch {
                    formats = withContext(Dispatchers.IO) {
                        runCatching { vm.emby.playback.formats(sample) }.getOrDefault("unavailable")
                    }
                }
            }
            formats.lines().forEach { writer.println(prefix + "formats " + it) }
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
        if (stream != null) lastPlayer = "resumed " + stream?.stats().orEmpty()
        stopStream()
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
        stopStream()
        runCatching { unregisterReceiver(packageChanges) }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_FROM_HOME_BUTTON = "from_home_button"
        private const val PUSH_POLL_MS = 60_000L
    }
}
