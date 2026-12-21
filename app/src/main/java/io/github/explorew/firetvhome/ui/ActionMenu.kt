package io.github.explorew.firetvhome.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import kotlinx.coroutines.launch

@Immutable
data class MenuAction(
    val key: String,
    val label: String,
    val icon: ImageVector,
    val detail: String? = null,
    val destructive: Boolean = false,
    /** Opens another app or a system screen: the menu closes at once instead of animating. */
    val leavesApp: Boolean = false,
    val stayOpen: Boolean = false,
    val run: () -> Unit,
)

internal val MenuArtWidth = 300.dp
internal val MenuArtHeight = 169.dp
private val MenuWidth = 380.dp
private val MenuRowShape = RoundedCornerShape(9.dp)
private val ArtShape = RoundedCornerShape(8.dp)
private val FactsColor = Color.White.copy(alpha = 0.6f)
private const val DIM = 0.62f

/**
 * Long-press menu: the screen dims and a panel slides in from the right with the item's
 * artwork, title and a short list of actions. Back closes it.
 *
 * It is drawn inside the screen rather than in a dialog window: it opens without creating a
 * window, the animations are ours, and focus cannot leave the panel while it is open.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ActionMenu(
    title: String,
    facts: List<String>,
    actions: List<MenuAction>,
    onDismiss: () -> Unit,
    onBack: (() -> Unit)? = null,
    artwork: (@Composable BoxScope.() -> Unit)? = null,
) {
    val preview = LocalPreviewMenu.current != null
    val shown = remember { Animatable(if (preview) 1f else 0f) }
    val scope = rememberCoroutineScope()
    val slidePx = with(LocalDensity.current) { 32.dp.toPx() }
    val first = remember { FocusRequester() }
    var closing by remember { mutableStateOf(false) }
    // The menu opens while select is still held down (long press). Its key repeats and the
    // final release must not fire the first action, so select is ignored until a fresh press
    // starts inside the menu. (dpadClickable also ignores a release without its own press;
    // this is the second lock on the same door.)
    var armed by remember { mutableStateOf(false) }

    val close: (MenuAction?) -> Unit = { action ->
        if (!closing) {
            closing = true
            if (action != null && action.leavesApp) {
                onDismiss()
                action.run()
            } else {
                action?.run()
                scope.launch {
                    shown.animateTo(0f, Motion.exit<Float>(Motion.MENU_OUT_MS))
                    onDismiss()
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        // Screenshot tests pin which row looks focused; real focus would light up a second one.
        if (!preview) {
            runCatching { first.requestFocus() }
            shown.animateTo(1f, Motion.enter<Float>(Motion.MENU_IN_MS))
        }
    }
    SafeBackHandler { if (onBack == null) close(null) else onBack() }

    Box(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                val isSelect = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
                when {
                    !isSelect -> false
                    event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0 -> {
                        armed = true
                        false
                    }
                    else -> !armed
                }
            }
            .drawBehind { drawRect(Color.Black, alpha = DIM * shown.value.coerceIn(0f, 1f)) },
    ) {
        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .width(MenuWidth)
                .fillMaxHeight()
                .graphicsLayer {
                    val p = shown.value
                    alpha = p.coerceIn(0f, 1f)
                    translationX = (1f - p) * slidePx
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                .background(Palette.Panel)
                .focusProperties { exit = { FocusRequester.Cancel } }
                .focusGroup()
                .padding(start = 40.dp, end = 40.dp, top = 56.dp, bottom = 28.dp),
        ) {
            if (artwork != null) {
                // Measure after the title and actions. Skip the artwork and its gap together
                // if a longer menu or a wrapped title would reduce it to a sliver.
                BoxWithConstraints(Modifier.weight(1f, fill = false)) {
                    if (maxHeight >= 80.dp) {
                        Box(
                            Modifier
                                .padding(bottom = 20.dp)
                                .widthIn(max = MenuArtWidth)
                                .aspectRatio(16f / 9f, matchHeightConstraintsFirst = true)
                                .clip(ArtShape)
                                .background(Palette.Surface),
                            content = artwork,
                        )
                    }
                }
            }
            Text(
                text = title,
                style = TvType.PanelTitle.copy(letterSpacing = titleTracking(title)),
                color = Palette.Text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (facts.isNotEmpty()) {
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    facts.forEach { fact ->
                        Text(fact, style = TvType.PanelFacts, color = FactsColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
            Column(
                Modifier.verticalScroll(remember { ScrollState(0) }),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                actions.forEachIndexed { index, action ->
                    MenuRow(
                        action = action,
                        onClick = { if (action.stayOpen) action.run() else close(action) },
                        modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
                    )
                }
            }
        }
    }
}

/** One action: plain text on the panel, white with black text when focused. */
@Composable
private fun MenuRow(action: MenuAction, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val previewFocused = LocalPreviewFocus.current == "menu:${action.key}"
    var focused by remember { mutableStateOf(previewFocused) }
    Row(
        modifier
            .fillMaxWidth()
            .height(if (action.detail == null) 48.dp else 66.dp)
            .background(if (focused) Color.White else Color.Transparent, MenuRowShape)
            .onFocusChanged { focused = it.isFocused || previewFocused }
            .dpadClickable(click = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            action.icon,
            contentDescription = null,
            tint = if (focused) Color.Black else Color.White,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                text = action.label,
                style = if (action.detail == null) TvType.MenuItem else TvType.SettingTitle,
                color = when {
                    focused -> Color.Black
                    action.destructive -> Palette.Error
                    else -> Color.White
                },
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            action.detail?.let {
                Text(it, style = TvType.PanelFacts, color = if (focused) Color.DarkGray else FactsColor,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
