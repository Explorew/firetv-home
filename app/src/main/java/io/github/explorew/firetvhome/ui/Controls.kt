package io.github.explorew.firetvhome.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

private val rowShape = RoundedCornerShape(14.dp)

/**
 * One line in the settings list. Focused rows invert to a light card with dark
 * text (the Google TV convention), which reads clearly from across the room.
 */
@Composable
fun SettingRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    description: String? = null,
    value: String? = null,
    valueColor: Color = Palette.TextMuted,
    previewKey: String? = "setting:$title",
    verticalPadding: Dp = 14.dp,
) {
    var hasFocus by remember { mutableStateOf(false) }
    val focused = hasFocus || (previewKey != null && LocalPreviewFocus.current == previewKey)
    val container by animateColorAsState(if (focused) Palette.Text else Palette.Surface.copy(alpha = 0.85f), tween(140), label = "rowBg")
    val scale by animateFloatAsState(if (focused) 1.02f else 1f, tween(140), label = "rowScale")
    val primary = if (focused) Palette.Background else Palette.Text
    val secondary = if (focused) Palette.Background.copy(alpha = 0.68f) else Palette.TextMuted

    Card(
        onClick = onClick,
        modifier = modifier
            .zIndex(if (focused) 1f else 0f)
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .onFocusChanged { hasFocus = it.isFocused || it.hasFocus },
        shape = CardDefaults.shape(rowShape),
        scale = CardDefaults.scale(scale = 1f, focusedScale = 1f, pressedScale = 0.98f),
        border = CardDefaults.border(border = Border.None, focusedBorder = Border.None, pressedBorder = Border.None),
        colors = CardDefaults.colors(
            containerColor = container,
            focusedContainerColor = container,
            pressedContainerColor = container,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = verticalPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (focused) Palette.Background.copy(alpha = 0.08f) else Palette.Accent.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = if (focused) Palette.Background else Palette.Accent, modifier = Modifier.size(19.dp))
                }
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = primary)
                if (description != null) {
                    Spacer(Modifier.height(3.dp))
                    Text(description, style = MaterialTheme.typography.bodySmall, color = secondary)
                }
            }
            if (value != null) {
                Spacer(Modifier.width(16.dp))
                Text(
                    text = value,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (focused) Palette.Background else valueColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Small capsule used for status values ("已开启"). */
@Composable
fun StatusDot(on: Boolean) {
    Box(
        Modifier
            .size(8.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (on) Palette.Success else Palette.Warning),
    )
}

/**
 * Single-line text field that works with a remote: the select button opens the
 * on-screen keyboard, and focus is clearly outlined.
 */
@Composable
fun TvTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    onImeAction: () -> Unit = {},
    previewKey: String? = "field:$label",
) {
    var hasFocus by remember { mutableStateOf(false) }
    val focused = hasFocus || (previewKey != null && LocalPreviewFocus.current == previewKey)
    val keyboard = LocalSoftwareKeyboardController.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (focused) Palette.Accent else Palette.TextMuted)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(color = Palette.Text, fontSize = 18.sp),
            cursorBrush = SolidColor(Palette.Accent),
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = if (password) KeyboardType.Password else keyboardType,
                imeAction = imeAction,
            ),
            keyboardActions = KeyboardActions(onAny = { onImeAction() }),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { hasFocus = it.isFocused }
                .onPreviewKeyEvent {
                    if ((it.key == Key.DirectionCenter || it.key == Key.Enter) && it.type == KeyEventType.KeyUp) {
                        keyboard?.show()
                        true
                    } else {
                        false
                    }
                }
                .border(2.dp, if (focused) Palette.Accent else Palette.Outline, rowShape)
                .background(if (focused) Palette.SurfaceRaised else Palette.Surface, rowShape)
                .padding(horizontal = 18.dp, vertical = 15.dp),
            decorationBox = { inner ->
                if (value.isEmpty() && placeholder != null) {
                    Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = Palette.TextFaint)
                }
                inner()
            },
        )
    }
}
