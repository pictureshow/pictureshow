/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PictureBand
import app.pictureshow.core.playback.SubtitleDeliveryMethod
import kotlin.test.*

/** PLAY-63's desktop state and mpv geometry. The band rule itself is frozen by the picture-band vectors. */
class DesktopPictureZoomTest {
    private val band = PictureBand(437f / 1280, 842f / 1280)

    @Test fun theControlAppearsOnlyOnceABandWasSeenAndTheChoiceHolds() {
        val none = DesktopPictureZoom()
        assertFalse(none.offered); assertFalse(none.zoomed)
        val found = none.decide(band)
        assertTrue(found.offered); assertTrue(found.zoomed); assertEquals("Whole frame", found.label)
        val out = found.decide(null)
        assertEquals(band, out.band, "the band stays after a zoom out, so the control can zoom back in")
        assertFalse(out.zoomed); assertEquals("Zoom to picture", out.label)
        val chosen = found.toggle()
        assertEquals(false, chosen.chosen)
        assertFalse(chosen.decide(band).zoomed, "the watch can't overrule the viewer")
        assertTrue(chosen.toggle().zoomed)
    }

    @Test fun burnedInSubtitlesNeverZoom() {
        val streams = listOf(
            MediaStream(type = MediaStreamType.Video, index = 0),
            MediaStream(type = MediaStreamType.Subtitle, index = 2, deliveryMethod = SubtitleDeliveryMethod.Encode),
            MediaStream(type = MediaStreamType.Subtitle, index = 3, deliveryMethod = SubtitleDeliveryMethod.External)
        )
        assertFalse(desktopPictureZoomable(streams, 2))
        assertTrue(desktopPictureZoomable(streams, 3)); assertTrue(desktopPictureZoomable(streams, -1))
        val burned = DesktopPictureZoom(zoomable = false).decide(band)
        assertFalse(burned.offered); assertFalse(burned.zoomed)
    }

    @Test fun aQualityChangeKeepsTheBandAndANewShapeStartsOver() {
        val run = DesktopPictureWatch()
        val zoom = run.restart(0.5625f, DesktopPictureZoom()).decide(band).choose(false)
        val first = run.watch
        assertSame(zoom, run.restart(0.5625f * 1.019f, zoom), "within 2%: the same picture")
        assertSame(first, run.watch)
        val other = run.restart(0.75f, zoom)
        assertNull(other.band); assertNotSame(first, run.watch)
    }

    @Test fun theCropKeepsWhatTheZoomShowsSoSubtitlesStayOnScreen() {
        assertEquals(DesktopPictureCrop.Whole, desktopPictureCrop(1280f, 624f, 720, 1280, 0.5625f, band, 0f))
        assertEquals(DesktopPictureCrop.Whole, desktopPictureCrop(1280f, 624f, 720, 1280, 0.5625f, null, 1f))
        // Zoomed in a wide area: the band's rows, 2.5% inside each edge, fitted by mpv with no extra zoom or pan.
        val full = desktopPictureCrop(1280f, 624f, 720, 1280, 0.5625f, band, 1f)
        val (size, x, y) = Regex("(\\d+)x(\\d+)\\+(\\d+)\\+(\\d+)").matchEntire(full.crop)!!.destructured.let { (w, h, x, y) -> Triple(w.toInt() to h.toInt(), x.toInt(), y.toInt()) }
        assertEquals(405.0 / 1.025, size.second.toDouble(), 2.0)
        assertTrue(kotlin.math.abs(720 - 2 * x - size.first) <= 2)
        assertEquals((437 + 842) / 2.0, y + size.second / 2.0, 2.0, "centred on the band")
        assertEquals(0.0, full.zoom); assertEquals(0.0, full.panY)
        // Halfway, the frame is already cut top and bottom: still a crop, never a picture larger than the area.
        val half = desktopPictureCrop(1280f, 624f, 720, 1280, 0.5625f, band, 0.5f)
        assertTrue(half.crop.isNotEmpty()); assertEquals(0.0, half.zoom)
    }

    @Test fun aNarrowAreaCentresTheBandByPanningThePictureItCannotEnlarge() {
        // A tall window: the band can only grow to the area's width (2.5% past it), so the frame isn't cut top and
        // bottom; mpv's pan moves the band to the middle instead.
        val high = PictureBand(0.2f, 0.45f)
        val narrow = desktopPictureCrop(400f, 1000f, 720, 1280, 0.5625f, high, 1f)
        assertTrue(narrow.crop.endsWith("x1280+9+0"), narrow.crop)
        assertEquals(0.0, narrow.zoom)
        assertEquals(0.5 - 0.325, narrow.panY, 0.01)
    }
}
