/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import app.pictureshow.core.playback.SleepTimer
import app.pictureshow.core.playback.SleepTimerChoice
import app.pictureshow.core.tr
import kotlinx.coroutines.delay

/** PLAY-34: the sleep timer of one player, shared by every item it plays so a timed choice spans episodes. */
internal class PlayerSleepState(timer: SleepTimer = SleepTimer()) {
    var timer by mutableStateOf(timer)

    companion object {
        fun now(): Long = android.os.SystemClock.elapsedRealtime()
    }
}

/** Null outside a player (and in tests that build an item screen alone): no timer. */
internal val LocalPlayerSleep = compositionLocalOf<PlayerSleepState?> { null }

/** How dark the picture goes once the timer has fired. */
internal const val ASLEEP_DIM = 0.92f

/** "42 min left" on a timed choice's row, or null. */
internal fun sleepTimeLeft(timer: SleepTimer, nowMs: Long): String? = timer.remainingMs(nowMs)?.let {
    tr("{n} min left", "n" to ((it + 59_999) / 60_000).coerceAtLeast(1))
}

/**
 * PLAY-34: runs the viewing's timer while [host] plays, and returns the clock its time left is read by. The timer ticks
 * once a second (and at the end, for End of episode). Firing pauses as the viewer's own pause does (progress keeps
 * reporting, nothing stops) and lets the screen sleep; [onFired] closes what the interface has open and dims the picture.
 */
@Composable
internal fun rememberSleepTimer(host: PlaybackHostState, sleep: PlayerSleepState?, onFired: () -> Unit): MutableLongState {
    val now = remember { mutableLongStateOf(PlayerSleepState.now()) }
    val timer = sleep?.timer ?: SleepTimer()
    val fired by rememberUpdatedState(onFired)
    LaunchedEffect(sleep, timer.choice, timer.startedAtMs, host.ended) {
        if (sleep == null) return@LaunchedEffect
        while (true) {
            now.longValue = PlayerSleepState.now()
            if (sleep.timer.choice == SleepTimerChoice.Off) break
            // A group shares one timeline: a timer set before joining would pause everyone, with no row left to turn it off.
            if (host.output.syncParticipating()) {
                sleep.timer = sleep.timer.choose(SleepTimerChoice.Off, now.longValue)
                break
            }
            if (sleep.fireIfDue(host, now.longValue)) {
                fired()
                break
            }
            delay(1_000)
        }
    }
    LaunchedEffect(timer.asleep) { host.asleep = timer.asleep }
    return now
}

internal fun PlayerSleepState.fireIfDue(host: PlaybackHostState, nowMs: Long = PlayerSleepState.now()): Boolean {
    // While the next episode is on its way the pause would land on the one that is closing: the next player fires instead.
    if (host.switching || host.output.syncParticipating() || !timer.due(nowMs, host.ended)) return false
    // Not shown: a log line.
    PlaybackDiagnostics.write("sleep-timer fired choice=${timer.choice} item=${host.item.id} ended=${host.ended}")
    if (!host.ended) host.output.pause()
    timer = timer.fire(host.item.id)
    return true
}

/**
 * A download plays one file per screen, so its next episode, or the same title streamed instead, is a new player. The
 * player that leaves hands its timer to the title it leaves for; any other title starts with none, and so does that one
 * when it is opened later instead.
 */
internal class PlayerSleepCarry {
    private class Left(val itemId: String, val timer: SleepTimer, val atMs: Long)

    private var left: Left? = null

    fun leave(itemId: String, timer: SleepTimer, nowMs: Long = PlayerSleepState.now()) {
        left = Left(itemId, timer, nowMs)
    }

    fun take(itemId: String, nowMs: Long = PlayerSleepState.now()): SleepTimer? =
        left?.takeIf { it.itemId == itemId && nowMs - it.atMs <= SLEEP_CARRY_MS }?.timer.also { left = null }
}

/** Long enough for the next player to open on a slow phone. */
private const val SLEEP_CARRY_MS = 15_000L

/** Every player on this device, phone and TV alike; touched only from the main thread. */
internal val playerSleepCarry = PlayerSleepCarry()

internal val DIALOGUE_BOOST_PASSTHROUGH: String
    // For translators: passthrough is sound sent undecoded to a receiver or TV.
    get() = tr("Unavailable with passthrough")

internal fun dialogueBoostLabel(mode: app.pictureshow.core.playback.DialogueBoostMode): String = when (mode) {
    app.pictureshow.core.playback.DialogueBoostMode.Off -> tr("Off")
    app.pictureshow.core.playback.DialogueBoostMode.Dialogue -> tr("Clear dialogue")
    app.pictureshow.core.playback.DialogueBoostMode.Night -> tr("Night mode")
}

/** The row's value: the choice, or why there is none while the audio goes out undecoded (PLAY-35). */
internal fun dialogueBoostValue(mode: app.pictureshow.core.playback.DialogueBoostMode, encodedAudio: Boolean): String =
    if (encodedAudio) DIALOGUE_BOOST_PASSTHROUGH else dialogueBoostLabel(mode)

/** The sheet row: self-describing name without an explanatory subline. */
internal fun dialogueBoostChoice(mode: app.pictureshow.core.playback.DialogueBoostMode): String = dialogueBoostLabel(mode)
