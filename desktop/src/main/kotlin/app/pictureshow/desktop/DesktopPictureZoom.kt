/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PictureBand
import app.pictureshow.core.playback.PictureBandWatch
import app.pictureshow.core.playback.SubtitleDeliveryMethod
import app.pictureshow.core.playback.pictureZoomFrame
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.roundToInt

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

/** Whether this viewing's picture may zoom: not when the selected subtitle is burned into the frame by the server. */
internal fun desktopPictureZoomable(streams: List<MediaStream>, subtitleIndex: Int): Boolean =
    streams.firstOrNull { it.type == MediaStreamType.Subtitle && it.index == subtitleIndex }
        ?.deliveryMethod != SubtitleDeliveryMethod.Encode

/**
 * The band watch behind one viewing. It survives an internal reopen (a track change, a downloaded subtitle), so the
 * band and the viewer's choice stay; a different picture shape starts it over.
 */
internal class DesktopPictureWatch {
    var watch: PictureBandWatch? = null
        private set

    /** Failed copies in a row; five end the watch for the viewing (a picture this engine can't copy never zooms). */
    var failures = 0

    /**
     * The picture's shape is [frameAspect]. A quality change rounds the frame to new even sizes, moving the aspect a
     * little: within 2% it is the same picture, so the band and the choice stay. Otherwise start over.
     */
    fun restart(frameAspect: Float, zoom: DesktopPictureZoom): DesktopPictureZoom {
        val current = watch?.frameAspect
        if (current != null && abs(current - frameAspect) <= current * SAME_SHAPE) return zoom
        watch = PictureBandWatch(frameAspect)
        failures = 0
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
 * The zoom at [progress] (0 whole frame, 1 band filling the video area) for a [containerWidth] x [containerHeight]
 * video area, from the same geometry Android lays its surface out with ([pictureZoomFrame]), so the band ends 2.5%
 * past the edges.
 *
 * mpv's own `video-zoom` alone would scale the whole frame past the window, and mpv places subtitles at the bottom
 * of the scaled frame: off screen, in the bars. So the part of the frame that the zoom leaves on screen is cropped
 * (`video-crop`) and mpv fits that; subtitles then sit at the bottom of the picture on screen. Zoom and pan only
 * finish the placement while the picture is still smaller than the area (a narrow window), where nothing is cut.
 */
internal fun desktopPictureCrop(
    containerWidth: Float, containerHeight: Float, storageWidth: Int, storageHeight: Int, frameAspect: Float,
    band: PictureBand?, progress: Float
): DesktopPictureCrop {
    if (band == null || progress <= 0f || containerWidth <= 0f || containerHeight <= 0f || storageWidth <= 0 ||
        storageHeight <= 0 || !(frameAspect > 0f)) return DesktopPictureCrop.Whole
    val frame = pictureZoomFrame(containerWidth, containerHeight, frameAspect, 1f, band, progress)
    val (x, y, w, h) = frame.let { listOf(it[0], it[1], it[2], it[3]) }
    // The visible part of the frame, as fractions of it.
    val left = ((0f - x) / w).coerceIn(0f, 1f)
    val right = ((containerWidth - x) / w).coerceIn(0f, 1f)
    val top = ((0f - y) / h).coerceIn(0f, 1f)
    val bottom = ((containerHeight - y) / h).coerceIn(0f, 1f)
    val cx = (left * storageWidth).roundToInt().coerceIn(0, storageWidth - 1)
    val cy = (top * storageHeight).roundToInt().coerceIn(0, storageHeight - 1)
    val cw = ((right - left) * storageWidth).roundToInt().coerceIn(1, storageWidth - cx)
    val ch = ((bottom - top) * storageHeight).roundToInt().coerceIn(1, storageHeight - cy)
    val whole = cx == 0 && cy == 0 && cw == storageWidth && ch == storageHeight
    // Where that part shows on screen, and where mpv would put it on its own (fitted, centred).
    val shownHeight = (bottom - top) * h
    val shownTop = maxOf(y, 0f)
    val partAspect = frameAspect * (right - left) / (bottom - top)
    val fittedHeight = minOf(containerHeight, containerWidth / partAspect)
    val zoom = log2((shownHeight / fittedHeight).toDouble()).takeIf { abs(it) > 1e-4 } ?: 0.0
    val pan = ((shownTop - (containerHeight - shownHeight) / 2f) / shownHeight).toDouble().takeIf { abs(it) > 1e-4 } ?: 0.0
    return DesktopPictureCrop(if (whole) "" else "${cw}x$ch+$cx+$cy", zoom, pan)
}
