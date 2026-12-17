package io.github.explorew.firetvhome.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/*
 * How lists scroll to follow focus. A focused card is drawn ~6% larger and its reported
 * bounds grow by a few pixels while it animates; every spec here ignores that "slack",
 * otherwise lists nudge back and forth (the bounce users saw on Fire TV).
 */

/** Scroll only when the focused item would leave the [lead]/[trail] margins. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberEdgeScrollSpec(lead: Dp, trail: Dp, slack: Dp = 14.dp): BringIntoViewSpec {
    val density = LocalDensity.current
    return remember(density, lead, trail, slack) {
        val leadPx = with(density) { lead.toPx() }
        val trailPx = with(density) { trail.toPx() }
        val slackPx = with(density) { slack.toPx() }
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = when {
                offset < leadPx - slackPx -> offset - leadPx
                offset + size > containerSize - trailPx + slackPx -> offset + size - (containerSize - trailPx)
                else -> 0f
            }
        }
    }
}

/** Keep the focused item's top at [pin] from the top, so rows land in the same place. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberPinnedScrollSpec(pin: Dp, slack: Dp = 28.dp): BringIntoViewSpec {
    val density = LocalDensity.current
    return remember(density, pin, slack) {
        val pinPx = with(density) { pin.toPx() }
        val slackPx = with(density) { slack.toPx() }
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                val distance = offset - pinPx
                return if (abs(distance) < slackPx) 0f else distance
            }
        }
    }
}
