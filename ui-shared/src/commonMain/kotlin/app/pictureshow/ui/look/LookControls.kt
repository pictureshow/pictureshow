/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */

/**
 * Material's controls in the look's colours, under Material's own names, so a screen takes them by its imports and sets no
 * colour, corner or edge of its own. Amber is what is on, chosen or played; everything else is quiet or white.
 */
@file:OptIn(ExperimentalMaterial3Api::class)

package app.pictureshow.ui.look

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.SegmentedButton as MaterialSegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRowScope
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.pictureshow.ui.LocalLook
import app.pictureshow.ui.TouchLook
import app.pictureshow.ui.TouchType

/** Anything standing over a page or a video: a notice, a menu, a dialog. */
val PanelShape = RoundedCornerShape(TouchLook.panelRadius)

/** Second to the page's one main button: the quiet fill, no edge. */
@Composable
fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = CircleShape,
    colors: ButtonColors = quietButtonColors(),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit
) = androidx.compose.material3.Button(
    onClick = onClick,
    modifier = modifier,
    enabled = enabled,
    shape = shape,
    colors = colors,
    elevation = null,
    contentPadding = contentPadding,
    content = content
)

@Composable
fun quietButtonColors(content: Color = LocalLook.current.text): ButtonColors = with(LocalLook.current) {
    ButtonDefaults.buttonColors(quietButton, content, quietButton.copy(alpha = quietButton.alpha / 2), quiet)
}

/** On a picture: page colour, so the button reads on any of it. */
@Composable
fun overPictureButtonColors(): ButtonColors = with(LocalLook.current) {
    ButtonDefaults.buttonColors(overPicture, text, overPicture, quiet)
}

@Composable
fun Switch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val look = LocalLook.current
    androidx.compose.material3.Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = look.onAmber,
            checkedTrackColor = look.amber,
            checkedBorderColor = Color.Transparent,
            uncheckedThumbColor = look.switchOffKnob,
            uncheckedTrackColor = look.track,
            uncheckedBorderColor = Color.Transparent,
            disabledCheckedTrackColor = look.amber.copy(alpha = .4f),
            disabledCheckedThumbColor = look.onAmber,
            disabledUncheckedTrackColor = look.track.copy(alpha = .12f),
            disabledUncheckedThumbColor = look.quiet,
            disabledUncheckedBorderColor = Color.Transparent
        )
    )
}

@Composable
fun Slider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    steps: Int = 0,
    thumb: (@Composable () -> Unit)? = null,
    /** Draws the bar itself, given how far along it is, 0 to 1. */
    track: (@Composable (Float) -> Unit)? = null,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f
) {
    val look = LocalLook.current
    val colors = SliderDefaults.colors(
        thumbColor = look.main,
        activeTrackColor = look.amber,
        inactiveTrackColor = look.track,
        activeTickColor = Color.Transparent,
        inactiveTickColor = Color.Transparent,
        disabledThumbColor = look.quiet,
        disabledActiveTrackColor = look.quiet,
        disabledInactiveTrackColor = look.track
    )
    androidx.compose.material3.Slider(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        onValueChangeFinished = onValueChangeFinished,
        colors = colors,
        interactionSource = interactionSource,
        steps = steps,
        thumb = {
            if (thumb != null) {
                thumb()
            } else {
                // A finger's height, so the whole bar can be taken anywhere along it.
                Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(TouchLook.seekKnob).background(if (enabled) look.main else look.quiet, CircleShape))
                }
            }
        },
        track = { state ->
            val dragged by interactionSource.collectIsDraggedAsState()
            val pressed by interactionSource.collectIsPressedAsState()
            val tall = if (dragged || pressed) TouchLook.seekBarActive else TouchLook.seekBar
            val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            val at = (state.value - valueRange.start) / (valueRange.endInclusive - valueRange.start).coerceAtLeast(Float.MIN_VALUE)
            if (track != null) {
                track(at)
            } else Canvas(Modifier.fillMaxWidth().height(TouchLook.seekBarActive)) {
                val top = (size.height - tall.toPx()) / 2f
                val corner = CornerRadius(tall.toPx() / 2f)
                drawRoundRect(look.track, Offset(0f, top), Size(size.width, tall.toPx()), corner)
                val done = size.width * at.coerceIn(0f, 1f)
                drawRoundRect(
                    if (enabled) look.amber else look.quiet,
                    Offset(if (rtl) size.width - done else 0f, top),
                    Size(done, tall.toPx()),
                    corner
                )
            }
        },
        valueRange = valueRange
    )
}

@Composable
fun RadioButton(selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) =
    androidx.compose.material3.RadioButton(
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = with(LocalLook.current) { RadioButtonDefaults.colors(amber, quiet, amber.copy(alpha = .4f), quiet.copy(alpha = .4f)) }
    )

