/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * PLAY-63: a wide picture (16:9, 4:3, scope) that a social app saved inside a tall frame, with black above and below
 * it. [top] and [bottom] are fractions of the frame's height; the band always spans the frame's full width.
 */
data class PictureBand(val top: Float, val bottom: Float) {
    val height: Float get() = bottom - top

    /** Displayed width over height of the band, when the whole frame shows at [frameAspect] (width / height). */
    fun aspect(frameAspect: Float): Float = frameAspect / height
}

/** A small grey copy of one decoded frame: [luma] holds [width] x [height] values 0..255, row by row from the top. */
class LumaFrame(val width: Int, val height: Int, val luma: IntArray) {
    init {
        require(width > 0 && height > 0 && luma.size == width * height) { "luma must hold width x height values" }
    }

    operator fun get(x: Int, y: Int): Int = luma[y * width + x]
}

/**
 * Finds the band. Two straight edges cross the whole width at the same rows in every sample, the rows just outside
 * them are plain and near black, the picture between them moves, and almost nothing outside them moves. Captions
 * above or below the picture, a channel logo inside it, and a slow fade don't matter; a designed vertical layout on
 * white, a real vertical video (also one split into panels by thin black lines), and a still frame never qualify.
 */
object PictureBandRules {
    /** Width of the grey copy a player takes; its height follows the frame's aspect ([sampleHeight]). */
    const val SAMPLE_WIDTH = 72

    /** A row is plain when its values spread less than this (standard deviation, 0..255). */
    const val FLAT_SPREAD = 6.0

    /** An edge steps at least this much between two rows... */
    const val EDGE_STEP = 16

    /** ...across at least this share of the columns, in at least one sample. */
    const val EDGE_SHARE = 0.8

    /** Bars are near black: a plain row outside the band averages at most this. */
    const val FILLER_MAX = 48.0

    /** The band's own shape, width over height: 5:4 is too close to square to be worth a zoom; 2.5 is past scope. */
    const val MIN_ASPECT = 1.25f
    const val MAX_ASPECT = 2.5f

    /** A picture has few plain rows inside it. */
    const val MAX_PLAIN_INSIDE = 0.15

    /** The picture changes between two samples by at least this mean step (0..255). */
    const val MIN_MOTION = 2.0

    /** Bars hold still: at most this share of the rows outside the band move (a caption doesn't; a video panel does). */
    const val MAX_MOVING_OUTSIDE = 0.1

    /** Zoomed, the bars are gone once at least this share of the rows outside the band holds moving picture. */
    const val MIN_MOVING_GONE = 0.5

    /** Only frames narrower than this (width / height) are checked: a vertical or near-square frame. */
    const val MAX_FRAME_ASPECT = 0.9f

    /** A band within 5% of a standard shape is taken as exactly that shape, centred where it was found. */
    const val SNAP = 0.05f
    private val standardAspects = floatArrayOf(16f / 9f, 4f / 3f)

    fun appliesTo(frameAspect: Float): Boolean = frameAspect.isFinite() && frameAspect > 0.2f && frameAspect < MAX_FRAME_ASPECT

    fun sampleHeight(frameAspect: Float): Int = (SAMPLE_WIDTH / frameAspect).roundToInt().coerceIn(SAMPLE_WIDTH, SAMPLE_WIDTH * 4)

