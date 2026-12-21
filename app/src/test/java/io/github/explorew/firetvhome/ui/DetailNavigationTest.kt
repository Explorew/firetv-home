package io.github.explorew.firetvhome.ui

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.focus.FocusDirection
import android.view.KeyEvent
import app.cash.paparazzi.Paparazzi
import org.junit.Test
import org.junit.Rule
import org.junit.Assert.assertEquals
import io.github.explorew.firetvhome.emby.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class DetailNavigationTest {
    @get:Rule val paparazzi = Paparazzi(deviceConfig = app.cash.paparazzi.DeviceConfig.PIXEL_5.copy(
        screenWidth = 1920, screenHeight = 1080, density = com.android.resources.Density.XHIGH,
        orientation = com.android.resources.ScreenOrientation.LANDSCAPE, softButtons = false,
    ))

    @Test fun detailNavigation() {
        val movie = EmbyItem("sample", "极昼", "Movie")
        fun file(id: String) = Version(Json.parseToJsonElement("""{"Id":"$id","Container":"mkv"}""").jsonObject)
        val results = mutableListOf<String?>()
        val view = ComposeView(paparazzi.context)
        view.setContent {
            val state = androidx.compose.runtime.remember {
                DetailState(movie).apply {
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