@Composable
fun Checkbox(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) =
    androidx.compose.material3.Checkbox(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        colors = with(LocalLook.current) { CheckboxDefaults.colors(checkedColor = amber, uncheckedColor = quiet, checkmarkColor = onAmber) }
    )

@Composable
fun LinearProgressIndicator(progress: () -> Float, modifier: Modifier = Modifier) = androidx.compose.material3.LinearProgressIndicator(
    progress = progress,
    modifier = modifier,
    color = LocalLook.current.amber,
    trackColor = LocalLook.current.track,
    strokeCap = StrokeCap.Round,
    gapSize = 0.dp,
    drawStopIndicator = {}
)

@Composable
fun LinearProgressIndicator(modifier: Modifier = Modifier) = androidx.compose.material3.LinearProgressIndicator(
    modifier = modifier,
    color = LocalLook.current.amber,
    trackColor = LocalLook.current.track,
    strokeCap = StrokeCap.Round,
    gapSize = 0.dp
)

@Composable
fun CircularProgressIndicator(
    modifier: Modifier = Modifier,
    color: Color = LocalLook.current.amber,
    strokeWidth: Dp = ProgressIndicatorDefaults.CircularStrokeWidth
) = androidx.compose.material3.CircularProgressIndicator(modifier = modifier, color = color, strokeWidth = strokeWidth)

@Composable
fun fieldColors(filled: Boolean = false): TextFieldColors = with(LocalLook.current) {
    OutlinedTextFieldDefaults.colors(
        focusedTextColor = text,
        unfocusedTextColor = text,
        disabledTextColor = quiet,
        focusedContainerColor = if (filled) raised else panel,
        unfocusedContainerColor = if (filled) raised else panel,
        disabledContainerColor = panel,
        errorContainerColor = panel,
        cursorColor = amber,
        focusedBorderColor = focus,
        unfocusedBorderColor = if (filled) raised else fieldEdge,
        disabledBorderColor = raised,
        errorBorderColor = error,
        focusedLabelColor = second,
        unfocusedLabelColor = quiet,
        focusedPlaceholderColor = if (filled) second else quiet,
        unfocusedPlaceholderColor = if (filled) second else quiet
    )
}

@Composable
fun OutlinedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE
) = androidx.compose.material3.OutlinedTextField(
    value = value,
    onValueChange = onValueChange,
    modifier = modifier,
    enabled = enabled,
    readOnly = readOnly,
    textStyle = textStyle,
    label = label,
    placeholder = placeholder,
    leadingIcon = leadingIcon,
    trailingIcon = trailingIcon,
    supportingText = supportingText,
    isError = isError,
    visualTransformation = visualTransformation,
    keyboardOptions = keyboardOptions,
    keyboardActions = keyboardActions,
    singleLine = singleLine,
    maxLines = maxLines,
    minLines = minLines,
    shape = MaterialTheme.shapes.large,
    colors = fieldColors()
)

@Composable
fun OutlinedTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    textStyle: TextStyle = LocalTextStyle.current,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    /** Search's field: a plain filled shape, its edge drawn only while it is typed in. */
    filled: Boolean = false
) = androidx.compose.material3.OutlinedTextField(
    value = value,
    onValueChange = onValueChange,
    modifier = modifier,
    enabled = enabled,
    textStyle = textStyle,
    label = label,
    placeholder = placeholder,
    leadingIcon = leadingIcon,
    trailingIcon = trailingIcon,
    supportingText = supportingText,
    isError = isError,
    visualTransformation = visualTransformation,
    keyboardOptions = keyboardOptions,
    keyboardActions = keyboardActions,
    singleLine = singleLine,
    shape = MaterialTheme.shapes.large,
    colors = fieldColors(filled)
)

/** A pill that is on is filled amber, as a switch is. */
@Composable
fun FilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null
) {
    val look = LocalLook.current
    androidx.compose.material3.FilterChip(
        selected = selected,
        onClick = onClick,
        label = { ProvideTextStyle(TouchType.cardTitle, label) },
        modifier = modifier.heightIn(min = TouchLook.pillHeight),
        enabled = enabled,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        shape = CircleShape,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = look.quietButton,
            labelColor = look.text,
            iconColor = look.text,
            disabledContainerColor = look.quietButton.copy(alpha = look.quietButton.alpha / 2),
            disabledLabelColor = look.quiet,
            disabledSelectedContainerColor = look.raised,
            selectedContainerColor = look.amber,
            selectedLabelColor = look.onAmber,
            selectedLeadingIconColor = look.onAmber,
            selectedTrailingIconColor = look.onAmber
        ),
        border = null
    )
}

