/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.playback.LumaFrame
import app.pictureshow.core.playback.PlayDecision
import app.pictureshow.core.playback.PlayMethod
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PictureBand
import app.pictureshow.core.playback.PictureBandWatch
import app.pictureshow.core.playback.SubtitleDeliveryMethod
import app.pictureshow.core.playback.pictureZoomFrame
import kotlin.math.abs
import kotlin.math.log2
import io.ktor.http.Url

/**
 * PLAY-63 for one viewing: the band the watch found and whether the picture is zoomed to it. The viewer's own choice
 * ([choose]) holds for the rest of the viewing; until then the watch decides. [zoomable] is false when the server
 * burns subtitles into the picture: they sit on the bars a zoom would push off screen.
 */
data class DesktopPictureZoom(
    /** The band found in the playing video, or null. Kept after a zoom out, so the button can zoom back in. */
    val band: PictureBand? = null,
    /** Whether the watch currently wants the zoom. */
    val automatic: Boolean = false,
    /** The viewer's choice for this viewing, once they make one. */
    val chosen: Boolean? = null,
    val zoomable: Boolean = true
) {
    val zoomed: Boolean get() = zoomable && band != null && (chosen ?: automatic)

    /** Whether the control belongs in the player: only once a band has been seen. */
    val offered: Boolean get() = zoomable && band != null

    /** The control's words: what pressing it does. */
    val label: String get() = if (zoomed) "Whole frame" else "Zoom to picture"

    /** The watch's latest finding. After the viewer has chosen, nothing the watch says changes the picture. */
    fun decide(found: PictureBand?): DesktopPictureZoom =
        if (chosen != null) this else copy(band = found ?: band, automatic = found != null)

    fun choose(zoom: Boolean): DesktopPictureZoom = copy(chosen = zoom)

    fun toggle(): DesktopPictureZoom = choose(!zoomed)
}

/**
 * The band watch behind one viewing. It survives an internal reopen (a track change, a downloaded subtitle), so the
 * band and the viewer's choice stay; a different picture shape starts it over.
 */
internal class DesktopPictureWatch {
    var watch: PictureBandWatch? = null
        private set

    /** Failed copies in a row; five end the watch for the viewing (a picture this engine can't copy never zooms). */
    var failures = 0

    /** The sampling job that feeds [watch]. A reopen stops it (and waits) before a new viewing takes the watch over. */
    var job: kotlinx.coroutines.Job? = null

    /** Playback position of the last copy, so a stalled stream's same frame is never counted twice. */
    var lastPosition: Double? = null

    /**
     * The picture's shape is [frameAspect]. A quality change rounds the frame to new even sizes, moving the aspect a
     * little: within 2% it is the same picture, so the band and the choice stay. Otherwise start over.
     */
    fun restart(frameAspect: Float, zoom: DesktopPictureZoom): DesktopPictureZoom {
        val current = watch?.frameAspect
        if (current != null && abs(current - frameAspect) <= current * SAME_SHAPE) return zoom
        watch = PictureBandWatch(frameAspect)
        failures = 0
        lastPosition = null
        return zoom.copy(band = null, automatic = false)
    }

    /** Playback time to the next sample: quick until the watch has a band or enough samples, then settled. */
    fun nextDelayMs(): Long {
        val w = watch ?: return PictureBandWatch.SAMPLE_EVERY_MS
        if (!w.applies) return PictureBandWatch.SAMPLE_SETTLED_MS
        val quick = w.band == null && w.samples < PictureBandWatch.QUICK_SAMPLES
        return if (quick) PictureBandWatch.SAMPLE_EVERY_MS else PictureBandWatch.SAMPLE_SETTLED_MS
    }

    private companion object {
        const val SAME_SHAPE = 0.02f
    }
}

/**
 * What mpv is told to show the picture zoomed: [crop] (`video-crop`, storage pixels, "" for none), then [zoom]
 * (`video-zoom`, log2) and [panY] (`video-pan-y`, in heights of the shown picture).
 */
internal data class DesktopPictureCrop(val crop: String, val zoom: Double, val panY: Double) {
    companion object {
        val Whole = DesktopPictureCrop("", 0.0, 0.0)
    }
}

/** How long the picture takes to zoom in or out (Android's PICTURE_ZOOM_MILLIS). */
internal const val PICTURE_ZOOM_MILLIS = 450

/**
 * Whether this viewing's picture may zoom: not when the server burns the selected subtitle into the frame (the stream
 * says Encode, or a conversion's URL asks for SubtitleMethod=Encode, as [AudioOnlyRecovery] reads it). Subtitles off
 * always may.
 */
