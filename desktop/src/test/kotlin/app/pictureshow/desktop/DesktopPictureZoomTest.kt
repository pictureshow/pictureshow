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

    @Test fun withoutSubtitlesTheZoomFillsTheAreaWithTheBand() {
        assertEquals(DesktopPictureView.Whole, desktopPictureView(1280f, 624f, 0.5625f, band, 0f))
        assertEquals(DesktopPictureView.Whole, desktopPictureView(1280f, 624f, 0.5625f, null, 1f))
        val full = desktopPictureView(1280f, 624f, 0.5625f, band, 1f)
        // The band (405 of 1280 rows) fills the area's height 2.5% past it: scale 1280/405 x 1.025 over the fitted frame.
        assertEquals(kotlin.math.log2(1280.0 / 405 * 1.025), full.zoom, 1e-3)
        // Centred on the band, whose middle is at 0.4996 of the frame; no crop.
        assertEquals(0.5 - (437 + 842) / 2560.0, full.panY, 1e-3)
        assertEquals("", full.crop)
        // Geometry depends only on the shape: an adaptive switch from 720x1280 to 1080x1920 leaves every value as it was.
        assertEquals(full, desktopPictureView(1280f, 624f, 1080f / 1920f, band, 1f))
        // A narrow window: the band only grows to the area's width (2.5% past it), and the pan centres it.
        val narrow = desktopPictureView(400f, 1000f, 0.5625f, PictureBand(0.2f, 0.45f), 1f)
        assertEquals(kotlin.math.log2(1.025), narrow.zoom, 1e-4)
        assertEquals(0.5 - 0.325, narrow.panY, 0.01)
    }

    @Test fun withSubtitlesTheZoomIsOneCropWithZoomAndPanNeutral() {
        // What the full zoom shows of a 720x1280 frame in a 1280x624 area: rows 442..837, all columns.
        val zoomed = desktopPictureCrop(1280f, 624f, 720, 1280, 0, 0.5625f, band, zoomed = true)
        assertEquals(DesktopPictureView(0.0, 0.0, "720x395+0+442"), zoomed)
        assertEquals(DesktopPictureView.Whole, desktopPictureCrop(1280f, 624f, 720, 1280, 0, 0.5625f, band, zoomed = false))
        assertEquals(DesktopPictureView.Whole, desktopPictureCrop(1280f, 624f, 720, 1280, 0, 0.5625f, null, zoomed = true))
        // A new decoded resolution of the same picture crops the same part in its own pixels.
        assertEquals("1080x593+0+663", desktopPictureCrop(1280f, 624f, 1080, 1920, 0, 0.5625f, band, zoomed = true).crop)
        // A resize (the window going fullscreen) crops what the new area shows.
        assertNotEquals(zoomed, desktopPictureCrop(1920f, 1080f, 720, 1280, 0, 0.5625f, band, zoomed = true))
    }

    @Test fun aRotatedPictureIsCroppedInItsStoredFrame() {
        // A phone clip stored 1280x720 and shown tall (720x1280) by a rotation tag, band rows 437..842 as shown.
        val shown = desktopDisplayAspect(1280f / 720f, 90)
        // 90 clockwise: shown rows are stored columns, left to right.
        assertEquals("395x720+442+0", desktopPictureCrop(1280f, 624f, 1280, 720, 90, shown, band, zoomed = true).crop)
        // 270: shown rows are stored columns, right to left.
        assertEquals("395x720+443+0", desktopPictureCrop(1280f, 624f, 1280, 720, 270, shown, band, zoomed = true).crop)
        // 180: stored rows bottom to top.
        assertEquals("720x395+0+443", desktopPictureCrop(1280f, 624f, 720, 1280, 180, 0.5625f, band, zoomed = true).crop)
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

    @Test fun theShrinkAveragesUpToFourDistinctPointsPerAxis() {
        // A 7-pixel cell reads 4 points (0, 1, 3, 5), never all 7.
        assertEquals(listOf(0, 1, 3, 5), lumaSourceRows(7, 1).toList())
        val w = 504
        val row = ByteArray(w * 4).also { bytes -> for (x in 0 until w) if (x % 7 == 6) { bytes[x * 4] = -1; bytes[x * 4 + 1] = -1; bytes[x * 4 + 2] = -1 } }
        assertEquals(0, shrinkToLuma(Array(4) { row }, w, 2, 1, 0, 72, 1).luma.max(), "the 7th column of each cell is not one of the four points")
        // Cells of 1, 2, 3 and 4 pixels average every pixel exactly once: columns 0, 0, 48 average 16, not 12.
        for (cell in 1..4) {
            val width = 72 * cell
            val grey = ByteArray(width * 4).also { bytes -> for (x in 0 until width) if (x % cell == cell - 1 && cell > 1) for (c in 0..2) bytes[x * 4 + c] = 48 }
            val rows = lumaSourceRows(cell, 1).map { if (it < 0) ByteArray(0) else grey }.toTypedArray()
            val expected = if (cell == 1) 0 else 48 / cell
            assertEquals(expected, shrinkToLuma(rows, width, 2, 1, 0, 72, 1).luma[0], "a $cell-pixel cell")
        }
    }

    @Test fun aRefusedPlacementStaysPendingAndItsRetryClearsAnUnknownCrop() {
        val writes = mutableListOf<Pair<String, String>>()
        var refuse = true
        val writer = DesktopPictureZoomWriter(set = { name, value -> if (refuse) error("mpv refused $name"); writes += name to value })
        val cropped = DesktopPictureView(0.0, 0.0, "720x395+0+442")
        // A subtitle switch places the crop, and mpv refuses mid-reconfiguration: nothing is known to be on screen.
        assertFalse(writer.place(cropped))
        assertTrue(writer.pending); assertEquals(null, writer.written)
        // The viewer picks Whole frame; the retry can't know whether the crop landed, so it clears it too.
        refuse = false
        assertTrue(writer.place(DesktopPictureView.Whole))
        assertEquals(listOf("video-crop" to "", "video-zoom" to "0.0", "video-pan-y" to "0.0"), writes)
    }

    @Test fun subtitlesSwitchedOnWhileZoomedKeepTheZoomUntilTheCropIsDrawn() {
        val steps = mutableListOf<String>()
        val writer = DesktopPictureZoomWriter(
            set = { name, value -> steps += "$name=$value" },
            awaitCrop = { crop -> steps += "await($crop)" })
        val zoomed = DesktopPictureView(1.695774, 0.003906)
        writer.place(zoomed); steps.clear()
        // On: the crop first, the old zoom and pan kept until mpv draws it, then neutral.
        writer.place(DesktopPictureView(0.0, 0.0, "720x395+0+442"))
        assertEquals(listOf("video-crop=720x395+0+442", "await(720x395+0+442)", "video-zoom=0.0", "video-pan-y=0.0"), steps)
        steps.clear()
        // Off: the crop cleared first, the zoom and pan back once mpv draws the whole frame.
        writer.place(zoomed)
        assertEquals(listOf("video-crop=", "await()", "video-zoom=1.695774", "video-pan-y=0.003906"), steps)
    }

    /** A server converting over HLS lists the whole film: counted from the resume point, it played from the start and kept a wrong place. */
    @Test fun aConvertedFilmBeginsWhereTheViewerLeftIt() {
        val list = "http://server/videos/m/master.m3u8?VideoCodec=h264"
        assertEquals(0.0, streamOffset(decision(PlayMethod.Transcode, list), 1800.0))
        assertEquals(0.0, streamOffset(decision(PlayMethod.DirectStream, list), 1800.0))
        assertEquals(1800.0, streamOffset(decision(PlayMethod.Transcode, "http://server/videos/m/stream.ts?StartTimeTicks=18000000000"), 1800.0))
        assertEquals(0.0, streamOffset(decision(PlayMethod.DirectPlay, "http://server/videos/m/stream?static=true"), 1800.0))
        // The player gets the list from the viewer's piece on, and the clock counts from where that piece begins.
        val pieces = "#EXTM3U\n#EXT-X-PLAYLIST-TYPE:VOD\n#EXTINF:3.003, nodesc\n0.ts\n#EXTINF:3.003, nodesc\n1.ts\n#EXTINF:2.5, nodesc\n2.ts\n#EXT-X-ENDLIST"
        assertEquals("#EXTM3U\n#EXT-X-PLAYLIST-TYPE:VOD\n#EXTINF:3.003, nodesc\n1.ts\n#EXTINF:2.5, nodesc\n2.ts\n#EXT-X-ENDLIST" to 3.003, piecesFrom(pieces, 5.9))
        assertEquals(6.006, piecesFrom(pieces, 100.0)?.second)
        assertEquals(null, piecesFrom(pieces.removeSuffix("#EXT-X-ENDLIST"), 5.9))
    }
}
