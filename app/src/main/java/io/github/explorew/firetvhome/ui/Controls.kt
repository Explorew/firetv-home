package io.github.explorew.firetvhome.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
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
import androidx.tv.material3.Text
import kotlinx.coroutines.launch

private val RowShape = RoundedCornerShape(9.dp)
private val FieldShape = RoundedCornerShape(9.dp)
private val KeyShape = RoundedCornerShape(7.dp)

/**
 * One line in a settings-style list: plain text on black that turns white with black text
 * when focused. The description shows only while the row has focus, unless [describeAlways]
 * is set (for help that matters before you get there, such as a setup command).
 *
 * [icon] and [verticalPadding] are still accepted from older callers and not used: the
 * redesign's lists have no icons, and rows size themselves.
 */
@Composable
fun SettingRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") icon: ImageVector? = null,
    description: String? = null,
    value: String? = null,
    valueColor: Color = Palette.TextMuted,
    previewKey: String? = "setting:$title",
    @Suppress("UNUSED_PARAMETER") verticalPadding: Dp = 14.dp,
    toggle: Boolean? = null,
    status: Color? = null,
    describeAlways: Boolean = false,
) {
    val previewFocused = previewKey != null && LocalPreviewFocus.current == previewKey
    var focused by remember { mutableStateOf(previewFocused) }
    val note = description?.takeIf { focused || describeAlways }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(if (focused) Color.White else Color.Transparent, RowShape)
            .onFocusChanged { focused = it.isFocused || previewFocused }
            .dpadClickable(click = onClick)
            .padding(horizontal = 18.dp, vertical = if (note != null) 11.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = TvType.SettingTitle, color = if (focused) Color.Black else Color.White)
            if (note != null) {
                Text(
                    text = note,
                    style = TvType.SettingNote,
                    color = if (focused) Palette.SubtleOnLight else Palette.Subtle,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (toggle != null) {
            Spacer(Modifier.width(16.dp))
            Toggle(on = toggle, focused = focused)
        } else if (value != null) {
            Spacer(Modifier.width(16.dp))
            if (status != null) {
                Box(
                    Modifier
                        .size(7.dp)
                        .background(status, CircleShape),
                )
                Spacer(Modifier.width(7.dp))
            }
            Text(
                text = value,
                style = TvType.SettingValue,
                color = when {
                    focused -> Palette.SubtleOnLight
                    valueColor == Palette.TextMuted -> Palette.Subtle
                    else -> valueColor
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** An on/off switch drawn inside a [SettingRow]; it inverts with the row. */
@Composable
private fun Toggle(on: Boolean, focused: Boolean) {
    val track = when {
        on && focused -> Color.Black
        on -> Color.White
        focused -> Color.Black.copy(alpha = 0.2f)
        else -> Color.White.copy(alpha = 0.22f)
    }
    val knob = when {
        on && focused -> Color.White
        on -> Color.Black
        focused -> Color.Black
        else -> Color.White
    }
    Box(
        Modifier
            .size(36.dp, 21.dp)
            .background(track, CircleShape)
            .padding(2.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .size(17.dp)
                .background(knob, CircleShape),
        )
    }
}

/** Section name above a group of rows. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, style = TvType.SectionLabel, color = Palette.Faint, modifier = modifier.padding(horizontal = 18.dp))
}

/** Small capsule used for status values ("已开启"). */
@Composable
fun StatusDot(on: Boolean) {
    Box(
        Modifier
            .size(8.dp)
            .background(if (on) Palette.Success else Palette.Warning, CircleShape),
    )
}

/**
 * A key or small text button: a quiet tile that turns white with black text, and grows a
 * little, when focused. Used by the search keyboard and for short choices on pages.
 */
@Composable
fun KeyButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Null: as wide as the label needs. */
    width: Dp? = 38.dp,
    height: Dp = 38.dp,
    previewKey: String? = null,
    style: TextStyle = TvType.KeyLabel,
    shape: Shape = KeyShape,
    fill: Color = Palette.FillFaint,
) {
    val previewFocused = previewKey != null && LocalPreviewFocus.current == previewKey
    var focused by remember { mutableStateOf(previewFocused) }
    val grow = remember { Animatable(if (previewFocused) 1.1f else 1f) }
    val scope = rememberCoroutineScope()
    Box(
        modifier
            .then(if (width != null) Modifier.width(width) else Modifier.widthIn(min = 56.dp))
            .height(height)
            .graphicsLayer {
                scaleX = grow.value
                scaleY = grow.value
            }
            .background(if (focused) Color.White else fill, shape)
            .onFocusChanged { state ->
                val now = state.isFocused || previewFocused
                if (now != focused) {
                    focused = now
                    scope.launch { grow.animateTo(if (now) 1.1f else 1f, Motion.enter<Float>(Motion.FOCUS_MS)) }
                }
            }
            .dpadClickable(click = onClick)
            .then(if (width == null) Modifier.padding(horizontal = 16.dp) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = style, color = if (focused) Color.Black else Color.White, maxLines = 1)
    }
}

/** The clock in the top-right corner, where it sits on every page. */
@Composable
fun PageClock(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .padding(top = 22.dp, end = 56.dp)
            .heightIn(min = 42.dp),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Clock()
    }
}

/** A page's name, set like the home screen's titles. */
@Composable
fun PageTitle(text: String, modifier: Modifier = Modifier, style: TextStyle = TvType.PageTitle) {
    Text(
        text = text,
        style = style.copy(letterSpacing = titleTracking(text)),
        color = Palette.Text,
        maxLines = 1,
        modifier = modifier,
    )
}

/**
 * Single-line text field that works with a remote: the select button opens the on-screen
 * keyboard. Focused, it turns white like every other focused control.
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
    val previewFocused = previewKey != null && LocalPreviewFocus.current == previewKey
    var focused by remember { mutableStateOf(previewFocused) }
    val keyboard = LocalSoftwareKeyboardController.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = TvType.FieldLabel, color = if (focused) Palette.Text else Palette.Subtle)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TvType.FieldText.copy(color = if (focused) Color.Black else Color.White),
            cursorBrush = SolidColor(if (focused) Color.Black else Color.White),
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = if (password) KeyboardType.Password else keyboardType,
                imeAction = imeAction,
            ),
            keyboardActions = KeyboardActions(onAny = { onImeAction() }),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused || previewFocused }
                .onPreviewKeyEvent {
                    if ((it.key == Key.DirectionCenter || it.key == Key.Enter) && it.type == KeyEventType.KeyUp) {
                        keyboard?.show()
                        true
                    } else {
                        false
                    }
                }
                .background(if (focused) Color.White else Palette.Fill, FieldShape)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            decorationBox = { inner ->
                if (value.isEmpty() && placeholder != null) {
                    Text(
                        placeholder,
                        style = TvType.FieldText,
                        color = if (focused) Color.Black.copy(alpha = 0.4f) else Color.White.copy(alpha = 0.35f),
                    )
                }
                inner()
            },
        )
    }
}
