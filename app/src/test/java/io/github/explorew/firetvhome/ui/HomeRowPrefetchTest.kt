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

    @Test fun visibleCardBudgetIncludesPartialCards() {
        val usable = 960f - 56f
        assertEquals(4, firstScreenCards(usable, 224f + 20f))
        assertEquals(8, firstScreenCards(usable, 110f + 16f))
        assertEquals(6, firstScreenCards(usable, 160f + 16f))
        assertEquals(2, firstScreenCards(252f, 126f))
        assertEquals(0, firstScreenCards(0f, 126f))
    }

    @Test fun preparesOneRowPastThePeekAndWaitsForAlignmentBeforeAdvancing() = with(strategy) {
        val first = layout(5, 0, 0, 180)
        scope.onVisibleItemsUpdated(first)
        scope.onVisibleItemsUpdated(first)
        scope.onScroll(-1f, first)
        assertEquals(listOf(2), scheduled)
        scope.onVisibleItemsUpdated(layout(5, 0, -155, 25, 245))
        assertEquals(listOf(2), scheduled)
        scope.onVisibleItemsUpdated(layout(5, 0, -180, 0, 220))
        assertEquals(listOf(2, 3), scheduled)
    }

    @Test fun reversalCanFinishWithPlacementOnly() = with(strategy) {
        scope.onVisibleItemsUpdated(layout(5, 0, -180, 0, 220))
        scope.onVisibleItemsUpdated(layout(5, 0, -120, 60))
        scope.onScroll(75f, layout(5, 0, -45, 135))
        scope.onScroll(45f, layout(5, 0, 0, 180))
        scope.onScroll(1f, layout(5, 0, 0, 180))
        assertEquals(listOf(3, 2), scheduled)
    }

    @Test fun noWorkAtTheEndOrWhenEmptyAndRefreshCanRearmTheSameIndex() = with(strategy) {
        scope.onVisibleItemsUpdated(layout(0, 0))
        scope.onVisibleItemsUpdated(layout(4, 2, 0, 180))
        scope.onVisibleItemsUpdated(layout(4, 0, 0, 180))
        scope.onVisibleItemsUpdated(layout(2, 0, 0, 180))
        scope.onVisibleItemsUpdated(layout(3, 0, 0, 180))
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
