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

internal fun dialogueBoostLabel(mode: app.pictureshow.core.playback.DialogueBoostMode): String = when (mode) {
    app.pictureshow.core.playback.DialogueBoostMode.Off -> "Off"
    app.pictureshow.core.playback.DialogueBoostMode.Dialogue -> "Dialogue"
    app.pictureshow.core.playback.DialogueBoostMode.Night -> "Night"
}

/** The sheet row: name, then what it does (split at " · " by the row). */
internal fun dialogueBoostChoice(mode: app.pictureshow.core.playback.DialogueBoostMode): String = when (mode) {
    app.pictureshow.core.playback.DialogueBoostMode.Off -> "Off · The soundtrack as mixed"
    app.pictureshow.core.playback.DialogueBoostMode.Dialogue -> "Dialogue · Clearer voices, gentler effects"
    app.pictureshow.core.playback.DialogueBoostMode.Night -> "Night · Clear voices, quiet loud scenes"
}

/**
 * PLAY-35, PLAY-25 style: while audio goes to the receiver undecoded, nothing in the player can shape it, so say so rather
 * than offer a choice that does nothing. [always] also explains a mode that is Off.
 */
internal fun dialogueBoostDetail(
    mode: app.pictureshow.core.playback.DialogueBoostMode,
    passthrough: Boolean,
    always: Boolean = false
): String? = when {
    !passthrough -> null

    mode == app.pictureshow.core.playback.DialogueBoostMode.Off && !always -> null

    else ->
        "Not applied while audio passthrough is active: your receiver decodes this sound. Turn off audio passthrough " +
            "in Settings and reopen playback to use it."
}
