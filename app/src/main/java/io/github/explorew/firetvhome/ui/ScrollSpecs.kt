package io.github.explorew.firetvhome.ui

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * How lists scroll to follow focus. A focused card is drawn ~6% larger and its reported
 * bounds grow by a few pixels while it animates; every spec here ignores that "slack",
 * otherwise lists nudge back and forth (the bounce users saw on Fire TV).
 */

/**
 * Scroll only when the focused item would leave the [lead]/[trail] margins. The scroll is a
 * critically damped spring that settles in about the design's 220 ms. (Not a tween: this
 * animation is re-evaluated from the current position every frame, which turns a tween into
 * a long crawl.)
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberEdgeScrollSpec(lead: Dp, trail: Dp, slack: Dp = 14.dp): BringIntoViewSpec {
    val density = LocalDensity.current
    return remember(density, lead, trail, slack) {
        val leadPx = with(density) { lead.toPx() }
        val trailPx = with(density) { trail.toPx() }
        val slackPx = with(density) { slack.toPx() }
        object : BringIntoViewSpec {
            override val scrollAnimationSpec: AnimationSpec<Float> = spring(stiffness = 800f)

            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = when {
                offset < leadPx - slackPx -> offset - leadPx
                offset + size > containerSize - trailPx + slackPx -> offset + size - (containerSize - trailPx)
                else -> 0f
            }
        }
    }
}
