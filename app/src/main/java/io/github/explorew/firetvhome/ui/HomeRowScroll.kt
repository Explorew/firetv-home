package io.github.explorew.firetvhome.ui

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** A focus change owns at most one alignment. Never queue up remote key repeats. */
internal class HomeRowAlignment(
    private val state: LazyListState,
    private val scope: CoroutineScope,
) {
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