    /** The band all [frames] (one size, oldest first) agree on, or null. Needs at least two frames. */
    fun find(frames: List<LumaFrame>, frameAspect: Float): PictureBand? {
        if (frames.size < 2 || !appliesTo(frameAspect)) return null
        val width = frames[0].width
        val height = frames[0].height
        if (frames.any { it.width != width || it.height != height } || height < 16 || width < 8) return null
        val plain = BooleanArray(height) { y -> frames.all { spread(it, y) < FLAT_SPREAD } }
        val dark = BooleanArray(height) { y -> plain[y] && frames.all { rowMean(it, y) <= FILLER_MAX } }
        // edgeShare[y]: the share of columns that step between rows y - 1 and y in some sample.
        val edgeShare = DoubleArray(height)
        for (y in 1 until height) {
            var count = 0
            for (x in 0 until width) {
                if (frames.any { abs(it[x, y] - it[x, y - 1]) >= EDGE_STEP }) count++
            }
            edgeShare[y] = count.toDouble() / width
        }
        // Row y - 1 can blur the edge, so the bar is checked one row further out on each side.
        val moving = rowMotion(frames)
        val tops = (2 until height - 1).filter { y -> edgeShare[y] >= EDGE_SHARE && dark[y - 2] && !plain[y + 1] }
        val bottoms = (2 until height - 1).filter { y -> edgeShare[y] >= EDGE_SHARE && dark[y + 1] && !plain[y - 2] }
        var best: Pair<Int, Int>? = null
        for (top in tops) {
            for (bottom in bottoms) {
                val rows = bottom - top
                if (rows < max(4, height / 10)) continue
                if (best != null && rows <= best.second - best.first) continue
                val aspect = frameAspect * height / rows
                if (aspect < MIN_ASPECT || aspect > MAX_ASPECT) continue
                val inside = (top + 1 until bottom - 1)
                if (inside.count { plain[it] }.toDouble() / max(1, inside.count()) > MAX_PLAIN_INSIDE) continue
                if (motion(frames, top + 1, bottom - 1) < MIN_MOTION) continue
                val outside = (0 until top - 1) + (bottom + 1 until height)
                if (outside.count { moving[it] >= MIN_MOTION }.toDouble() / max(1, outside.size) > MAX_MOVING_OUTSIDE) continue
                best = top to bottom
            }
        }
        val (top, bottom) = best ?: return null
        return snap(PictureBand(top.toFloat() / height, bottom.toFloat() / height), frameAspect)
    }

    /**
     * Whether picture is now where [band]'s bars were: in the newest of [frames], most rows outside the band hold
     * something other than plain black and changed since the frame before. The video has left that layout (a vertical
     * shot after the wide clip), so a zoom to the band would crop it. A caption changing on a bar moves too few rows.
     */
    fun barsGone(frames: List<LumaFrame>, band: PictureBand): Boolean {
        if (frames.size < 2) return false
        val pair = frames.takeLast(2)
        val height = pair[1].height
        if (pair[0].height != height || pair[0].width != pair[1].width) return false
        val top = (band.top * height).toInt()
        val bottom = kotlin.math.ceil(band.bottom * height).toInt()
        val newest = pair[1]
        val moving = rowMotion(pair)
        val outside = (0 until top - 1) + (bottom + 1 until height)
        if (outside.isEmpty()) return false
        val picture = outside.count { y ->
            moving[y] >= MIN_MOTION && !(spread(newest, y) < FLAT_SPREAD && rowMean(newest, y) <= FILLER_MAX)
        }
        return picture.toDouble() / outside.size >= MIN_MOVING_GONE
    }

    private fun snap(band: PictureBand, frameAspect: Float): PictureBand {
        val aspect = band.aspect(frameAspect)
        val standard = standardAspects.firstOrNull { abs(aspect - it) / it <= SNAP } ?: return band
        val height = frameAspect / standard
        val centre = (band.top + band.bottom) / 2f
        val top = (centre - height / 2f).coerceIn(0f, 1f - height)
        return PictureBand(top, top + height)
    }

    private fun spread(frame: LumaFrame, y: Int): Double {
        var sum = 0.0
        var squares = 0.0
        for (x in 0 until frame.width) {
            val value = frame[x, y].toDouble()
            sum += value
            squares += value * value
        }
        val mean = sum / frame.width
        return kotlin.math.sqrt(max(0.0, squares / frame.width - mean * mean))
    }

