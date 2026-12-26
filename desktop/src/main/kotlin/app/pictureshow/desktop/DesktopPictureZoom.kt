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
import app.pictureshow.core.tr
import kotlin.math.abs
import kotlin.math.log2
import io.ktor.http.Url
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
    // For translators: enlarges the picture to cut off black bars that are part of the video.
    val label: String get() = if (zoomed) tr("Whole frame") else tr("Zoom to picture")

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

    /** Set by the fifth failed copy in a row; it stays for the viewing, across internal reopens. */
    val disabled: Boolean get() = failures >= MAX_FAILURES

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
        if (!disabled) failures = 0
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

    companion object {
        private const val SAME_SHAPE = 0.02f
        const val MAX_FAILURES = 5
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
        // Not shown: server query parameter and value.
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
 * What mpv is told to show the picture zoomed: [crop] (`video-crop`, stored pixels, "" for none), [zoom]
 * (`video-zoom`, log2 of the scale over the fitted size) and [panY] (`video-pan-y`, in heights of the scaled picture).
 */
internal data class DesktopPictureView(val zoom: Double, val panY: Double, val crop: String = "") {
    companion object {
        val Whole = DesktopPictureView(0.0, 0.0)
    }
}

/**
 * The zoom at [progress] (0 whole frame, 1 band filling the area) in a [containerWidth] x [containerHeight] video
 * area as mpv's zoom and pan, from the geometry Android lays its surface out with ([pictureZoomFrame]), so the band
 * ends 2.5% past the edges. Everything is a fraction of the shown picture, so a change of decoded resolution needs
 * nothing. This moves smoothly, but mpv places subtitles on the scaled picture, mostly off screen, so it is only for
 * a picture with no subtitle track on; with one, [desktopPictureCrop] places the picture.
 */
internal fun desktopPictureView(
    containerWidth: Float, containerHeight: Float, frameAspect: Float, band: PictureBand?, progress: Float
): DesktopPictureView {
    if (band == null || containerWidth <= 0f || containerHeight <= 0f || !(frameAspect > 0f)) return DesktopPictureView.Whole
    val frame = pictureZoomFrame(containerWidth, containerHeight, frameAspect, 1f, band, progress.coerceIn(0f, 1f))
    val y = frame[1]; val h = frame[3]
    val fit = minOf(containerWidth / frameAspect, containerHeight)
    val zoom = log2((h / fit).toDouble()).takeIf { abs(it) > 1e-5 } ?: 0.0
    // mpv centres the scaled picture, then moves it by pan x its height; pictureZoomFrame puts its top at y.
    val pan = ((y - (containerHeight - h) / 2f) / h).toDouble().takeIf { abs(it) > 1e-5 } ?: 0.0
    return DesktopPictureView(zoom, pan)
}

/**
 * The zoomed picture with a subtitle track on: the part of the frame the full zoom leaves on screen, cropped
 * (`video-crop`) so mpv fits it to the area, with zoom and pan neutral. mpv then draws every kind of subtitle (text,
 * positioned ASS, bitmap) over the area as it does unzoomed, so none is pushed off screen (checked on libmpv 0.42's
 * renderer, leg 206 `glue-desktop/shots/subcheck/`). A crop is applied once, not animated: each change reconfigures
 * the video chain, and paused it seeks to redraw.
 *
 * The band is in the shown picture; [rotate] (mpv's `video-params/rotate`, clockwise) maps it back to the stored
 * [storageWidth] x [storageHeight] frame the crop applies to. Zoom and pan stay only to place a cropped part that is
 * still smaller than the area (a narrow window), where nothing is cut.
 */
internal fun desktopPictureCrop(
    containerWidth: Float, containerHeight: Float, storageWidth: Int, storageHeight: Int, rotate: Int, frameAspect: Float,
    band: PictureBand?, zoomed: Boolean
): DesktopPictureView {
    if (band == null || !zoomed || containerWidth <= 0f || containerHeight <= 0f || storageWidth <= 0 || storageHeight <= 0 ||
        !(frameAspect > 0f)) return DesktopPictureView.Whole
    val frame = pictureZoomFrame(containerWidth, containerHeight, frameAspect, 1f, band, 1f)
    val x = frame[0]; val y = frame[1]; val w = frame[2]; val h = frame[3]
    // The visible part of the shown frame, as fractions of it.
    val left = ((0f - x) / w).coerceIn(0f, 1f)
    val right = ((containerWidth - x) / w).coerceIn(0f, 1f)
    val top = ((0f - y) / h).coerceIn(0f, 1f)
    val bottom = ((containerHeight - y) / h).coerceIn(0f, 1f)
    // The same part of the stored frame: shown (x, y) is stored (y, 1 - x) at 90, (1 - x, 1 - y) at 180, (1 - y, x) at 270.
    val (sl, st, sr, sb) = when (Math.floorMod(rotate, 360)) {
        90 -> listOf(top, 1f - right, bottom, 1f - left)
        180 -> listOf(1f - right, 1f - bottom, 1f - left, 1f - top)
        270 -> listOf(1f - bottom, left, 1f - top, right)
        else -> listOf(left, top, right, bottom)
    }
    val cx = (sl * storageWidth).roundToInt().coerceIn(0, storageWidth - 1)
    val cy = (st * storageHeight).roundToInt().coerceIn(0, storageHeight - 1)
    val cw = ((sr - sl) * storageWidth).roundToInt().coerceIn(1, storageWidth - cx)
    val ch = ((sb - st) * storageHeight).roundToInt().coerceIn(1, storageHeight - cy)
    if (cx == 0 && cy == 0 && cw == storageWidth && ch == storageHeight) return DesktopPictureView.Whole
    // Where that part shows on screen, and where mpv would put it on its own (fitted, centred).
    val shownHeight = (bottom - top) * h
    val shownTop = maxOf(y, 0f)
    val partAspect = frameAspect * (right - left) / (bottom - top)
    val fittedHeight = minOf(containerHeight, containerWidth / partAspect)
    val zoom = log2((shownHeight / fittedHeight).toDouble()).takeIf { abs(it) > 1e-4 } ?: 0.0
    val pan = ((shownTop - (containerHeight - shownHeight) / 2f) / shownHeight).toDouble().takeIf { abs(it) > 1e-4 } ?: 0.0
    return DesktopPictureView(zoom, pan, "${cw}x$ch+$cx+$cy")
}

/**
 * Writes PLAY-63 placements to mpv through [set], remembering what is on screen. A write mpv refuses leaves the
 * placement [pending] with nothing known written, so the retry writes every property, a crop to clear included.
 *
 * Going between the smooth zoom (no subtitles) and the crop (subtitles on) changes both. mpv draws a zoom change on
 * its next frame but a crop only once a new frame has passed the video chain, so the old zoom and pan stay until
 * [awaitCrop] sees the new crop (its argument, "" for none) on mpv's output. On libmpv 0.42's renderer (leg 206
 * `harness/swap3.py`) that left no whole or doubly zoomed frame in 11 of 12 switches while playing; paused, mpv
 * draws the cropped frame about one frame before the zoom change lands.
 */
internal class DesktopPictureZoomWriter(
    private val set: (String, String) -> Unit,
    private val awaitCrop: (String) -> Unit = {}
) {
    @Volatile var written: DesktopPictureView? = null
        private set
    @Volatile var pending = false

    /** Puts [view] on screen; false (and [pending]) when mpv refused a write. */
    fun place(view: DesktopPictureView): Boolean {
        val was = written
        if (view == was) return true
        return try {
            val cropChanges = was == null || view.crop != was.crop
            val zoomChanges = was == null || view.zoom != was.zoom || view.panY != was.panY
            val swap = was != null && cropChanges && zoomChanges
            if (cropChanges) set("video-crop", view.crop)
            if (swap) awaitCrop(view.crop)
            if (was == null || view.zoom != was.zoom) set("video-zoom", view.zoom.toString())
            if (was == null || view.panY != was.panY) set("video-pan-y", view.panY.toString())
            written = view
            true
        } catch (e: Exception) {
            written = null
            pending = true
            false
        }
    }
}
