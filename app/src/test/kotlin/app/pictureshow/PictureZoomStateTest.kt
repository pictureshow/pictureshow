/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import android.graphics.Rect
import app.pictureshow.core.playback.PictureBand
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
    }
}
