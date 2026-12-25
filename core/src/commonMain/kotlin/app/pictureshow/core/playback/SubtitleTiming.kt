/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

import app.pictureshow.core.counted
import app.pictureshow.core.tr

/**
 * PLAY-11: one viewing's subtitle timing. Positive shows captions later than their authored time; 100 ms steps,
 * bounded to ±10 s. The wording is the web and Apple panel's ("Timing: +300 ms (later)").
 */
object SubtitleTiming {
    const val STEP_MS = 100
    const val LIMIT_MS = 10_000

    // For translators: "Later" is the button beside it.
    val HELP: String get() = tr("Use Later if captions appear too early.")
    val BURNED_IN: String get() = tr("These subtitles are encoded into the video. Timing and appearance cannot be changed.")

    /** What the timing section shows for the selected subtitle. */
    enum class Section { Hidden, BurnedIn, Controls }

    /** Off hides the section; a subtitle the server draws into the video gets one line and no controls. */
    fun section(subtitleOn: Boolean, burnedIn: Boolean): Section = when {
        !subtitleOn -> Section.Hidden
        burnedIn -> Section.BurnedIn
        else -> Section.Controls
    }

    /** Any stored or typed value lands on the 100 ms grid inside the bounds (toward zero). */
    fun normalize(ms: Int): Int = ms.coerceIn(-LIMIT_MS, LIMIT_MS) / STEP_MS * STEP_MS

    /** The delay after one Earlier (negative) or Later (positive) press. */
    fun step(ms: Int, direction: Int): Int = normalize(normalize(ms) + direction.coerceIn(-1, 1) * STEP_MS)

    /** How often a held button steps. */
    const val HELD_EVERY_MS = 100L

    /**
     * The delay after one more step of a button held for [heldMs]: 0.1 s at a time for the first second, then 0.2 s,
     * then 0.5 s from two seconds on. Bigger steps land on their own multiples, so letting go gives a round number.
     */
    fun heldStep(ms: Int, direction: Int, heldMs: Long): Int {
        val size = when {
            heldMs < 1_000 -> STEP_MS
            heldMs < 2_000 -> 2 * STEP_MS
            else -> 5 * STEP_MS
        }
        val from = normalize(ms)
        return normalize(
            when {
                direction > 0 -> (from.floorDiv(size) + 1) * size
                direction < 0 -> -((-from).floorDiv(size) + 1) * size
                else -> from
            }
        )
    }

    /** False at a bound, so the button can say it can't go further. */
    fun canStep(ms: Int, direction: Int): Boolean = direction != 0 && step(ms, direction) != normalize(ms)

    /** "Timing: in sync", or the signed delay and which way it moves the captions. */
    fun label(ms: Int): String {
        val value = normalize(ms)
        val amount = "amount" to counted(kotlin.math.abs(value))
        return when {
            value == 0 -> tr("Timing: in sync")
            value > 0 -> tr("Timing: +{amount} ms (later)", amount)
            else -> tr("Timing: −{amount} ms (earlier)", amount)
        }
    }

    /** The same without "Timing", for a row already called that. */
    fun value(ms: Int): String {
        val value = normalize(ms)
        val amount = "amount" to counted(kotlin.math.abs(value))
        return when {
            // For translators: the subtitles are shown exactly when the file says.
            value == 0 -> tr("In sync")
            value > 0 -> tr("+{amount} ms (later)", amount)
            else -> tr("−{amount} ms (earlier)", amount)
        }
    }
}
