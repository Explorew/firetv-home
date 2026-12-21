package io.github.explorew.firetvhome.ui

import android.view.KeyEvent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.Paparazzi
import io.github.explorew.firetvhome.HomeState
import io.github.explorew.firetvhome.MediaRow
import io.github.explorew.firetvhome.RowKind
import io.github.explorew.firetvhome.core.BrowsePosition
import io.github.explorew.firetvhome.emby.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class DetailNavigationTest {
    @get:Rule val paparazzi = Paparazzi(deviceConfig = app.cash.paparazzi.DeviceConfig.PIXEL_5.copy(
        screenWidth = 1920, screenHeight = 1080, density = com.android.resources.Density.XHIGH,
        orientation = com.android.resources.ScreenOrientation.LANDSCAPE, softButtons = false,
    ))

    @Test fun returningAfterEpisodeChangeRestoresTheOriginalContinueCard() {
        val nav = DetailNavigation()
        val unavailable = object : HomeActions by WalkthroughTest.FakeActions {
            override fun openItem(item: EmbyItem, position: BrowsePosition?) = false
        }
        val queue = MediaRow(RowKind.QUEUE, "待看", listOf(EmbyItem("q", "极昼", "Movie")))
        val episodes = (1..3).map { EmbyItem("e$it", "剧集 $it", "Episode", seriesId = "s$it") }
        val row = MediaRow(RowKind.RESUME, "接着看", episodes)
        val rows = mutableStateOf(listOf(queue, row))
        val selected = mutableListOf<String?>()
        val view = ComposeView(paparazzi.context)
        val overlay = FocusRequester()
        view.setContent {
            val focus = LocalFocusManager.current
            val owner = LocalView.current
            FireTvHomeTheme {
                CompositionLocalProvider(LocalDetails provides nav, LocalPreviewImages provides emptyMap()) {
                    Box {
                        HomeScreen(HomeState(loggedIn = true, rows = rows.value, appsLoaded = true),
                            unavailable, {}, {}, {}, {})
                        if (nav.visible) {
                            Box(Modifier.size(40.dp).focusRequester(overlay).focusable())
                            LaunchedEffect(Unit) { overlay.requestFocus() }
                        }
                    }
                }
            }
            LaunchedEffect(Unit) {
                suspend fun frames(n: Int = 4) { repeat(n) { withFrameNanos { } } }
                suspend fun open() {
                    owner.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
                    owner.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
                    frames()
                    selected.add(nav.current?.position?.itemId)
                }
                frames()
                focus.moveFocus(FocusDirection.Down)
                frames(7)
                focus.moveFocus(FocusDirection.Right)
                frames()
                open()
                nav.current?.selectEpisode(episodes.last())
                // The original requester disappears while the underlying library refreshes.
                rows.value = listOf(queue)
                frames()
                rows.value = listOf(queue, row)
                frames()
                nav.current = null
                frames(8)
                open()
            }
        }
        paparazzi.gif(view, end = 2200, fps = 20)
        assertEquals(listOf("e2", "e2"), selected)
    }

    @Test fun shortPressHandsTheFocusedTitleToEmbyWithoutOpeningLocalDetails() {
        val nav = DetailNavigation()
        val movie = EmbyItem("movie", "极昼", "Movie")
        val row = MediaRow(RowKind.QUEUE, "待看", listOf(movie))
        val opened = mutableListOf<BrowsePosition?>()
        val client = object : HomeActions by WalkthroughTest.FakeActions {
            override fun openItem(item: EmbyItem, position: BrowsePosition?): Boolean {
                opened.add(position)
                return true
            }
        }
        val view = ComposeView(paparazzi.context)
        view.setContent {
            val owner = LocalView.current
            FireTvHomeTheme {
                CompositionLocalProvider(LocalDetails provides nav, LocalPreviewImages provides emptyMap()) {
                    HomeScreen(HomeState(loggedIn = true, rows = listOf(row), appsLoaded = true),
                        client, {}, {}, {}, {})
                }
            }
            LaunchedEffect(Unit) {
                repeat(5) { withFrameNanos { } }
                owner.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
                owner.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
            }
        }
        paparazzi.gif(view, end = 700, fps = 20)
        assertEquals(listOf(BrowsePosition(movie.id, 0, 0, "queue")), opened)
        assertEquals(null, nav.current)
    }

    @Test fun detailNavigation() {
        val movie = EmbyItem("sample", "极昼", "Movie")
        fun file(id: String) = Version(Json.parseToJsonElement("""{"Id":"$id","Container":"mkv"}""").jsonObject)
        val results = mutableListOf<String?>()
        val view = ComposeView(paparazzi.context)
        view.setContent {
            val state = androidx.compose.runtime.remember {
                DetailState(movie).apply {
                    selectPlayer(VideoPlayer.VIMU)
                    loaded(Playable("", "", movie.id, listOf(file("one"), file("two")), 71000))
                }
            }
            val focus = LocalFocusManager.current
            val owner = LocalView.current
            FireTvHomeTheme { DetailScreen(state, WalkthroughTest.FakeActions, false, {}, {}) }
            LaunchedEffect(Unit) {
                suspend fun frames() { repeat(2) { withFrameNanos { } } }
                suspend fun press() {
                    owner.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
                    owner.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
                    frames()
                    results.add(state.panel?.name ?: state.version?.key)
                }
                frames()
                focus.moveFocus(FocusDirection.Up)
                frames()
                press()
                focus.moveFocus(FocusDirection.Down)
                frames()
                press()
                focus.moveFocus(FocusDirection.Up)
                focus.moveFocus(FocusDirection.Right)
                frames()
                press()
                state.back { }
                frames()
                focus.moveFocus(FocusDirection.Up)
                repeat(2) { focus.moveFocus(FocusDirection.Right) }
                frames()
                press()
                state.back { }
                frames()
                press()
                results.add(state.pending?.startMs?.toString())
            }
        }
        paparazzi.gif(view, end = 1500, fps = 20)
        assertEquals(listOf("VERSION", "two", "AUDIO", "SUBTITLE", "two", "71000"), results)
    }
}
