package io.github.explorew.firetvhome.ui

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap

// Hooks used only by the screenshot tests, which cannot load network images or move
// focus. In the app every value is null/0 and the normal code paths run.

/** url → bitmap, used instead of a network load when present. */
val LocalPreviewImages = staticCompositionLocalOf<Map<String, ImageBitmap>?> { null }

/** Key of the element to draw as focused (e.g. "item:42", "app:pkg", "setting:账号"). */
val LocalPreviewFocus = staticCompositionLocalOf<String?> { null }

/** Index the main list starts scrolled to. */
val LocalPreviewScroll = staticCompositionLocalOf { 0 }

/** Opens the long-press menu for this key ("item:42" / "app:pkg"), drawn inline. */
val LocalPreviewMenu = staticCompositionLocalOf<String?> { null }
