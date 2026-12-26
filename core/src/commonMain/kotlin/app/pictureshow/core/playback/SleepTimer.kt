/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.core.trn

/** PLAY-34: the sleep timer's choices, in menu order. */
enum class SleepTimerChoice(val minutes: Int) {
    Off(0),
    EndOfEpisode(0),
    Minutes30(30),
    Minutes60(60),
    Minutes90(90);

    val timed get() = minutes > 0
}

/**
 * PLAY-34: one player's sleep timer. It belongs to the player, not the item, so a timed choice keeps counting across
 * episodes that start by themselves; times are a monotonic clock in milliseconds (wall time keeps running while paused).
 *
 * When it fires the player pauses and dims (asleep) and the timer goes back to Off. A firing also holds the next
 * episode for the item it fired on: nothing starts by itself afterwards, even after the viewer wakes the screen, until a
 * different item plays. End of episode never lets the next episode start by itself; it fires when the item ends.
 */
data class SleepTimer(
    val choice: SleepTimerChoice = SleepTimerChoice.Off,
    val startedAtMs: Long = 0,
    val asleep: Boolean = false,
    val heldItemId: String? = null
) {
    fun choose(next: SleepTimerChoice, nowMs: Long) = copy(choice = next, startedAtMs = nowMs)

    /** Milliseconds left on a timed choice, or null. Never negative. */
    fun remainingMs(nowMs: Long): Long? = if (choice.timed) (startedAtMs + choice.minutes * 60_000L - nowMs).coerceAtLeast(0) else null

    /** True when this moment should fire: a timed choice ran out, or End of episode saw [ended]. */
    fun due(nowMs: Long, ended: Boolean): Boolean = when {
        choice.timed -> nowMs >= startedAtMs + choice.minutes * 60_000L
        choice == SleepTimerChoice.EndOfEpisode -> ended
        else -> false
    }

    fun fire(itemId: String) = SleepTimer(asleep = true, heldItemId = itemId)

    /** The next key or touch wakes the screen; playback stays paused and the hold stays. */
    fun wake() = copy(asleep = false)

    /** Whether the next episode may start by itself (countdown or physical end) while [itemId] is playing. */
    fun allowsAutomaticNext(itemId: String): Boolean = choice != SleepTimerChoice.EndOfEpisode && !asleep && heldItemId != itemId

    /** The quiet "time left" beside the clock: "Sleep 42 min", "Sleep after this episode", or null when Off. */
    fun caption(nowMs: Long, movie: Boolean = false): String? = when {
        choice == SleepTimerChoice.EndOfEpisode -> if (movie) tr("Sleep after this movie") else tr("Sleep after this episode")

        choice.timed -> {
            val left = remainingMs(nowMs) ?: 0
            // For translators: the sleep timer pauses playback in {n} minutes. A short note beside the clock.
            tr("Sleep {n} min", "n" to ((left + 59_999) / 60_000).coerceAtLeast(1))
        }

        else -> null
    }
}

fun sleepTimerLabel(choice: SleepTimerChoice, movie: Boolean = false): String = when (choice) {
    SleepTimerChoice.Off -> trIn("sleep timer", "Off")
    SleepTimerChoice.EndOfEpisode -> if (movie) tr("End of movie") else tr("End of episode")
    else -> trn(choice.minutes, "{n} minute", "{n} minutes")
}
