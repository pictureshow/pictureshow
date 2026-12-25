/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import app.pictureshow.core.playback.PlaybackSpeeds
import app.pictureshow.core.tr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class PlaybackSpeedState(val speed: Float = 1f, val encodedAudio: Boolean = false, val message: String? = null)

/** Owned by a viewing's output, so a decoder replacement cannot reset its speed. */
internal class ViewingPlaybackSpeed {
    private val mutable = MutableStateFlow(PlaybackSpeedState())
    private var temporaryRate: Float? = null

    /** Group timing changes output without replacing the viewer's own speed selection or feedback. */
    fun syncRate(rate: Float, player: Player?) {
        temporaryRate = rate
        apply(player)
    }

    fun endSyncRate(player: Player?) {
        if (temporaryRate == null) return
        temporaryRate = null
        apply(player)
    }
    val state = mutable.asStateFlow()

    /** SET-27: the speed this viewing starts at, before its first player. Sound that can't change speed still plays at 1x. */
    fun startAt(speed: Float) {
        if (speed in PlaybackSpeeds.choices) mutable.value = mutable.value.copy(speed = speed)
    }

    fun select(speed: Float, player: Player?) {
        if (!PlaybackSpeeds.allowed(speed, mutable.value.encodedAudio)) return
        mutable.value = mutable.value.copy(speed = speed, message = if (mutable.value.encodedAudio) PlaybackSpeeds.ENCODED_AUDIO else null)
        apply(player)
    }

    fun audioOutput(encoded: Boolean, player: Player?) {
        mutable.value =
            if (encoded) {
                PlaybackSpeedState(
                    1f,
                    true,
                    PlaybackSpeeds.ENCODED_AUDIO
                )
            } else {
                mutable.value.copy(encodedAudio = false, message = null)
            }
        apply(player)
    }

    fun apply(player: Player?) {
        if (player == null) return
        if (!player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) {
            mutable.value = mutable.value.copy(speed = 1f, message = tr("This player cannot change playback speed."))
            return
        }
        val rate = if (mutable.value.encodedAudio) 1f else temporaryRate ?: mutable.value.speed
        player.playbackParameters = PlaybackParameters(rate, 1f)
    }

    fun observed(parameters: PlaybackParameters, current: PlaybackParameters = parameters) {
        if (parameters != current || temporaryRate != null) return
        if (parameters.speed != mutable.value.speed) {
            mutable.value =
                mutable.value.copy(
                    speed = parameters.speed,
                    message = tr(
                        "The current audio output adjusted playback speed to {speed}.",
                        "speed" to PlaybackSpeeds.label(parameters.speed)
                    )
                )
        }
    }
}
