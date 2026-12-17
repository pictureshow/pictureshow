/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import android.graphics.Rect
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PictureBand
import app.pictureshow.core.playback.PlayDecision
import app.pictureshow.core.playback.PlayMethod
import app.pictureshow.core.playback.SubtitleDeliveryMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class PictureZoomStateTest {
    private val band = PictureBand(0.3597f, 0.6761f)

    @Test fun theViewersChoiceHoldsWhateverTheWatchDecidesLater() {
        val zoom = PictureZoomState()
        zoom.decide(band)
        assertTrue(zoom.zoomed)
        zoom.toggle()
        assertFalse(zoom.zoomed)
        zoom.decide(band)
        assertFalse("a later finding must not undo the viewer's Whole frame", zoom.zoomed)
        zoom.decide(null)
        zoom.toggle()
        assertTrue("the band is kept after a zoom out, so the button can zoom back in", zoom.zoomed)
    }

    @Test fun aZoomOutByTheWatchKeepsTheButton() {
        val zoom = PictureZoomState()
        zoom.decide(band)
        zoom.decide(null)
        assertFalse(zoom.zoomed)
        assertTrue(zoom.offered)
    }

    @Test fun subtitlesKeepToTheBandOnScreen() {
        // A 9:16 frame zoomed on a 1920x1080 screen: the 16:9 band fills the screen.
        assertEquals(Rect(0, 0, 1920, 1080), pictureZoomSubtitleFrame(1920, 1080, 9f / 16f, band))
        // A 4:3 band is as tall as the screen (2.5% past it) and pillarboxed: subtitles keep to its 1476 px in the middle.
        assertEquals(Rect(222, 0, 1698, 1080), pictureZoomSubtitleFrame(1920, 1080, 9f / 16f, PictureBand(0.2890625f, 0.7109375f)))
        // A band wider than the screen fills its width and is letterboxed: subtitles keep above the lower bar.
        assertEquals(Rect(0, 120, 1920, 960), pictureZoomSubtitleFrame(1920, 1080, 9f / 16f, PictureBand(0.38f, 0.62f)))
    }

    @Test fun aQualityChangeKeepsTheBandAndTheChoice() {
        val zoom = PictureZoomState()
        zoom.restart(1080f / 1920f)
        zoom.decide(band)
        zoom.toggle()
        // The same picture transcoded to 480x854 rounds to a slightly different shape.
        zoom.restart(480f / 854f)
        assertTrue(zoom.offered)
        assertEquals(false, zoom.chosen)
        // A different video shape starts over, and the watch looks for the new band to apply the choice to.
        zoom.restart(1f / 2f)
        assertFalse(zoom.offered)
        assertTrue(zoom.watching)
        zoom.decide(PictureBand(0.35f, 0.65f))
        assertFalse("the viewer's Whole frame holds for the new band", zoom.zoomed)
        assertFalse(zoom.watching)
    }

    @Test fun zoomOffForAWhileKeepsTheChoiceAndWatchesAgain() {
        val zoom = PictureZoomState()
        zoom.restart(1080f / 1920f)
        zoom.decide(band)
        zoom.toggle()
        zoom.toggle()
        assertFalse("chosen with a band: nothing left to watch for", zoom.watching)
        // Burned-in subtitles (or the mpv engine) turn zoom off: no band, no button.
        zoom.clear()
        assertFalse(zoom.offered)
        assertTrue("the watch must look for the band again, or the zoom never comes back", zoom.watching)
        zoom.restart(1080f / 1920f)
        zoom.decide(band)
        assertTrue("the viewer's Zoom to picture applies again", zoom.zoomed)
    }

    @Test fun onlyServerBurnedSubtitlesTurnZoomOff() {
        fun decision(method: SubtitleDeliveryMethod) = PlayDecision(
            "item",
            MediaSourceInfo(
                id = "source",
                mediaStreams = listOf(
                    MediaStream(type = MediaStreamType.Video, index = 0),
                    MediaStream(type = MediaStreamType.Subtitle, index = 2, deliveryMethod = method)
                )
            ),
            PlayMethod.Transcode,
            "https://example.test/stream",
            emptyMap(),
            "play"
        )
        assertTrue(subtitlesBurnedIn(decision(SubtitleDeliveryMethod.Encode), 2))
        assertFalse(subtitlesBurnedIn(decision(SubtitleDeliveryMethod.External), 2))
        assertFalse("subtitles off", subtitlesBurnedIn(decision(SubtitleDeliveryMethod.Encode), -1))
        assertFalse("another track", subtitlesBurnedIn(decision(SubtitleDeliveryMethod.Encode), 0))
        assertFalse(subtitlesBurnedIn(null, 2))
    }
}
