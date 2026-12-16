package io.github.explorew.firetvhome.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

@Immutable
data class MenuAction(
    val key: String,
    val label: String,
    val icon: ImageVector,
    val detail: String? = null,
    val destructive: Boolean = false,
    val run: () -> Unit,
)

/**
 * Long-press menu: a panel that slides over the right side of the screen with the
 * item's artwork, its title and a short list of actions. Back closes it.
 */
@Composable
fun ActionMenu(
    eyebrow: String,
    title: String,
    subtitle: String?,
    actions: List<MenuAction>,
    onDismiss: () -> Unit,
    artwork: (@Composable BoxScope.() -> Unit)? = null,
) {
    if (LocalPreviewMenu.current != null) {
        // Screenshot tests cannot draw dialog windows, so the panel is drawn in place.
        ActionPanel(eyebrow, title, subtitle, actions, onDismiss, artwork)
        return
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        ActionPanel(eyebrow, title, subtitle, actions, onDismiss, artwork)
    }
}

@Composable
private fun ActionPanel(
    eyebrow: String,
    title: String,
    subtitle: String?,
    actions: List<MenuAction>,
    onDismiss: () -> Unit,
    artwork: (@Composable BoxScope.() -> Unit)?,
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    // The menu opens while the select button is still held down (long press). Its key
    // repeats and the final release would otherwise land on the first action and fire it,
    // so select is ignored until a fresh press starts inside the menu.
    var armed by remember { mutableStateOf(false) }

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
            .background(
                Brush.horizontalGradient(
                    0f to Color.Black.copy(alpha = 0.15f),
                    0.55f to Color.Black.copy(alpha = 0.55f),
                    1f to Color.Black.copy(alpha = 0.75f),
                ),
            ),
    ) {
        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .width(430.dp)
                .fillMaxHeight()
                .background(
                    Brush.verticalGradient(listOf(Color(0xF2181C26), Color(0xF20F1218))),
                )
                .padding(horizontal = 34.dp, vertical = 30.dp),
        ) {
            if (artwork != null) {
                Box(
                    Modifier
                        .width(192.dp)
                        .height(108.dp)
                        .clip(artShape)
                        .background(Palette.Surface),
                    content = artwork,
                )
                Spacer(Modifier.height(16.dp))
            }
            Text(
                eyebrow,
                style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.5.sp),
                color = Palette.Accent,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                title,
                style = MaterialTheme.typography.headlineSmall,
                color = Palette.Text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(4.dp))
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Palette.TextMuted, maxLines = 1)
            }
            Spacer(Modifier.height(18.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                actions.forEachIndexed { index, action ->
                    SettingRow(
                        title = action.label,
                        icon = action.icon,
                        value = action.detail,
                        valueColor = if (action.destructive) Palette.Error else Palette.TextFaint,
                        verticalPadding = 10.dp,
                        previewKey = "menu:${action.key}",
                        onClick = {
                            onDismiss()
                            action.run()
                        },
                        modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
                    )
                }
            }
        }
    }
}

private val artShape = RoundedCornerShape(14.dp)
