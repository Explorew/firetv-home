package io.github.explorew.firetvhome.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween

/**
 * Motion tokens from the "动效" design board. Only small things move, and at most one
 * full-screen crossfade runs at a time. Compose multiplies every duration by the system
 * animator scale, so turning animations off in the Fire TV settings turns all of this off.
 */
internal object Motion {
    /** Arriving and settling: quick start, long soft finish. cubic-bezier(.2, 0, 0, 1) */
    val Enter: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** Leaving: slow start, quick exit. cubic-bezier(.3, 0, 1, 1) */
    val Exit: Easing = CubicBezierEasing(0.3f, 0f, 1f, 1f)

    const val FOCUS_MS = 160
    const val ROW_SCROLL_MS = 220
    const val LIST_SCROLL_MS = 260
    const val HERO_DEBOUNCE_MS = 110L
    const val HERO_OUT_MS = 90
    const val HERO_IN_MS = 180
    const val BACKDROP_MS = 320
    const val MENU_IN_MS = 220
    const val MENU_OUT_MS = 160
    const val PRESS_MS = 80
    const val RELEASE_MS = 120
    const val PAGE_OUT_MS = 90
    const val PAGE_IN_MS = 180

    fun <T> enter(durationMillis: Int, delayMillis: Int = 0): TweenSpec<T> = tween(durationMillis, delayMillis, Enter)

    fun <T> exit(durationMillis: Int): TweenSpec<T> = tween(durationMillis, 0, Exit)
}

/** Focused cards grow by this much; pressed ones dip to [PRESS_SCALE] of that. */
internal const val FOCUS_SCALE = 1.06f
internal const val PRESS_SCALE = 0.97f
