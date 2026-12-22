/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import app.pictureshow.core.playback.SubtitleTiming

/** PLAY-64: how much later than the picture the sound plays. Negative plays it earlier. Same bounds and steps as subtitles. */
internal class AudioDelay {
    @Volatile
    var milliseconds: Int = 0
        private set

    fun set(milliseconds: Int): Boolean {
        val next = SubtitleTiming.normalize(milliseconds)
        if (next == this.milliseconds) return false
        this.milliseconds = next
        return true
    }
}

/**
 * The sound is the player's clock, so reporting it [delay] further on shows the picture that much ahead of it, and further
 * back holds the picture. Nothing is decoded again, so it moves while playing, and a receiver decoding the sound itself is
 * delayed as well.
 */
internal class DelayedAudioSink(sink: AudioSink, private val delay: AudioDelay) : ForwardingAudioSink(sink) {
    private var speed = 1f

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        speed = playbackParameters.speed
        super.setPlaybackParameters(playbackParameters)
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val position = super.getCurrentPositionUs(sourceEnded)
        if (position == AudioSink.CURRENT_POSITION_NOT_SET) return position
        return position + (delay.milliseconds * 1_000L * speed).toLong()
    }
}
