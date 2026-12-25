/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */

/**
 * The television's controls. Each rests quietly and turns white with dark ink under the remote, without growing, so the one
 * white thing on a screen is where the viewer is. Screens pass what a control says and does; how it looks is decided here.
 */
package app.pictureshow.tv

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.ProvideTextStyle
import androidx.tv.material3.Text
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.Motion
import app.pictureshow.ui.TvLook
import app.pictureshow.ui.TvType

/** What a control has behind it while the remote is elsewhere. */
enum class Rest(internal val fill: Color) {
    /** A button: the quiet fill. */
    Quiet(DarkLook.quietButton),

    /** A row, a tab, an icon in a bar: nothing. */
    Clear(Color.Transparent),

    /** On top of a picture: page colour, so it reads on any of it. */
    OverPicture(DarkLook.overPicture),

    /** Inside a row that is already white: a faint dark fill, and dark with white ink under the remote. */
    OnWhite(DarkLook.onFocus.copy(alpha = .13f)),

    /** Drawn as if the remote were on it: OK does this, though the focus is on the picture. */
    Lit(DarkLook.focus),

    /** What is inside draws its own focus: a picture's ring, a round button above its label. */
    Bare(Color.Transparent)
}

/** Fully round while the row is one line tall; a taller row keeps the same corner. */
val RowShape: Shape = RoundedCornerShape(TvLook.settingsRow / 2)

/** 1 under the remote, 0 at rest, on the look's own timing; read it while drawing, so a move of focus composes nothing. */
@Composable
internal fun focusFraction(focused: Boolean) = animateFloatAsState(
    if (focused) 1f else 0f,
    tween(if (focused) Motion.focusIn else Motion.focusOut, easing = Motion.curve),
    label = "focus"
)

/** True inside a control that has the remote: a switch or a mark in it turns to colours that read on white. */
val LocalOnWhite = staticCompositionLocalOf { false }

/**
 * A press counts only where it began. Holding OK on a card opens a menu or a page while the key is still down, and Android
 * sends its repeats and its release to whatever is there by then, which would press the first thing on it.
 */
internal fun Modifier.ownPress(): Modifier = composed {
    val began = remember { booleanArrayOf(false) }
    onFocusChanged { if (!it.hasFocus) began[0] = false }.onPreviewKeyEvent { event ->
        if (event.key != Key.DirectionCenter && event.key != Key.Enter && event.key != Key.NumPadEnter) return@onPreviewKeyEvent false
        if (event.type == KeyEventType.KeyDown) {
            if (event.nativeKeyEvent.repeatCount == 0) began[0] = true
            !began[0]
        } else {
            val own = began[0]
            began[0] = false
            !own
        }
    }
}

/** The one pressable every TV control is made of. [on] is what the viewer chose or switched on: amber at rest. */
@Composable
fun Surface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    rest: Rest = Rest.Quiet,
    on: Boolean = false,
    tint: Color? = null,
    shape: Shape = RowShape,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val hasRemote by source.collectIsFocusedAsState()
    val focused = hasRemote && rest != Rest.Bare
    val fraction by focusFraction(focused)
    val ink = when {
        rest == Rest.OnWhite -> if (focused) DarkLook.focus else DarkLook.onFocus
        focused || rest == Rest.Lit -> if (enabled) DarkLook.onFocus else DarkLook.onFocus.copy(alpha = .6f)
        !enabled -> DarkLook.quiet.copy(alpha = .6f)
        on -> DarkLook.amber
        tint != null -> tint
        rest == Rest.Clear -> DarkLook.second
        else -> DarkLook.text
    }
    androidx.tv.material3.Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        enabled = enabled,
        modifier = modifier.ownPress(),
        shape = ClickableSurfaceDefaults.shape(if (rest == Rest.Bare) RingRoom else shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = ink,
            focusedContainerColor = Color.Transparent,
            focusedContentColor = ink,
            pressedContainerColor = Color.Transparent,
            pressedContentColor = ink,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = ink
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = Motion.pressScale),
        border = ClickableSurfaceDefaults.border(
            border = Border.None,
            focusedBorder = Border.None,
            pressedBorder = Border.None,
            disabledBorder = Border.None,
            focusedDisabledBorder = Border.None
        ),
        interactionSource = source
    ) {
        Box(
            Modifier.matchParentSize().drawBehind {
                val fill = lerp(rest.fill, if (rest == Rest.OnWhite) DarkLook.onFocus else DarkLook.focus, fraction)
                if (fill.alpha > 0f) drawRect(if (enabled) fill else fill.copy(alpha = fill.alpha * .6f))
            }
        )
        CompositionLocalProvider(LocalContentColor provides ink, LocalOnWhite provides (focused || rest == Rest.Lit)) { content() }
    }
}