    private fun rowMean(frame: LumaFrame, y: Int): Double {
        var sum = 0
        for (x in 0 until frame.width) sum += frame[x, y]
        return sum.toDouble() / frame.width
    }

    /** Per row, the largest mean change between two consecutive frames. */
    private fun rowMotion(frames: List<LumaFrame>): DoubleArray {
        val width = frames[0].width
        val result = DoubleArray(frames[0].height)
        for (index in 1 until frames.size) {
            val before = frames[index - 1]
            val after = frames[index]
            for (y in result.indices) {
                var sum = 0
                for (x in 0 until width) sum += abs(after[x, y] - before[x, y])
                result[y] = max(result[y], sum.toDouble() / width)
            }
        }
        return result
    }

    /** The largest mean change of rows [from] until [until] between two consecutive frames. */
    private fun motion(frames: List<LumaFrame>, from: Int, until: Int): Double {
        if (until <= from) return 0.0
        var most = 0.0
        for (index in 1 until frames.size) {
            val before = frames[index - 1]
            val after = frames[index]
            var sum = 0L
            for (y in from until until) {
                for (x in 0 until after.width) sum += abs(after[x, y] - before[x, y])
            }
            most = max(most, sum.toDouble() / ((until - from) * after.width))
        }
        return most
    }
}

/**
 * Decides, sample by sample while a video plays, whether to zoom to a band. A band has to be seen twice in a row
 * before the picture zooms, and picture where the bars were twice in a row before it zooms back out, so one odd
 * frame (a black cut, a title card) changes nothing.
 */
class PictureBandWatch(val frameAspect: Float) {
    private val window = ArrayDeque<LumaFrame>()
    private var candidate: PictureBand? = null
    private var candidateSeen = 0
    private var goneSeen = 0

    /** Samples taken so far that carried a picture (black frames are skipped). */
    var samples: Int = 0
        private set

    /** The band to zoom to now, or null for the whole frame. */
    var band: PictureBand? = null
        private set

    /**
     * Whether the newest frame shows [band] too. A band found in other frames stays until picture is seen where its bars
     * were, so a frame read out of order (the one on screen, after frames ahead of it) has to be asked.
     */
    val agrees: Boolean get() = band?.let { zoomed -> candidate?.let { near(it, zoomed) } } == true

    val applies: Boolean get() = PictureBandRules.appliesTo(frameAspect)

    fun offer(frame: LumaFrame): PictureBand? {
        if (!applies) return null
        if (window.isNotEmpty() && (window.first().width != frame.width || window.first().height != frame.height)) {
            window.clear()
        }
        if (allDark(frame)) return band
        samples++
        window.addLast(frame)
        while (window.size > WINDOW) window.removeFirst()
        if (window.size < MIN_FRAMES) return band
        val found = PictureBandRules.find(window.toList(), frameAspect)
        if (found != null) {
            goneSeen = 0
            val same = candidate?.let { near(it, found) } == true
            candidateSeen = if (same) candidateSeen + 1 else 1
            candidate = found
            if (candidateSeen >= AGREE && (band == null || !near(band!!, found))) band = found
        } else {
            candidateSeen = 0
            candidate = null
            val current = band
            if (current != null && PictureBandRules.barsGone(window.toList(), current)) {
                goneSeen++
                if (goneSeen >= AGREE) {
                    band = null
                    goneSeen = 0
                }
            } else {
                goneSeen = 0
            }
        }
        return band
    }

    private fun near(a: PictureBand, b: PictureBand): Boolean = abs(a.top - b.top) <= NEAR && abs(a.bottom - b.bottom) <= NEAR

    private fun allDark(frame: LumaFrame): Boolean {
        var most = 0
        for (value in frame.luma) most = max(most, value)
        return most <= PictureBandRules.FILLER_MAX
    }