@Composable
fun AssistChip(
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null
) {
    val look = LocalLook.current
    androidx.compose.material3.AssistChip(
        onClick = onClick,
        label = { ProvideTextStyle(TouchType.cardTitle, label) },
        modifier = modifier.heightIn(min = TouchLook.pillHeight),
        enabled = enabled,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        shape = CircleShape,
        colors = AssistChipDefaults.assistChipColors(
            containerColor = look.quietButton,
            labelColor = look.text,
            leadingIconContentColor = look.text,
            trailingIconContentColor = look.text,
            disabledLabelColor = look.quiet
        ),
        border = null
    )
}

/** What a filter is set to, with a cross that takes it off. */
@Composable
fun InputChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    trailingIcon: @Composable (() -> Unit)? = null
) {
    val look = LocalLook.current
    androidx.compose.material3.InputChip(
        selected = selected,
        onClick = onClick,
        label = { ProvideTextStyle(TouchType.cardTitle, label) },
        modifier = modifier.heightIn(min = TouchLook.pillHeight),
        enabled = enabled,
        trailingIcon = trailingIcon,
        shape = CircleShape,
        colors = InputChipDefaults.inputChipColors(
            containerColor = look.quietButton,
            labelColor = look.text,
            trailingIconColor = look.text,
            selectedContainerColor = look.amber,
            selectedLabelColor = look.onAmber,
            selectedTrailingIconColor = look.onAmber
        ),
        border = null
    )
}

@Composable
fun SingleChoiceSegmentedButtonRowScope.SegmentedButton(
    selected: Boolean,
    onClick: () -> Unit,
    shape: Shape,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: @Composable () -> Unit = {},
    label: @Composable () -> Unit
) {
    val look = LocalLook.current
    val edge = BorderStroke(0.dp, Color.Transparent)
    MaterialSegmentedButton(
        selected = selected,
        onClick = onClick,
        shape = shape,
        modifier = modifier,
        enabled = enabled,
        colors = SegmentedButtonDefaults.colors(
            activeContainerColor = look.amber,
            activeContentColor = look.onAmber,
            inactiveContainerColor = look.quietButton,
            inactiveContentColor = look.text,
            disabledInactiveContainerColor = look.quietButton.copy(alpha = look.quietButton.alpha / 2),
            disabledInactiveContentColor = look.quiet
        ),
        border = edge,
        icon = icon,
        label = label
    )
}

/** A page's bar: its name in Fraunces on the page colour. */
@Composable
fun TopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    expandedHeight: Dp = TopAppBarDefaults.TopAppBarExpandedHeight,
    windowInsets: WindowInsets = TopAppBarDefaults.windowInsets,
    scrollBehavior: TopAppBarScrollBehavior? = null
) = androidx.compose.material3.TopAppBar(
    title = { ProvideTextStyle(MaterialTheme.typography.headlineMedium, title) },
    modifier = modifier,
    navigationIcon = navigationIcon,
    actions = actions,
    expandedHeight = expandedHeight,
    windowInsets = windowInsets,
    colors = TopAppBarDefaults.topAppBarColors(
        containerColor = LocalLook.current.page,
        scrolledContainerColor = LocalLook.current.page
    ),
    scrollBehavior = scrollBehavior
)

/** Tabs: the chosen one has the text colour and the amber line under it. */
@Composable
fun PrimaryTabRow(selectedTabIndex: Int, modifier: Modifier = Modifier, tabs: @Composable () -> Unit) =
    androidx.compose.material3.PrimaryTabRow(
        selectedTabIndex = selectedTabIndex,
        modifier = modifier,
        containerColor = Color.Transparent,
        contentColor = LocalLook.current.text,
        indicator = {
            TabRowDefaults.PrimaryIndicator(
                Modifier.tabIndicatorOffset(selectedTabIndex, matchContentSize = true),
                width = Dp.Unspecified,
                height = TouchLook.chosenBar,
                color = LocalLook.current.amber
            )
        },
        divider = {},
        tabs = tabs
    )

@Composable
fun PrimaryScrollableTabRow(
    selectedTabIndex: Int,
    modifier: Modifier = Modifier,
    edgePadding: Dp = TouchLook.margin,
    minTabWidth: Dp = 48.dp,
    tabs: @Composable () -> Unit
) = androidx.compose.material3.PrimaryScrollableTabRow(
    selectedTabIndex = selectedTabIndex,
    modifier = modifier,
    containerColor = Color.Transparent,
    contentColor = LocalLook.current.text,
    edgePadding = edgePadding,
    minTabWidth = minTabWidth,
    indicator = {
        TabRowDefaults.PrimaryIndicator(
            Modifier.tabIndicatorOffset(selectedTabIndex, matchContentSize = true),
            width = Dp.Unspecified,
            height = TouchLook.chosenBar,
            color = LocalLook.current.amber
        )
    },
    divider = {},
    tabs = tabs
)
