package io.github.explorew.firetvhome.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.Paparazzi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RowFocusTest {
    @get:Rule val paparazzi = Paparazzi()

    @Test fun rowRestoresTheSameCard() = returnToRow(removeSecond = false, expected = 2)

    @Test fun refreshedRowFallsBackWhenTheCardIsGone() = returnToRow(removeSecond = true, expected = 1)

    @Test fun verticalArrowsIgnoreTheRowsPreviousColumn() =
        moveAcrossRows(topWidth = 44, topColumn = 3, bottomCount = 4, down = 3, up = 2)

    @Test fun verticalArrowsCanReturnToEachRowsPreviousCard() =
        moveAcrossRows(topWidth = 44, topColumn = 3, bottomCount = 4, down = 0, up = 3, rememberRow = true)

    @Test fun wideCardsUseTheNearestCenterInsteadOfTheSameIndex() =
        moveAcrossRows(topWidth = 88, topColumn = 1, bottomCount = 4, down = 2, up = 0)

    @Test fun aShortRowStopsAtItsNearestEnd() =
        moveAcrossRows(topWidth = 44, topColumn = 3, bottomCount = 2, down = 1, up = 0)

    @Test fun scrolledRowsUseVisiblePositionsInsteadOfAbsoluteIndexes() =
        moveAcrossRows(topWidth = 44, topColumn = 5, bottomCount = 20, down = 9, up = 4, topFirst = 3, bottomFirst = 7)

    @OptIn(ExperimentalFoundationApi::class)
    @Test fun reversingBeforeOrDuringScrollKeepsTheFocusedRowAligned() {
        val start = FocusRequester()
        val order = mutableListOf<Int>()
        val aligned = mutableListOf<Int?>()
        var inMotion = false
        val view = ComposeView(paparazzi.context)
        view.setContent {
            val manager = LocalFocusManager.current
            val prefetch = remember { HomeRowPrefetch() }
            val state = rememberLazyListState(prefetchStrategy = prefetch)
            val scope = rememberCoroutineScope()
            val alignment = remember { HomeRowAlignment(state, scope, prefetch) }
            CompositionLocalProvider(LocalBringIntoViewSpec provides NoBringIntoView) {
                LazyColumn(
                    state = state,
                    modifier = Modifier.requiredSize(280.dp, 152.dp),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 80.dp),
                ) {
                    items(4, key = { it }) { row ->
                        alignment.RetainPeek(row)
                        CardRow("行$row", null, 8.dp, modifier = Modifier.onFocusChanged {
                            if (it.hasFocus) alignment.align(row)
                        }) {
                            item {
                                Box(Modifier.size(if (row == 0) 88.dp else 44.dp, 56.dp)
                                    .then(if (row == 0) Modifier.focusRequester(start) else Modifier)
                                    .onFocusChanged { if (it.isFocused) order.add(row) }
                                    .focusable())
                            }
                        }
                    }
                }
            }
            LaunchedEffect(Unit) {
                suspend fun checkAlignment() {
                    repeat(8) { withFrameNanos { } }
                    aligned.add(state.layoutInfo.visibleItemsInfo.firstOrNull { it.offset == 0 }?.index)
                }
                withFrameNanos { }
                start.requestFocus()
                withFrameNanos { }
                manager.moveFocus(FocusDirection.Down)
                manager.moveFocus(FocusDirection.Up)
                checkAlignment()
                manager.moveFocus(FocusDirection.Down)
                repeat(3) { withFrameNanos { } }
                inMotion = state.isScrollInProgress && state.firstVisibleItemScrollOffset > 0
                manager.moveFocus(FocusDirection.Up)
                checkAlignment()
                manager.moveFocus(FocusDirection.Down)
                checkAlignment()
            }
        }
        paparazzi.gif(view, end = 1700, fps = 20)
        assertTrue("second reversal must interrupt a real scroll", inMotion)
        assertEquals(listOf(0, 1, 0, 1, 0, 1), order)
        assertEquals(listOf(0, 0, 1), aligned)
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Test fun peekSurvivesReversalAndIsDisposedOnceWhenRemoved() {
        val view = ComposeView(paparazzi.context)
        val events = mutableListOf<String>()
        view.setContent {
            var rows by remember { mutableStateOf(listOf(0, 1, 2, 3)) }
            val prefetch = remember { HomeRowPrefetch() }
            val state = rememberLazyListState(1, prefetchStrategy = prefetch)
            val scope = rememberCoroutineScope()
            val alignment = remember { HomeRowAlignment(state, scope, prefetch) }
            LazyColumn(
                state = state,
                modifier = Modifier.requiredSize(280.dp, 152.dp),
                contentPadding = PaddingValues(top = 8.dp, bottom = 80.dp),
            ) {
                items(rows, key = { it }) { id ->
                    alignment.RetainPeek(id)
                    if (id == 2) DisposableEffect(Unit) {
                        events.add("attach")
                        onDispose { events.add("dispose") }
                    }
                    Box(Modifier.size(240.dp, 104.dp))
                }
            }
            LaunchedEffect(Unit) {
                withFrameNanos { }
                for (target in listOf(0, 1, 0)) {
                    alignment.align(target)
                    repeat(8) { withFrameNanos { } }
                    events.add("at ${state.firstVisibleItemIndex}")
                }
                rows = listOf(0, 1, 3)
                repeat(3) { withFrameNanos { } }
                events.add("removed")
            }
        }
        paparazzi.gif(view, end = 1600, fps = 20)
        assertEquals(listOf("attach", "at 0", "at 1", "at 0", "dispose", "removed"), events)
    }

    private fun moveAcrossRows(
        topWidth: Int,
        topColumn: Int,
        bottomCount: Int,
        down: Int,
        up: Int,
        topFirst: Int = 0,
        bottomFirst: Int = 0,
        rememberRow: Boolean = false,
    ) {
        val entry = FocusRequester()
        val start = FocusRequester()
        val order = mutableListOf<String>()
        val view = ComposeView(paparazzi.context)
        view.setContent {
            val manager = LocalFocusManager.current
            CompositionLocalProvider(LocalRememberRowFocus provides rememberRow) {
                Column {
                    CardRow("上行", null, 8.dp, state = rememberLazyListState(topFirst)) {
                        items(if (topFirst > 0) 20 else topColumn + 1) { i ->
                            Box(Modifier.size(topWidth.dp, 40.dp)
                                .then(if (i == topColumn) Modifier.focusRequester(start) else Modifier)
                                .onFocusChanged { if (it.isFocused) order.add("top$i") }
                                .focusable())
                        }
                    }
                    CardRow("下行", null, 8.dp, state = rememberLazyListState(bottomFirst)) {
                        items(bottomCount) { i ->
                            Box(Modifier.size(44.dp, 40.dp)
                                .then(if (i == bottomFirst) Modifier.focusRequester(entry) else Modifier)
                                .onFocusChanged { if (it.isFocused) order.add("bottom$i") }
                                .focusable())
                        }
                    }
                }
            }
            LaunchedEffect(Unit) {
                withFrameNanos { }
                entry.requestFocus()
                withFrameNanos { }
                start.requestFocus()
                for (direction in listOf(FocusDirection.Down, FocusDirection.Left, FocusDirection.Up)) {
                    withFrameNanos { }
                    manager.moveFocus(direction)
                }
            }
        }
        paparazzi.gif(view, end = 450, fps = 20)
        val left = if (down > 0) "bottom${down - 1}" else null
        assertEquals(listOfNotNull("bottom$bottomFirst", "top$topColumn", "bottom$down", left, "top$up"), order)
    }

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
