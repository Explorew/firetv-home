package io.github.explorew.firetvhome.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListPrefetchScope
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.layout.LazyLayoutPrefetchState
import androidx.compose.foundation.lazy.layout.NestedPrefetchScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.layout.LocalPinnableContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Moving up discards the row peeking out at the bottom, only to rebuild it on
 * the next Down. Keep that one already displayed row for an immediate reversal.
 * Never pin individual cards or store a pin outside its item's composition.
 */
@OptIn(ExperimentalFoundationApi::class)
internal class HomeRowPrefetch : LazyListPrefetchStrategy {
    private var target = -1
    var retainedIndex = -1
        private set
    private var pendingIndex = -1
    private var pending: LazyLayoutPrefetchState.PrefetchHandle? = null

    fun moveTo(index: Int, info: LazyListLayoutInfo) {
        target = index
        val last = info.visibleItemsInfo.lastOrNull()?.index
        retainedIndex = when {
            last == index + 2 -> last
            retainedIndex == index + 1 -> retainedIndex
            else -> -1
        }
        if (pendingIndex != index + 1) cancelPending()
    }

    override fun LazyListPrefetchScope.onScroll(delta: Float, layoutInfo: LazyListLayoutInfo) {
        // Only prepare a row that will actually peek into view at this destination.
        // Keep Compose's small nested batch. Don't speculate another screen ahead.
        if (delta >= 0 || pending != null || target < 0) return
        val next = (layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return) + 1
        if (next != target + 1 || next >= layoutInfo.totalItemsCount || next == retainedIndex) return
        pendingIndex = next
        pending = schedulePrefetch(next)
    }

    override fun LazyListPrefetchScope.onVisibleItemsUpdated(layoutInfo: LazyListLayoutInfo) {
        if (pending == null) return
        val last = layoutInfo.visibleItemsInfo.lastOrNull()?.index
        if (last == null || pendingIndex != last + 1 || pendingIndex >= layoutInfo.totalItemsCount) {
            cancelPending()
        }
    }

    private fun cancelPending() {
        pending?.cancel()
        pending = null
        pendingIndex = -1
    }

    override fun NestedPrefetchScope.onNestedPrefetch(firstVisibleItemIndex: Int) = Unit
}

/** A focus change owns at most one alignment. Never queue up remote key repeats. */
internal class HomeRowAlignment(
    private val state: LazyListState,
    private val scope: CoroutineScope,
    private val prefetch: HomeRowPrefetch,
) {
    private var target = -1
    private var motion: Job? = null

    private var retainedKey by mutableStateOf<Any?>(null)

    @Composable
    fun RetainPeek(key: Any) {
        if (key != retainedKey) return
        val row = LocalPinnableContainer.current ?: return
        DisposableEffect(row) {
            val handle = row.pin()
            onDispose { handle.release() }
        }
    }

    fun align(index: Int) {
        if (target == index && motion?.isActive == true) return
        // A quick reversal can arrive before the first frame, with the old row still
        // exactly at zero. Cancel first, even when no replacement animation is needed.
        motion?.cancel()
        target = index
        val aligned = Snapshot.withoutReadObservation {
            val info = state.layoutInfo
            prefetch.moveTo(index, info)
            // A queue refresh can move or remove a row. Never transfer its pin to
            // the replacement that happens to inherit the same numerical index.
            val retained = prefetch.retainedIndex
            retainedKey = if (retained < 0) null else {
                info.visibleItemsInfo.firstOrNull { it.index == retained }?.key ?: retainedKey
            }
            offset(index) == 0
        }
        if (aligned) return
        motion = scope.launch {
            if (index !in 0 until state.layoutInfo.totalItemsCount) return@launch
            val distance = offset(index)
            when {
                distance == null -> state.animateScrollToItem(index)
                distance != 0 -> state.animateScrollBy(
                    distance.toFloat(), Motion.enter<Float>(Motion.LIST_SCROLL_MS),
                )
            }
        }
    }

    private fun offset(index: Int) = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.offset
}
