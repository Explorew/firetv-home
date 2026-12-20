package io.github.explorew.firetvhome.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListPrefetchScope
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Keep Compose's normal list strategy, including its handling of reversals and nested rows.
 * During a known alignment, skip speculative work past the edge of the destination viewport.
 * Otherwise a single Down can prepare two rows and Up retires both in the same frame.
 */
@OptIn(ExperimentalFoundationApi::class)
internal class HomeRowAlignment(
    private val scope: CoroutineScope,
    private val standard: LazyListPrefetchStrategy = LazyListPrefetchStrategy(),
) : LazyListPrefetchStrategy by standard {
    private var target = -1
    private var motion: Job? = null

    override fun LazyListPrefetchScope.onScroll(delta: Float, layoutInfo: LazyListLayoutInfo) {
        if (motion?.isActive == true && !canEnterViewport(layoutInfo, target, delta)) return
        val requests = this
        with(standard) { requests.onScroll(delta, layoutInfo) }
    }

    fun align(state: LazyListState, index: Int) {
        if (target == index && motion?.isActive == true) return
        // A quick reversal can arrive before the first frame, with the old row still
        // exactly at zero. Cancel first, even when no replacement animation is needed.
        motion?.cancel()
        target = index
        if (Snapshot.withoutReadObservation { state.offset(index) } == 0) return
        motion = scope.launch {
            if (index !in 0 until state.layoutInfo.totalItemsCount) return@launch
            val distance = state.offset(index)
            when {
                distance == null -> state.animateScrollToItem(index)
                distance != 0 -> state.animateScrollBy(
                    distance.toFloat(), Motion.enter<Float>(Motion.LIST_SCROLL_MS),
                )
            }
        }
    }

    private fun LazyListState.offset(index: Int) = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.offset
}

/** Project the next edge at target offset zero, in list coordinates (including padding). */
internal fun canEnterViewport(info: LazyListLayoutInfo, target: Int, delta: Float): Boolean {
    val visible = info.visibleItemsInfo
    val remaining = visible.firstOrNull { it.index == target }?.offset ?: return true
    return if (delta < 0f) {
        val last = visible.last()
        last.offset + last.size + info.mainAxisItemSpacing - remaining < info.viewportEndOffset
    } else {
        // The previous item includes its trailing spacing in Compose's measurement.
        visible.first().offset - remaining > info.viewportStartOffset
    }
}
