package io.github.explorew.firetvhome.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.Paparazzi
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class HomeNavigationTest {
    @get:Rule val paparazzi = Paparazzi()

    @Test fun coldReturnStartsOnDiscoveryAndTheNextHomeGoesHome() {
        val view = ComposeView(paparazzi.context)
        val entries = mutableListOf<Screen>()
        view.setContent {
            var home by remember { mutableIntStateOf(0) }
            AppPages(home, Screen.DISCOVERY) { screen, _ ->
                DisposableEffect(screen) {
                    entries.add(screen)
                    onDispose { }
                }
                Box(Modifier.size(20.dp))
            }
            LaunchedEffect(Unit) {
                repeat(3) { withFrameNanos { } }
                home++
            }
        }
        paparazzi.gif(view, end = 600, fps = 20)
        assertEquals(listOf(Screen.DISCOVERY, Screen.HOME), entries)
    }

    @Test fun homeReturnsFromSearchAndAnotherPressKeepsTheSameComposition() {
        val view = ComposeView(paparazzi.context)
        val entries = mutableListOf<Screen>()
        val visible = mutableSetOf<Screen>()
        val checks = mutableListOf<Set<Screen>>()
        var navigate: ((Screen) -> Unit)? = null
        view.setContent {
            var home by remember { mutableIntStateOf(0) }
            AppPages(home) { screen, go ->
                SideEffect { navigate = go }
                DisposableEffect(screen) {
                    entries.add(screen)
                    visible.add(screen)
                    onDispose { visible.remove(screen) }
                }
                Box(Modifier.size(20.dp))
            }
            LaunchedEffect(Unit) {
                withFrameNanos { }
                navigate!!(Screen.SEARCH)
                repeat(9) { withFrameNanos { } }
                checks.add(visible.toSet())
                home++
                repeat(3) { withFrameNanos { } }
                checks.add(visible.toSet())
                home++
                repeat(3) { withFrameNanos { } }
                checks.add(visible.toSet())
            }
        }
        paparazzi.gif(view, end = 1000, fps = 20)
        assertEquals(listOf(setOf(Screen.SEARCH), setOf(Screen.HOME), setOf(Screen.HOME)), checks)
        assertEquals(listOf(Screen.HOME, Screen.SEARCH, Screen.HOME), entries)
    }
}
