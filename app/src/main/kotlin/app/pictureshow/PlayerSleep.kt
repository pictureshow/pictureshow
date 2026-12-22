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
    "${((it + 59_999) / 60_000).coerceAtLeast(1)} min left"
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
            if (sleep.fireIfDue(host, now.longValue)) {
                fired()
                break
            }
            if (!sleep.timer.choice.timed) break
            delay(1_000)
        }
    }
    LaunchedEffect(timer.asleep) { host.asleep = timer.asleep }
    return now
}

internal fun PlayerSleepState.fireIfDue(host: PlaybackHostState, nowMs: Long = PlayerSleepState.now()): Boolean {
    if (!timer.due(nowMs, host.ended)) return false
    PlaybackDiagnostics.write("sleep-timer fired choice=${timer.choice} item=${host.item.id} ended=${host.ended}")
    if (!host.ended) host.output.pause()
    timer = timer.fire(host.item.id)
    return true
}

/**
 * A download plays one file per screen, so its next episode, or the same title streamed instead, is a new player. The
 * player that leaves hands its timer to the title it leaves for; any other title starts with none.
 */
internal class PlayerSleepCarry {
    private var left: Pair<String, SleepTimer>? = null

    fun leave(itemId: String, timer: SleepTimer) {
        left = itemId to timer
    }

    fun take(itemId: String): SleepTimer? = left?.takeIf { it.first == itemId }?.second.also { left = null }
}

/** The phone's and tablet's players; touched only from the main thread. */
internal val touchSleepCarry = PlayerSleepCarry()

internal const val DIALOGUE_BOOST_PASSTHROUGH = "Unavailable with passthrough"

internal fun dialogueBoostLabel(mode: app.pictureshow.core.playback.DialogueBoostMode): String = when (mode) {
    app.pictureshow.core.playback.DialogueBoostMode.Off -> "Off"
    app.pictureshow.core.playback.DialogueBoostMode.Dialogue -> "Clear dialogue"
    app.pictureshow.core.playback.DialogueBoostMode.Night -> "Night mode"
}

/** The row's value: the choice, or why there is none while the audio goes out undecoded (PLAY-35). */
internal fun dialogueBoostValue(mode: app.pictureshow.core.playback.DialogueBoostMode, encodedAudio: Boolean): String =
    if (encodedAudio) DIALOGUE_BOOST_PASSTHROUGH else dialogueBoostLabel(mode)

/** The sheet row: self-describing name without an explanatory subline. */
internal fun dialogueBoostChoice(mode: app.pictureshow.core.playback.DialogueBoostMode): String = dialogueBoostLabel(mode)
