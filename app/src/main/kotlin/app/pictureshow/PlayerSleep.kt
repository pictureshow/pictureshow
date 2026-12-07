/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.pictureshow.core.playback.SleepTimer

/** PLAY-34: the sleep timer of one player, shared by every item it plays so a timed choice spans episodes. */
internal class PlayerSleepState {
    var timer by mutableStateOf(SleepTimer())

    companion object {
        fun now(): Long = android.os.SystemClock.elapsedRealtime()
    }
}

/** Null outside a player (and in tests that build an item screen alone): no timer. */
internal val LocalPlayerSleep = compositionLocalOf<PlayerSleepState?> { null }

internal const val DIALOGUE_BOOST_PASSTHROUGH = "Unavailable with passthrough"

internal fun dialogueBoostLabel(mode: app.pictureshow.core.playback.DialogueBoostMode): String = when (mode) {
    app.pictureshow.core.playback.DialogueBoostMode.Off -> "Off"
    app.pictureshow.core.playback.DialogueBoostMode.Dialogue -> "Clear dialogue"
    app.pictureshow.core.playback.DialogueBoostMode.Night -> "Night mode"
}

/** The sheet row: self-describing name without an explanatory subline. */
internal fun dialogueBoostChoice(mode: app.pictureshow.core.playback.DialogueBoostMode): String = dialogueBoostLabel(mode)
