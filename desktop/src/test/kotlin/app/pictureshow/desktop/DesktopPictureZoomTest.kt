/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.playback.LumaFrame
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.PlayDecision
import app.pictureshow.core.playback.PlayMethod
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

    private fun decision(method: PlayMethod, url: String, vararg streams: MediaStream) = PlayDecision(
        itemId = "i", mediaSource = MediaSourceInfo(id = "s", mediaStreams = streams.toList()), method = method, url = url,
        headers = emptyMap(), playSessionId = null)

    @Test fun burnedInSubtitlesNeverZoom() {
        val streams = arrayOf(
            MediaStream(type = MediaStreamType.Video, index = 0),
            MediaStream(type = MediaStreamType.Subtitle, index = 2, deliveryMethod = SubtitleDeliveryMethod.Encode),
            MediaStream(type = MediaStreamType.Subtitle, index = 3, deliveryMethod = SubtitleDeliveryMethod.External)
        )
        val direct = decision(PlayMethod.DirectPlay, "https://server/Videos/i/stream", *streams)
        assertFalse(desktopPictureZoomable(direct, 2))
        assertTrue(desktopPictureZoomable(direct, 3)); assertTrue(desktopPictureZoomable(direct, -1), "subtitles off always may")
        // A conversion whose URL asks the server to burn the subtitle in, though the stream doesn't say Encode.
        val burned = decision(PlayMethod.Transcode, "https://server/videos/i/master.m3u8?SubtitleStreamIndex=3&SubtitleMethod=Encode", *streams)
        assertFalse(desktopPictureZoomable(burned, 3)); assertTrue(desktopPictureZoomable(burned, -1))
        val noBand = DesktopPictureZoom(zoomable = false).decide(band)
        assertFalse(noBand.offered); assertFalse(noBand.zoomed)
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

    @Test fun theZoomFillsTheAreaWithTheBandAndMovesSubtitlesToItsBottom() {
        assertEquals(DesktopPictureView(0.0, 0.0, 100.0), desktopPictureView(1280f, 624f, 0.5625f, band, 0f))
        assertEquals(DesktopPictureView(0.0, 0.0, 100.0), desktopPictureView(1280f, 624f, 0.5625f, null, 1f))
        val full = desktopPictureView(1280f, 624f, 0.5625f, band, 1f)
        // The band (405 of 1280 rows) fills the area's height 2.5% past it: scale 1280/405 x 1.025 over the fitted frame.
        assertEquals(kotlin.math.log2(1280.0 / 405 * 1.025), full.zoom, 1e-3)
        // Centred on the band, whose middle is at 0.4996 of the frame.
        assertEquals(0.5 - (437 + 842) / 2560.0, full.panY, 1e-3)
        // Subtitles at the bottom of the part on screen: the band's bottom less the 2.5% overscan, not the frame's.
        val visibleBottom = (437 + 842) / 2560.0 + 405 / 1280.0 / 2 / 1.025
        assertEquals(visibleBottom * 100, full.subPos, 0.5)
        // "Top" subtitles (sub-pos 10) stay near the top of the picture on screen.
        val top = desktopPictureView(1280f, 624f, 0.5625f, band, 1f, baseSubPos = 10.0)
        assertTrue(top.subPos in 34.0..40.0, "${top.subPos}")
    }

    @Test fun theZoomIsAFractionOfThePictureSoAResolutionChangeNeedsNothing() {
        // Geometry depends only on the shape: an adaptive switch from 720x1280 to 1080x1920 leaves every value as it was.
        val a = desktopPictureView(1280f, 624f, 720f / 1280f, band, 1f)
        val b = desktopPictureView(1280f, 624f, 1080f / 1920f, band, 1f)
        assertEquals(a, b)
    }

    @Test fun subtitlesKeepAboveControlsDrawnOverTheVideo() {
        // Linux draws its controls over the video's bottom: 160 px of a 1080 px fullscreen window.
        val free = desktopPictureView(1920f, 1080f, 0.5625f, band, 1f)
        val covered = desktopPictureView(1920f, 1080f, 0.5625f, band, 1f, subtitleFloor = 160f)
        assertEquals(free.zoom, covered.zoom); assertEquals(free.panY, covered.panY)
        val frameHeight = 1080.0 * 1280 / 405 * 1.025
        assertEquals(free.subPos - 160 / frameHeight * 100, covered.subPos, 0.3)
        // A resize (the window going fullscreen) changes the zoom with it.
        assertNotEquals(desktopPictureView(960f, 640f, 0.5625f, band, 1f), free)
    }

    @Test fun aNarrowAreaCentresTheBandByPanningThePictureItCannotEnlarge() {
        // A tall window: the band can only grow to the area's width (2.5% past it), and the pan moves it to the middle.
        val high = PictureBand(0.2f, 0.45f)
        val narrow = desktopPictureView(400f, 1000f, 0.5625f, high, 1f)
        assertEquals(kotlin.math.log2(1.025), narrow.zoom, 1e-4)
        assertEquals(0.5 - 0.325, narrow.panY, 0.01)
    }

    @Test fun aRotationTagTurnsTheCopyAndTheShape() {
        // Stored 4 x 2 with one bright pixel at its top-left (x 0, y 0).
        val stored = LumaFrame(4, 2, IntArray(8).also { it[0] = 255 })
        fun bright(f: LumaFrame) = (0 until f.width * f.height).first { f.luma[it] == 255 }.let { it % f.width to it / f.width }
        val r90 = rotateLuma(stored, 90)
        assertEquals(2 to 4, r90.width to r90.height); assertEquals(1 to 0, bright(r90), "clockwise: top-left goes top-right")
        val r180 = rotateLuma(stored, 180)
        assertEquals(4 to 2, r180.width to r180.height); assertEquals(3 to 1, bright(r180))
        val r270 = rotateLuma(stored, 270)
        assertEquals(2 to 4, r270.width to r270.height); assertEquals(0 to 3, bright(r270), "counter-clockwise: top-left goes bottom-left")
        // A phone clip stored 1920 x 1080 with a 90 degree tag shows tall, so the watch applies to it.
        assertEquals(1080f / 1920f, desktopDisplayAspect(1920f / 1080f, 90), 1e-6f)
        assertEquals(1920f / 1080f, desktopDisplayAspect(1920f / 1080f, 180), 1e-6f)
        assertEquals(1080f / 1920f, desktopDisplayAspect(1920f / 1080f, 270), 1e-6f)
    }

    @Test fun theShrinkAveragesFourByFourPointsPerCell() {
        // 7 x 7 source cells (a 504 x 7 strip to 72 x 1): rows and columns at 0, 1, 3, 5 of each cell, never all 7.
        assertEquals(listOf(0, 1, 3, 5), lumaSourceRows(7, 1).toList())
        val w = 504
        val row = ByteArray(w * 4).also { bytes -> for (x in 0 until w) if (x % 7 == 6) { bytes[x * 4] = -1; bytes[x * 4 + 1] = -1; bytes[x * 4 + 2] = -1 } }
        val grey = shrinkToLuma(Array(4) { row }, w, 2, 1, 0, 72, 1)
        assertEquals(0, grey.luma.max(), "the 7th column of each cell is not one of the four points")
    }
}
