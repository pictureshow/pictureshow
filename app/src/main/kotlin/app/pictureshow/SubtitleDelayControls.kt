/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.playback.SubtitleTiming
import java.util.Locale
import kotlinx.coroutines.delay

/** PLAY-11 (core `SubtitleTiming.label`) without its "Timing: " prefix, for the Subtitles sheet's row value. */
internal fun subtitleDelayValue(delayMs: Int): String =
    SubtitleTiming.label(delayMs).removePrefix("Timing: ").replaceFirstChar { it.uppercase() }

/**
 * The Subtitle delay sheet's body, reached from the Subtitles sheet: the value large, then Earlier, Later and Reset as
 * sheet rows. Left/Right anywhere in it nudge by 0.1 s, so a viewer can tune while watching the picture.
 */
@Composable
internal fun SubtitleDelayControls(delayMs: Int, enabled: Boolean, onChange: (Int) -> Unit) {
    fun adjust(amount: Int) = onChange((delayMs + amount).coerceIn(-10_000, 10_000))
    val state = String.format(Locale.ROOT, "%+.1f s", delayMs / 1000.0)
    Column(
        Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
            if (!enabled || event.type != KeyEventType.KeyDown) {
                false
            } else {
                when (event.key) {
                    Key.DirectionLeft -> {
                        adjust(-100)
                        true
                    }
                    Key.DirectionRight -> {
                        adjust(100)
                        true
                    }
                    else -> false
                }
            }
        },
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(SubtitleTiming.label(delayMs), style = MaterialTheme.typography.headlineSmall, color = Color.White)
            Text(
                SubtitleTiming.HELP,
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFB8BFCE),
                modifier = Modifier.padding(top = 6.dp)
            )
        }
        TvSheetLinkRow(
            "Subtitles earlier",
            { adjust(-100) },
            Modifier.testTag("delay:earlier").semantics { stateDescription = state },
            value = "−0.1 s",
            enabled = enabled && delayMs > -10_000,
            indent = false,
            chevron = false
        )
        TvSheetLinkRow(
            "Subtitles later",
            { adjust(100) },
            Modifier.testTag("delay:later").semantics { stateDescription = state },
            value = "+0.1 s",
            enabled = enabled && delayMs < 10_000,
            indent = false,
            chevron = false
        )
        TvSheetLinkRow(
            "Reset subtitle delay",
            { onChange(0) },
            Modifier.testTag("delay:reset").semantics { stateDescription = state },
            enabled = enabled,
            indent = false,
            chevron = false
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
