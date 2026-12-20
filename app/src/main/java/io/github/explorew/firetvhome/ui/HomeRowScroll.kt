package io.github.explorew.firetvhome.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListPrefetchScope
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.layout.LazyLayoutPrefetchState
import androidx.compose.foundation.lazy.layout.NestedPrefetchScope
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.ceil

/**
 * The top padding already keeps the preceding row laid out. At rest the bottom edge
 * usually shows the next header. Prepare just the first row beyond it, so the first
 * scroll delta doesn't kick off a batch of work alongside the focus animation.
 *
 * Compose owns the time budget and splits nested work across frames. Never mark a
 * request urgent: skipping nested prefetch would measure the entire row in one go.
 */
@OptIn(ExperimentalFoundationApi::class)
internal class HomeRowPrefetch : LazyListPrefetchStrategy {
    private var pendingIndex = -1
    private var pending: LazyLayoutPrefetchState.PrefetchHandle? = null

    override fun LazyListPrefetchScope.onVisibleItemsUpdated(layoutInfo: LazyListLayoutInfo) {
        val next = layoutInfo.visibleItemsInfo.lastOrNull()?.index?.plus(1) ?: -1
        if (next != pendingIndex || next >= layoutInfo.totalItemsCount) {
            pending?.cancel()
            pending = null
            pendingIndex = -1
        }
        if (pending == null) prepareIfAligned(layoutInfo)
    }

    override fun LazyListPrefetchScope.onScroll(delta: Float, layoutInfo: LazyListLayoutInfo) {
        // Returning to the first row can finish with placement alone, without a measure.
        if (pending == null && delta > 0) prepareIfAligned(layoutInfo)
    }

    private fun LazyListPrefetchScope.prepareIfAligned(info: LazyListLayoutInfo) {
        val visible = info.visibleItemsInfo
        val next = (visible.lastOrNull()?.index ?: return) + 1
        if (next >= info.totalItemsCount) return
        for (i in visible.indices) {
            if (visible[i].offset == 0) {
                pendingIndex = next
                pending = schedulePrefetch(next)
                return
            }
        }
    }

    override fun NestedPrefetchScope.onNestedPrefetch(firstVisibleItemIndex: Int) = Unit
}

/** Include the partially visible trailing card, even if it's under the end padding. */
internal fun firstScreenCards(availableDp: Float, strideDp: Float): Int =
    ceil(availableDp.coerceAtLeast(0f) / strideDp).toInt()

/** A focus change owns at most one alignment. Never queue up remote key repeats. */
internal class HomeRowAlignment(private val state: LazyListState, private val scope: CoroutineScope) {
    private var target = -1
    private var motion: Job? = null

    fun align(index: Int) {
        if (target == index && motion?.isActive == true) return
        // A quick reversal can arrive before the first frame, with the old row still
        // exactly at zero. Cancel first, even when no replacement animation is needed.
        motion?.cancel()
        target = index
        if (Snapshot.withoutReadObservation { offset(index) } == 0) return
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
