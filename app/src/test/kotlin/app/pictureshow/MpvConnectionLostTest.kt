/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.Context
import android.os.Looper
import android.view.Surface
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import app.pictureshow.mpv.MpvEvent
import java.util.concurrent.LinkedBlockingQueue
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** PLAY-20: mpv says "end of file" for a film whose connection was lost; that must not count as having watched it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = android.app.Application::class)
class MpvConnectionLostTest {
    private val events = LinkedBlockingQueue<MpvEvent>()
    private val mpv = object : MpvApi {
        override fun create(context: Context) = 1L
        override fun setOptionString(handle: Long, name: String, value: String) = 0
        override fun initialize(handle: Long) = 0
        override fun requestLogMessages(handle: Long, level: String) = 0
        override fun observeProperty(handle: Long, replyId: Long, name: String, format: Int) = 0
        override fun waitEvent(handle: Long, timeoutSeconds: Double): MpvEvent? = events.take()
        override fun destroy(handle: Long) = Unit
        override fun command(handle: Long, args: Array<String>) = 0
        override fun getPropertyString(handle: Long, name: String): String? = null
        override fun getPropertyLong(handle: Long, name: String) = 0L
        override fun getPropertyFlag(handle: Long, name: String) = 0
        override fun setPropertyString(handle: Long, name: String, value: String) = 0
        override fun setPropertyDouble(handle: Long, name: String, value: Double) = 0
        override fun setPropertyLong(handle: Long, name: String, value: Long) = 0
        override fun setPropertyFlag(handle: Long, name: String, value: Boolean) = 0
        override fun attachSurface(handle: Long, surface: Surface) = 0
        override fun detachSurface(handle: Long) = 0
    }

    @AfterTest fun stop() {
        events += event(MpvEvent.SHUTDOWN)
    }

    private fun event(id: Int, name: String? = null, flag: Long = 0, number: Double = 0.0) =
        MpvEvent(id, 0, 0, name, 1, null, flag, number, MpvEvent.END_EOF, null)

    /** Plays from 40:00 to 40:05 of a two-hour film, then says what [ending] says. */
    private fun play(cut: Boolean, startSeconds: Int = 2_400, ending: (MpvPlayer) -> List<MpvEvent>): MpvPlayer {
        val source = MpvSource(
            url = "http://127.0.0.1:1/secret/stream",
            title = "Title",
            itemId = "item",
            startMs = startSeconds * 1_000L,
            durationMs = 7_200_000,
            streams = emptyList(),
            externalSubtitles = emptyList(),
            transcoding = false,
            spdif = emptyList(),
            cut = { cut }
        )
        val player = MpvPlayer(ApplicationProvider.getApplicationContext(), source, mpv)
        player.prepare()
        player.play()
        send(listOf(event(MpvEvent.FILE_LOADED), event(MpvEvent.PLAYBACK_RESTART)))
        send((0..5).map { event(MpvEvent.PROPERTY_CHANGE, "time-pos", number = startSeconds + it.toDouble()) })
        send(ending(player))
        return player
    }

    private fun send(list: List<MpvEvent>) {
        events += list
        val deadline = System.nanoTime() + 5_000_000_000
        while (events.isNotEmpty() && System.nanoTime() < deadline) Thread.sleep(5)
        Thread.sleep(50)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private val atTheEnd = listOf(
        event(MpvEvent.PROPERTY_CHANGE, "time-pos", number = 7_200.0),
        event(MpvEvent.PROPERTY_CHANGE, "eof-reached", flag = 1),
        event(MpvEvent.END_FILE)
    )

    @Test fun aLostConnectionIsAFailureWhereTheFilmLastPlayed() {
        val player = play(cut = true) { atTheEnd }
        assertEquals(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, player.playerError?.errorCode)
        assertEquals(Player.STATE_IDLE, player.playbackState)
        assertEquals(2_405_000, player.currentPosition)
        player.release()
    }

    @Test fun aSeekPastWhatHadArrivedGoesBackToWhereTheFilmLastPlayed() {
        val player = play(cut = true) {
            it.seekTo(6_000_000)
            atTheEnd
        }
        assertEquals(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, player.playerError?.errorCode)
        assertEquals(2_405_000, player.currentPosition)
        player.release()
    }

    @Test fun aFilmThatArrivedWholeEnds() {
        val player = play(cut = false, startSeconds = 7_195) { atTheEnd }
        assertNull(player.playerError)
        assertEquals(Player.STATE_ENDED, player.playbackState)
        player.release()
    }
}