    companion object {
        const val WINDOW = 5
        const val MIN_FRAMES = 3
        const val AGREE = 2

        /** Two findings within 2% of the frame's height are the same band. */
        const val NEAR = 0.02f

        /** Playback time between samples while the watch hasn't decided, and after it has. */
        const val SAMPLE_EVERY_MS = 500L
        const val SAMPLE_SETTLED_MS = 2_000L

        /** After this many picture samples without a band, sample at the settled pace. */
        const val QUICK_SAMPLES = 16
    }
}

/**
 * How far past the band a zoom goes. The band's edges are found on a sample about 128 rows tall, so they can be half a
 * row off, and the picture's own edge is often a soft blended row: zoomed, that shows as a thin dark line along the
 * top or bottom. Going 2.5% past the band (about TV overscan) keeps it off screen.
 */
const val PICTURE_ZOOM_OVERSCAN = 1.025f

/**
 * Where the whole decoded frame sits on screen for a zoom [progress] between 0 (whole frame, fitted and centred) and
 * 1 (the band fitted to the screen, [PICTURE_ZOOM_OVERSCAN] past it, and centred), as left, top, width, height in the container's units.
 */
fun pictureZoomFrame(
    containerWidth: Float,
    containerHeight: Float,
    frameWidth: Float,
    frameHeight: Float,
    band: PictureBand?,
    progress: Float
): FloatArray {
    if (containerWidth <= 0f || containerHeight <= 0f || frameWidth <= 0f || frameHeight <= 0f) {
        return floatArrayOf(0f, 0f, containerWidth, containerHeight)
    }
    val fit = min(containerWidth / frameWidth, containerHeight / frameHeight)
    val p = if (band == null) 0f else progress.coerceIn(0f, 1f)
    val zoom = band?.let { min(containerWidth / frameWidth, containerHeight / (frameHeight * it.height)) * PICTURE_ZOOM_OVERSCAN } ?: fit
    val scale = fit + (zoom - fit) * p
    val width = frameWidth * scale
    val height = frameHeight * scale
    val focus = 0.5f + (((band?.let { (it.top + it.bottom) / 2f }) ?: 0.5f) - 0.5f) * p
    return floatArrayOf((containerWidth - width) / 2f, containerHeight / 2f - focus * height, width, height)
}

/**
 * The shape a frame shows at, width over height: [width] x [height] stored pixels of [pixelRatio] (width / height of
 * one pixel), turned by [rotationDegrees] for display. A quarter turn either way (90, 270, -90) swaps the sides, so a
 * phone's upright clip stored as 1920x1080 with a 90 tag is tall. Null when the size isn't known.
 */
fun frameDisplayAspect(width: Int?, height: Int?, pixelRatio: Float = 1f, rotationDegrees: Int? = 0): Float? {
    if (width == null || height == null || width <= 0 || height <= 0) return null
    val ratio = if (pixelRatio.isFinite() && pixelRatio > 0f) pixelRatio else 1f
    val stored = width * ratio / height
    val turned = ((rotationDegrees ?: 0) % 360 + 360) % 360
    return if (turned == 90 || turned == 270) 1f / stored else stored
}

/** Which way a phone holds the player for a picture (TOUCH-10). */
enum class PictureOrientation { Portrait, Landscape }

/**
 * TOUCH-10 with PLAY-63: the shape the viewer sees decides. A frame of [frameAspect] (displayed width / height)
 * narrower than square plays upright; one zoomed to its wide [band] plays as the band does. Whole frame on a zoomed
 * clip ([zoomed] false) is the tall frame again. Null while the shape isn't known.
 */
fun pictureOrientation(frameAspect: Float?, band: PictureBand?, zoomed: Boolean): PictureOrientation? {
    if (frameAspect == null || !frameAspect.isFinite() || frameAspect <= 0f) return null
    val shown = if (zoomed && band != null && band.height > 0f) band.aspect(frameAspect) else frameAspect
    return if (shown < 1f) PictureOrientation.Portrait else PictureOrientation.Landscape
}