internal fun desktopPictureZoomable(decision: PlayDecision, subtitleIndex: Int): Boolean {
    if (subtitleIndex < 0) return true
    val stream = decision.mediaSource.mediaStreams.firstOrNull { it.type == MediaStreamType.Subtitle && it.index == subtitleIndex }
    if (stream?.deliveryMethod == SubtitleDeliveryMethod.Encode) return false
    if (decision.method != PlayMethod.Transcode) return true
    return runCatching {
        Url(decision.url).parameters.entries().none { (name, values) -> name.equals("SubtitleMethod", true) && values.any { it.equals("Encode", true) } }
    }.getOrDefault(true)
}

/** The picture's shape as shown: mpv's aspect is the stored frame's, before a 90 or 270 degree rotation tag turns it. */
internal fun desktopDisplayAspect(storedAspect: Float, rotate: Int): Float =
    if (Math.floorMod(rotate, 180) == 90) 1f / storedAspect else storedAspect

/**
 * Turns a grey copy of the stored frame by [rotate] degrees clockwise (mpv's `video-params/rotate`), so the band
 * watch sees the picture as it is shown. mpv's screenshot of the decoded frame is not rotated.
 */
internal fun rotateLuma(frame: LumaFrame, rotate: Int): LumaFrame {
    val w = frame.width; val h = frame.height
    return when (Math.floorMod(rotate, 360)) {
        90 -> LumaFrame(h, w, IntArray(w * h) { i -> val x = i % h; val y = i / h; frame[y, h - 1 - x] })
        180 -> LumaFrame(w, h, IntArray(w * h) { i -> val x = i % w; val y = i / w; frame[w - 1 - x, h - 1 - y] })
        270 -> LumaFrame(h, w, IntArray(w * h) { i -> val x = i % h; val y = i / h; frame[w - 1 - y, x] })
        else -> frame
    }
}

/**
 * What mpv is told to show the picture zoomed: [zoom] (`video-zoom`, log2 of the scale over the fitted size),
 * [panY] (`video-pan-y`, in heights of the scaled picture) and [subPos] (`sub-pos`, percent of the picture's height).
 */
internal data class DesktopPictureView(val zoom: Double, val panY: Double, val subPos: Double)

/**
 * The zoom at [progress] (0 whole frame, 1 band filling the area) in a [containerWidth] x [containerHeight] video
 * area, from the geometry Android lays its surface out with ([pictureZoomFrame]), so the band ends 2.5% past the
 * edges. Everything is a fraction of the shown picture, so a change of decoded resolution (an adaptive stream) or a
 * rotation tag needs nothing but the shape.
 *
 * mpv places text subtitles at [baseSubPos] percent of the scaled picture's height, which a zoom pushes off screen
 * into the bars. So the position moves to the same place within the part of the picture on screen, above
 * [subtitleFloor] px of controls drawn over the video (Linux's overlay; none elsewhere). `video-crop` would keep
 * subtitles in place by itself, but in mpv 0.42 every crop change resets the image parameters and, paused, seeks
 * to refresh the frame, so it can't be stepped through a 450 ms motion.
 */
internal fun desktopPictureView(
    containerWidth: Float, containerHeight: Float, frameAspect: Float, band: PictureBand?, progress: Float,
    baseSubPos: Double = 100.0, subtitleFloor: Float = 0f
): DesktopPictureView {
    if (containerWidth <= 0f || containerHeight <= 0f || !(frameAspect > 0f)) return DesktopPictureView(0.0, 0.0, baseSubPos)
    val p = if (band == null) 0f else progress.coerceIn(0f, 1f)
    val frame = pictureZoomFrame(containerWidth, containerHeight, frameAspect, 1f, band, p)
    val y = frame[1]; val h = frame[3]
    val fit = minOf(containerWidth / frameAspect, containerHeight)
    val zoom = log2((h / fit).toDouble()).takeIf { abs(it) > 1e-5 } ?: 0.0
    // mpv centres the scaled picture, then moves it by pan x its height; pictureZoomFrame puts its top at y.
    val pan = ((y - (containerHeight - h) / 2f) / h).toDouble().takeIf { abs(it) > 1e-5 } ?: 0.0
    val top = ((0f - y) / h).coerceIn(0f, 1f)
    val bottom = ((containerHeight - subtitleFloor.coerceIn(0f, containerHeight) - y) / h).coerceIn(top, 1f)
    val subPos = ((top + (bottom - top) * baseSubPos / 100.0) * 100.0).coerceIn(0.0, 150.0)
    return DesktopPictureView(zoom, pan, subPos)
}
