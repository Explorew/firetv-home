package io.github.explorew.firetvhome.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.Paparazzi
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class RowFocusTest {
    @get:Rule val paparazzi = Paparazzi()

    @Test fun rowRestoresTheSameCard() = returnToRow(removeSecond = false, expected = 2)

    @Test fun refreshedRowFallsBackWhenTheCardIsGone() = returnToRow(removeSecond = true, expected = 1)

    // Enter on the second card, move to another row and come back via the first
    // card. In Compose 1.7.6, focusRestorer releases a disposed item's handle
    // again on re-entry. Drive actual focus events, not the preview focus ring.
    private fun returnToRow(removeSecond: Boolean, expected: Int) {
        val first = FocusRequester()
        val second = FocusRequester()
        val other = FocusRequester()
        val order = mutableListOf<Int>()
        val view = ComposeView(paparazzi.context)
        view.setContent {
            var cards by remember { mutableStateOf(listOf(1, 2)) }
            FireTvHomeTheme {
                Column {
                    CardRow("影单", null, 4.dp) {
                        items(cards, key = { it }) { id ->
                            val requester = if (id == 2) second else first
                            Box(Modifier.size(40.dp)
                                .focusRequester(requester)
                                .onFocusChanged { if (it.isFocused) order.add(id) }
                                .focusable())
                        }
                    }
                    Box(Modifier.size(40.dp)
                        .focusRequester(other)
                        .onFocusChanged { if (it.isFocused) order.add(0) }
                        .focusable())
                }
            }
            LaunchedEffect(Unit) {
                withFrameNanos { }
                second.requestFocus()
                withFrameNanos { }
                other.requestFocus()
                withFrameNanos { }
                if (removeSecond) cards = listOf(1)
                repeat(3) { withFrameNanos { } }
                first.requestFocus()
            }
        }
        paparazzi.gif(view, end = 500, fps = 20)
        assertEquals(listOf(2, 0, expected), order)
    }
}
