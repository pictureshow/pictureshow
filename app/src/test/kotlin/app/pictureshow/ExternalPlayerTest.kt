/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import android.content.Intent
import app.pictureshow.core.Server
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A wrong place saved here overwrites the viewer's own, silently. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ExternalPlayerTest {
    private val film = 6_000_000L

    @Test
    fun anAppThatSaysNothingSavesNothing() {
        assertNull(ExternalPlayer.stoppedAt(null, film))
        assertNull(ExternalPlayer.stoppedAt(Intent(), film))
        assertNull(ExternalPlayer.stoppedAt(Intent().putExtra("position", 0), film))
        assertNull(ExternalPlayer.stoppedAt(Intent().putExtra("extra_position", -1L), film))
        assertNull(ExternalPlayer.stoppedAt(Intent().putExtra("position", "soon"), film))
    }

    @Test
    fun thePlaceIsReadInEitherShape() {
        assertEquals(90_000L, ExternalPlayer.stoppedAt(Intent().putExtra("position", 90_000).putExtra("duration", 6_000_000), film))
        assertEquals(90_000L, ExternalPlayer.stoppedAt(Intent().putExtra("extra_position", 90_000L), film))
    }

    @Test
    fun finishedOnlyWhenTheAppSaysSo() {
        val stopped = Intent().putExtra("end_by", "user").putExtra("position", 90_000)
        assertEquals(90_000L, ExternalPlayer.stoppedAt(stopped, film))
        assertEquals(film, ExternalPlayer.stoppedAt(Intent().putExtra("end_by", "playback_completion"), film))
        assertEquals(film, ExternalPlayer.stoppedAt(Intent().putExtra("position", 9_000_000), film))
    }

    /** A title whose length the server doesn't know: its place was saved as zero, over the viewer's own. */
    @Test
    fun aTitleWithoutALengthKeepsTheReportedPlace() {
        assertEquals(90_000L, ExternalPlayer.stoppedAt(Intent().putExtra("position", 90_000), 0))
        assertEquals(90_000L, ExternalPlayer.stoppedAt(Intent().putExtra("extra_position", 90_000L), null))
        assertNull(ExternalPlayer.stoppedAt(Intent().putExtra("end_by", "playback_completion"), 0))
    }

    /** The other app keeps what it is given, so it is given the files' addresses and never the account's key. */
    @Test
    fun theOtherAppNeverGetsTheSignIn() {
        val subtitle = MediaStream(MediaStreamType.Subtitle, 3, "srt", language = "eng", isTextSubtitleStream = true)
        val intent = ExternalPlayer.intent(Server("s", "Home", "https://example.test/jf", "12"), "film", "uhd", "A film", 60_000, subtitle)
        assertEquals("https://example.test/jf/Videos/film/stream?static=true&mediaSourceId=uhd", intent.dataString)

        @Suppress("DEPRECATION")
        val files = intent.extras!!.keySet().associateWith { intent.extras!!.get(it) }
        val subtitles = (files.getValue("subs") as Array<*>).single().toString()
        assertEquals("https://example.test/jf/Videos/film/uhd/Subtitles/3/0/Stream.srt", subtitles)
    }
}
