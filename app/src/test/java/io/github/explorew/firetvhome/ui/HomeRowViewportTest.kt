package io.github.explorew.firetvhome.ui

import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRowViewportTest {
    @Test fun downPreparesTheBottomPeekButNotTheRowAfterIt() {
        val start = layout(0, 0, 214, 175)
        assertTrue(canEnterViewport(start, target = 1, delta = -1f))
        val entering = layout(0, -170, 214, 175, 214)
        assertFalse(canEnterViewport(entering, target = 1, delta = -1f))
        // Another Down immediately changes which rows can become visible.
        assertTrue(canEnterViewport(entering, target = 2, delta = -1f))
    }

    @Test fun projectedBoundaryIncludesSpacingAndOneVisiblePixelIsEnough() {
        assertFalse(canEnterViewport(layout(1, 5, 237), 1, -3f))
        assertTrue(canEnterViewport(layout(1, 5, 236), 1, -3f))
        assertTrue(canEnterViewport(layout(1, 18, 75, 75), 1, -3f))
    }

    @Test fun upAllowsTheTopPaddingButDoesNotReachAnotherScreenBehindIt() {
        assertTrue(canEnterViewport(layout(2, -50, 175, 214), 2, 4f))
        val entered = layout(1, -190, 214, 175)
        assertFalse(canEnterViewport(entered, 2, 4f))
        assertTrue(canEnterViewport(entered, 1, 4f))
    }

    @Test fun offscreenOrRemovedDestinationUsesNormalPrefetch() {
        assertTrue(canEnterViewport(layout(0, 0), 1, 2f))
        assertTrue(canEnterViewport(layout(0, 0, 214, 175), 3, -2f))
    }

    private fun layout(first: Int, start: Int, vararg heights: Int) = object : LazyListLayoutInfo {
        override val totalItemsCount = 8
        override val viewportStartOffset = -8
        override val viewportEndOffset = 245
        override val mainAxisItemSpacing = 8
        override val visibleItemsInfo = heights.mapIndexed { i, height ->
            object : LazyListItemInfo {
                override val index = first + i
                override val key = index
                override val size = height
                override val offset = start + heights.take(i).sum() + i * 8
            }
        }
    }
}
