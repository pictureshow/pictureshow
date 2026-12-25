/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.counted
import app.pictureshow.core.decimal
import app.pictureshow.core.playback.SubtitleTiming
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.tv.Rest
import app.pictureshow.tv.RowShape
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TvLook
import kotlin.math.abs
import kotlinx.coroutines.delay

/** PLAY-11's wording (core `SubtitleTiming.label`) without its "Timing: ", for the Subtitles sheet's row value. */
internal fun subtitleDelayValue(delayMs: Int): String {
    val value = SubtitleTiming.normalize(delayMs)
    val amount = counted(abs(value))
    return when {
        value == 0 -> tr("In sync")
        value > 0 -> tr("+{n} ms (later)", "n" to amount)
        else -> tr("−{n} ms (earlier)", "n" to amount)
    }
}

/**
 * PLAY-11 on TV: a small card over the picture, so the whole line being timed stays in view. The value has focus:
 * Left shows subtitles earlier, Right later, by 0.1 s, faster while the button is held. Down reaches Reset; OK is done.
 */
@Composable
internal fun SubtitleDelayBar(
    delayMs: Int,
    onChange: (Int, Boolean) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    /** PLAY-64 times the sound with the same card. */
    audio: Boolean = false
) {
    val name = if (audio) tr("Audio delay") else tr("Subtitle delay")
    val value = remember { FocusRequester() }
    val reset = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val lastStepAt = remember { longArrayOf(0) }
    // A held button can repeat before the next frame, so each step starts from the last one, not from what's drawn.
    val live = remember { intArrayOf(delayMs) }
    SideEffect { live[0] = delayMs }
    fun change(next: Int, held: Boolean) {
        live[0] = next
        onChange(next, held)
    }
    // For translators: a delay in seconds, with its sign: "+0.5 s".
    val state = tr("{n} s", "n" to (if (delayMs < 0) "-" else "+") + decimal(abs(delayMs) / 1000.0, 1, fixed = true))
    Column(
        modifier.width(
            480.dp
        ).background(tvSheetColor(), RoundedCornerShape(TvLook.panelRadius)).padding(horizontal = 20.dp, vertical = 14.dp)
            .testTag("delay:bar"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            name,
            style = MaterialTheme.typography.titleSmall,
            color = DarkLook.second,
            // The panel itself already says its name.
            modifier = Modifier.clearAndSetSemantics { hideFromAccessibility() }
        )
        val content = if (focused) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
        Row(
            Modifier.fillMaxWidth().heightIn(min = TV_SHEET_ROW_HEIGHT)
                .background(
                    if (focused) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
                    RoundedCornerShape(TvLook.pictureRadius)
                )
                .testTag("delay:value")
                .semantics(mergeDescendants = false) {
                    contentDescription = name
                    stateDescription = state
                }
                .focusRequester(value)
                .focusProperties { down = if (delayMs != 0) reset else FocusRequester.Cancel }
                .onFocusChanged { focused = it.isFocused }
                .onPreviewKeyEvent { event ->
                    val direction = when (event.key) {
                        Key.DirectionLeft -> -1
                        Key.DirectionRight -> 1
                        else -> return@onPreviewKeyEvent false
                    }
                    if (event.type == KeyEventType.KeyDown) {
                        val native = event.nativeKeyEvent
                        if (native.repeatCount == 0) {
                            lastStepAt[0] = native.eventTime
                            change(SubtitleTiming.step(live[0], direction), false)
                        } else if (native.eventTime - lastStepAt[0] >= SubtitleTiming.HELD_EVERY_MS) {
                            lastStepAt[0] = native.eventTime
                            change(SubtitleTiming.heldStep(live[0], direction, native.eventTime - native.downTime), true)
                        }
                    }
                    true
                }
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDone),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val earlier = if (audio) tr("Audio earlier") else tr("Subtitles earlier")
            val sooner = "‹  " + trIn("subtitle timing", "Earlier")
            DelayEnd(sooner, earlier, "delay:earlier", state, content, SubtitleTiming.canStep(delayMs, -1)) {
                change(SubtitleTiming.step(live[0], -1), false)
            }
            Text(
                subtitleDelayValue(delayMs),
                style = MaterialTheme.typography.titleMedium,
                color = content,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.weight(1f).clearAndSetSemantics { hideFromAccessibility() }
            )
            val later = if (audio) tr("Audio later") else tr("Subtitles later")
            val further = trIn("subtitle timing", "Later") + "  ›"
            DelayEnd(further, later, "delay:later", state, content, SubtitleTiming.canStep(delayMs, 1)) {
                change(SubtitleTiming.step(live[0], 1), false)
            }
        }
        // Keeps its place at zero, so the card never changes size under the viewer.
        app.pictureshow.tv.Button(
            onClick = {
                value.requestFocus()
                change(0, false)
            },
            enabled = delayMs != 0,
            contentPadding = PaddingValues(horizontal = 16.dp),
            modifier = Modifier.height(36.dp).focusRequester(reset).focusProperties { up = value }.testTag("delay:reset")
                .semantics { stateDescription = state },
            rest = Rest.Clear,
            shape = RowShape
        ) { Text(tr("Reset"), style = MaterialTheme.typography.bodyMedium) }
    }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        value.requestFocus()
    }
}

/** Earlier and Later name what Left and Right do. A pointer or a screen reader can press them; the remote never lands on them. */
@Composable
private fun DelayEnd(label: String, description: String, tag: String, state: String, color: Color, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxHeight().focusProperties { canFocus = false }
            .clickable(remember { MutableInteractionSource() }, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp).testTag(tag)
            .semantics(mergeDescendants = true) {
                contentDescription = description
                stateDescription = state
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = color.copy(alpha = if (enabled) 0.75f else 0.35f),
            modifier = Modifier.clearAndSetSemantics { }
        )
    }
}

/**
 * An Earlier or Later button (the sign of [direction]; 0 is Reset) that keeps stepping while a finger holds it.
 * Returns its click: one step, unless the press that just ended was a hold.
 */
@Composable
internal fun rememberHeldDelayPress(
    source: InteractionSource,
    direction: Int,
    delayMs: () -> Int,
    onChange: (Int, Boolean) -> Unit
): () -> Unit {
    val pressed by source.collectIsPressedAsState()
    val current by rememberUpdatedState(delayMs)
    val change by rememberUpdatedState(onChange)
    val stepped = remember { booleanArrayOf(false) }
    LaunchedEffect(pressed) {
        if (!pressed || direction == 0) return@LaunchedEffect
        stepped[0] = false
        val started = withFrameMillis { it }
        delay(HOLD_STARTS_MS)
        while (true) {
            stepped[0] = true
            change(SubtitleTiming.heldStep(current(), direction, withFrameMillis { it } - started), true)
            delay(SubtitleTiming.HELD_EVERY_MS)
        }
    }
    return {
        if (stepped[0]) stepped[0] = false else change(if (direction == 0) 0 else SubtitleTiming.step(current(), direction), false)
    }
}

/** As long as Android's own key repeat waits, so a tap is never a hold. */
private const val HOLD_STARTS_MS = 400L
