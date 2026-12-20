package io.github.explorew.firetvhome.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListPrefetchScope
import androidx.compose.foundation.lazy.layout.LazyLayoutPrefetchState
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalFoundationApi::class)
class HomeRowPrefetchTest {
    private val strategy = HomeRowPrefetch()
    private val scheduled = mutableListOf<Int>()
    private val scope = object : LazyListPrefetchScope {
        override fun schedulePrefetch(index: Int): LazyLayoutPrefetchState.PrefetchHandle {
            scheduled.add(index)
            return LazyLayoutPrefetchState().schedulePrefetch(index)
        }
    }

    @Test fun idleAndUpwardScrollingDoNotPrepareAnotherRow() = with(strategy) {
        val initial = layout(5, 0, 0, 180)
        moveTo(0, initial)
        scope.onVisibleItemsUpdated(initial)
        scope.onScroll(1f, initial)
        assertEquals(emptyList<Int>(), scheduled)
    }

    @Test fun onlyThePeekAtTheDestinationIsPreparedOnce() = with(strategy) {
        val initial = layout(5, 0, 0, 180)
        moveTo(1, initial)
        repeat(4) { scope.onScroll(-1f, initial) }
        val arrived = layout(5, 0, -180, 0, 220)
        scope.onVisibleItemsUpdated(arrived)
        scope.onScroll(-1f, arrived)
        assertEquals(listOf(2), scheduled)
    }

    @Test fun reversingReusesTheLastVisibleRowAndDeeperMovementReleasesIt() = with(strategy) {
        val second = layout(5, 0, -180, 0, 220)
        moveTo(0, second)
        assertEquals(2, retainedIndex)
        val first = layout(5, 0, 0, 180)
        scope.onVisibleItemsUpdated(first)
        moveTo(1, first)
        scope.onScroll(-1f, first)
        assertEquals(emptyList<Int>(), scheduled)
        moveTo(2, second)
        assertEquals(-1, retainedIndex)
        scope.onScroll(-1f, second)
        assertEquals(listOf(3), scheduled)
    }

    @Test fun aNewUpwardMoveReplacesTheRetainedRowInsteadOfAccumulatingPins() = with(strategy) {
        moveTo(1, layout(5, 1, -180, 0, 220))
        assertEquals(3, retainedIndex)
        moveTo(0, layout(5, 0, -180, 0, 220))
        assertEquals(2, retainedIndex)
    }

    @Test fun noWorkAtTheEndOrWhenEmptyAndRefreshCanRearmTheSameIndex() = with(strategy) {
        val first = layout(4, 0, 0, 180)
        moveTo(1, first)
        scope.onScroll(-2f, first)
        scope.onVisibleItemsUpdated(layout(0, 0))
        scope.onScroll(-2f, layout(2, 0, 0, 180))
        scope.onScroll(-2f, first)
        assertEquals(listOf(2, 2), scheduled)
    }

    private fun layout(total: Int, first: Int, vararg offsets: Int) = object : LazyListLayoutInfo {
        override val totalItemsCount = total
        override val viewportStartOffset = -8
        override val viewportEndOffset = 246
        override val visibleItemsInfo = offsets.mapIndexed { i, position ->
            object : LazyListItemInfo {
                override val index = first + i
                override val key = index
                override val size = 172
                override val offset = position
            }
        }
    }
}
