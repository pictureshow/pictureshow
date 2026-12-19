/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pictureshow.core.JUMP_LETTERS
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

internal val TOUCH_LETTER_RAIL_WIDTH = 28.dp
private val LETTER_HEIGHT = 18.dp
private val MARKED_LETTER_HEIGHT = 23.dp
private val LETTER_TEXT = 11.dp
private val LETTER_BUBBLE = 56.dp

/** The entry a thumb at [index] of # to Z means: that letter, or the nearest one that has titles. */
internal fun touchRailLetter(letters: List<String>, index: Int): String? {
    val at = index.coerceIn(0, JUMP_LETTERS.lastIndex)
    return letters.minByOrNull { abs(JUMP_LETTERS.indexOf(it) - at) }
}

/**
 * BROWSE-05 on a phone: # to Z down the right edge, for a tap or a thumb sliding along it. A bubble beside the thumb names
 * the letter, and stays with a spinner while [waiting] for that letter's titles. [onLetter] hears every letter the thumb
 * passes, and `settled` once it lifts. A screen reader meets one slider instead of 27 letters.
 */
@Composable
internal fun TouchLetterRail(
    letters: List<String>,
    current: String?,
    waiting: String?,
    onLetter: (letter: String, settled: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /** Puts the current letter on a disc, as the music library draws it. */
    marked: Boolean = false
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val report by rememberUpdatedState(onLetter)
    var held by remember { mutableStateOf<String?>(null) }
    BoxWithConstraints(modifier.width(TOUCH_LETTER_RAIL_WIDTH).fillMaxHeight()) {
        val entry = minOf(if (marked) MARKED_LETTER_HEIGHT else LETTER_HEIGHT, maxHeight / JUMP_LETTERS.size)
        val top = (maxHeight - entry * JUMP_LETTERS.size) / 2
        // A phone on its side has no room for every letter's text: it names every second or third, and all still answer.
        val step = ceil(LETTER_TEXT / entry).toInt().coerceAtLeast(1)
        val textSize = with(density) { LETTER_TEXT.toSp() }
        Column(
            Modifier.offset(y = top).width(TOUCH_LETTER_RAIL_WIDTH).height(entry * JUMP_LETTERS.size).testTag("touch:rail")
                .pointerInput(letters, entry) {
                    awaitEachGesture {
                        var last: String? = null
                        fun move(y: Float) {
                            val letter = touchRailLetter(letters, (y / entry.toPx()).toInt()) ?: return
                            if (letter == last) return
                            last = letter
                            held = letter
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            report(letter, false)
                        }
                        try {
                            val down = awaitFirstDown()
                            down.consume()
                            move(down.position.y)
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                if (change.changedToUp()) {
                                    change.consume()
                                    last?.let { report(it, true) }
                                    break
                                }
                                change.consume()
                                move(change.position.y)
                            }
                        } finally {
                            held = null
                        }
                    }
                }
                .clearAndSetSemantics {
                    contentDescription = "Jump to a letter"
                    stateDescription = current ?: letters.firstOrNull().orEmpty()
                    val at = letters.indexOf(current).coerceAtLeast(0)
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        at.toFloat(),
                        0f..letters.lastIndex.coerceAtLeast(1).toFloat(),
                        (letters.size - 2).coerceAtLeast(0)
                    )
                    setProgress { value ->
                        val letter = letters.getOrNull(value.roundToInt()) ?: return@setProgress false
                        report(letter, true)
                        true
                    }
                }
        ) {
            JUMP_LETTERS.forEachIndexed { index, letter ->
                Box(Modifier.width(TOUCH_LETTER_RAIL_WIDTH).height(entry), contentAlignment = Alignment.Center) {
                    val here = marked && letter == current
                    if (here) {
                        Box(
                            Modifier.wrapContentSize(
                                unbounded = true
                            ).size(20.dp).background(MaterialTheme.colorScheme.primary, CircleShape)
                        )
                    }
                    if (index % step == 0 || here) {
                        Text(
                            letter,
                            // Taller than its share of a short strip: it may stand over its neighbours' gaps, never be cut.
                            Modifier.wrapContentHeight(unbounded = true),
                            fontSize = textSize,
                            lineHeight = textSize,
                            fontWeight = if (letter == current) FontWeight.Bold else FontWeight.Medium,
                            color = when {
                                here -> MaterialTheme.colorScheme.onPrimary
                                letter == current -> MaterialTheme.colorScheme.primary
                                letter in letters -> MaterialTheme.colorScheme.onSurfaceVariant
                                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                            },
                            softWrap = false
                        )
                    }
                }
            }
        }
        (held ?: waiting)?.let { letter ->
            val center = top + entry * JUMP_LETTERS.indexOf(letter) + entry / 2
            LetterBubble(letter, held == null, (center - LETTER_BUBBLE / 2).coerceIn(0.dp, (maxHeight - LETTER_BUBBLE).coerceAtLeast(0.dp)))
        }
    }
}

@Composable
private fun LetterBubble(letter: String, waiting: Boolean, y: Dp) {
    Box(
        // Wider than the strip it belongs to, so it doesn't take the strip's width.
        Modifier.offset(x = -(LETTER_BUBBLE + 12.dp), y = y).wrapContentSize(Alignment.TopStart, unbounded = true).size(LETTER_BUBBLE)
            .background(MaterialTheme.colorScheme.primaryContainer, if (waiting) CircleShape else RoundedCornerShape(16.dp))
            .testTag("touch:rail:bubble").clearAndSetSemantics {},
        contentAlignment = Alignment.Center
    ) {
        if (waiting) CircularProgressIndicator(Modifier.size(LETTER_BUBBLE - 8.dp), color = MaterialTheme.colorScheme.onPrimaryContainer)
        Text(letter, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}
