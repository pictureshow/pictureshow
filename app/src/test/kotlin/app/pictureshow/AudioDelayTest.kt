/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.audio.AudioSink
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** PLAY-64. The sign and the scale would be wrong silently: the sound is only a little off either way. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class AudioDelayTest {
    private var position = 5_000_000L
    private val engine = java.lang.reflect.Proxy.newProxyInstance(
        AudioSink::class.java.classLoader,
        arrayOf(AudioSink::class.java)
    ) { _, method, _ -> if (method.name == "getCurrentPositionUs") position else null } as AudioSink

    @Test fun laterSoundRunsThePictureAheadAndEarlierSoundHoldsIt() {
        val delay = AudioDelay()
        val sink = DelayedAudioSink(engine, delay)
        assertEquals(5_000_000L, sink.getCurrentPositionUs(false))
        delay.set(300)
        assertEquals(5_300_000L, sink.getCurrentPositionUs(false))
        delay.set(-200)
        assertEquals(4_800_000L, sink.getCurrentPositionUs(false))
    }

    @Test fun theDelayIsTimeOnTheClockAtAnySpeed() {
        val delay = AudioDelay().apply { set(300) }
        val sink = DelayedAudioSink(engine, delay)
        sink.setPlaybackParameters(PlaybackParameters(2f))
        assertEquals(5_600_000L, sink.getCurrentPositionUs(false))
    }

    @Test fun anUnknownPositionStaysUnknown() {
        position = AudioSink.CURRENT_POSITION_NOT_SET
        val sink = DelayedAudioSink(engine, AudioDelay().apply { set(300) })
        assertEquals(AudioSink.CURRENT_POSITION_NOT_SET, sink.getCurrentPositionUs(false))
    }
}