@Composable
fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    rest: Rest = Rest.Quiet,
    on: Boolean = false,
    tint: Color? = null,
    shape: Shape = CircleShape,
    contentPadding: PaddingValues = PaddingValues(horizontal = TvLook.buttonPadding, vertical = 9.dp),
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit
) {
    Surface(
        onClick, modifier.semantics { role = Role.Button }, onLongClick, enabled, rest, on, tint, shape, interactionSource
    ) {
        ProvideTextStyle(TvType.button) {
            Row(
                Modifier.defaultMinSize(minWidth = 58.dp, minHeight = TvLook.buttonHeight).padding(contentPadding)
                    .align(Alignment.Center),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = content
            )
        }
    }
}

/** A round button with an icon in it. */
@Composable
fun IconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    rest: Rest = Rest.Quiet,
    on: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable BoxScope.() -> Unit
) {
    Surface(
        onClick, modifier.semantics { role = Role.Button }, onLongClick, enabled, rest, on, null, CircleShape, interactionSource
    ) {
        Box(Modifier.defaultMinSize(TvLook.roundButton, TvLook.roundButton).align(Alignment.Center), Alignment.Center, content = content)
    }
}

/** A round button with its label under it. The two are one target; the disc is what turns white. */
@Composable
fun RoundButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    labelModifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: @Composable (focused: Boolean) -> Unit
) = RoundButton({
    // "Mark watched" is a little wider than its cell, which grows for it: two labels side by side never touch.
    val widest = (TvLook.roundButtonCell + 20.dp) * LocalDensity.current.fontScale.coerceAtLeast(1f)
    Text(
        label,
        labelModifier.widthIn(max = widest).padding(horizontal = 4.dp),
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
    )
}, onClick, modifier, enabled, icon)

@Composable
fun RoundButton(
    label: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: @Composable (focused: Boolean) -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val fraction by focusFraction(focused)
    val larger = LocalDensity.current.fontScale.coerceAtLeast(1f)
    Surface(onClick, modifier.semantics { role = Role.Button }, null, enabled, Rest.Bare, interactionSource = source) {
        Column(
            Modifier.widthIn(min = TvLook.roundButtonCell * larger),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(TvLook.roundButtonLabelGap)
        ) {
            Box(
                Modifier.size(TvLook.roundButton).drawBehind {
                    val fill = lerp(DarkLook.quietButton, DarkLook.focus, fraction)
                    drawCircle(if (enabled) fill else fill.copy(alpha = fill.alpha * .6f))
                },
                contentAlignment = Alignment.Center
            ) {
                CompositionLocalProvider(
                    LocalContentColor provides if (focused) DarkLook.onFocus else LocalContentColor.current,
                    LocalOnWhite provides focused
                ) { icon(focused) }
            }
            CompositionLocalProvider(LocalContentColor provides if (enabled) DarkLook.text else DarkLook.quiet) {
                ProvideTextStyle(TvType.small, label)
            }
        }
    }
}

/** A pill in a bar over a list. One that is set to something says so in amber. */
@Composable
fun Pill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Null for a pill that is only pressed, never set. */
    selected: Boolean? = null,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val said = modifier.semantics {
        role = Role.Button
        if (selected != null) this.selected = selected
    }
    Surface(onClick, said, onLongClick, enabled, on = selected == true, shape = CircleShape) {
        ProvideTextStyle(TvType.cardTitle) {
            Row(
                Modifier.heightIn(min = TvLook.pillHeight).padding(horizontal = 14.dp, vertical = 7.dp).align(Alignment.Center),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                leadingIcon?.invoke()
                content()
            }
        }
    }
}

@Composable
fun FilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) = Pill(onClick, modifier, selected, enabled, null, leadingIcon, content)

@Composable
fun AssistChip(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) = Pill(onClick, modifier, null, enabled, null, leadingIcon, content)

/** A row in a list, a sheet or Settings: name left, value right. */
@Composable
fun ListItem(
    selected: Boolean,
    onClick: () -> Unit,
    headlineContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    supportingContent: (@Composable () -> Unit)? = null,
    leadingContent: (@Composable BoxScope.() -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    tint: Color? = null,
    interactionSource: MutableInteractionSource? = null
) {
    Surface(
        onClick = onClick,
        modifier = modifier.semantics { this.selected = selected },
        onLongClick = onLongClick,
        enabled = enabled,
        rest = Rest.Clear,
        tint = tint ?: DarkLook.text,
        interactionSource = interactionSource
    ) {
        val main = LocalContentColor.current
        val side = if (LocalOnWhite.current || !enabled) main else DarkLook.second
        Row(
            Modifier.heightIn(min = TvLook.settingsRow).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            leadingContent?.let {
                CompositionLocalProvider(LocalContentColor provides side) { Box(contentAlignment = Alignment.Center, content = it) }
            }
            Column(Modifier.weight(1f)) {
                ProvideTextStyle(TvType.body) { headlineContent() }
                supportingContent?.let {
                    CompositionLocalProvider(LocalContentColor provides side) { ProvideTextStyle(TvType.small) { it() } }
                }
            }
            trailingContent?.let {
                CompositionLocalProvider(LocalContentColor provides side) { ProvideTextStyle(TvType.body) { it() } }
            }
        }
    }
}

/** Amber when on. On the white row under the remote it turns dark, with an amber knob: amber on white can't be read. */
@Composable
fun Switch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val white = LocalOnWhite.current
    val travel by animateFloatAsState(if (checked) 1f else 0f, tween(Motion.focusIn, easing = Motion.curve), label = "switch")
    val track = when {
        checked -> if (white) DarkLook.onFocus else DarkLook.amber
        else -> if (white) DarkLook.onFocus.copy(alpha = .25f) else DarkLook.track
    }
    val knob = when {
        checked -> if (white) DarkLook.amber else DarkLook.onAmber
        else -> if (white) DarkLook.onFocus.copy(alpha = .7f) else DarkLook.switchOffKnob
    }
    val inset: Dp = (TvLook.switchHeight - TvLook.switchKnob) / 2
    Box(
        modifier.size(TvLook.switchWidth, TvLook.switchHeight)
            .background(if (enabled) track else track.copy(alpha = track.alpha * .4f), CircleShape),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            Modifier.offset { IntOffset((inset + (TvLook.switchWidth - TvLook.switchKnob - inset * 2) * travel).roundToPx(), 0) }
                .size(TvLook.switchKnob).background(knob, CircleShape)
        )
    }
}

/** The chosen one of several: an amber ring with its middle filled. */
@Composable
fun RadioButton(selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val white = LocalOnWhite.current
    val mark = when {
        white -> DarkLook.onFocus
        selected -> DarkLook.amber
        else -> DarkLook.quiet
    }.let { if (enabled) it else it.copy(alpha = .4f) }
    Box(modifier.size(20.dp).border(2.dp, mark, CircleShape), contentAlignment = Alignment.Center) {
        if (selected) Box(Modifier.size(10.dp).background(mark, CircleShape))
    }
}
