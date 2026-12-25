/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.accessibility.CaptioningManager
import androidx.core.graphics.createBitmap
import androidx.media3.common.text.Cue
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import app.pictureshow.core.playback.SubtitleStyle

typealias SubtitleSize = app.pictureshow.core.playback.SubtitleSize
typealias SubtitleBackground = app.pictureshow.core.playback.SubtitleBackground

data class SubtitleAppearance(
    val size: SubtitleSize = SubtitleSize.System,
    val background: SubtitleBackground = SubtitleBackground.System,
    val styling: SubtitleStyle = SubtitleStyle()
) {
    fun applyTo(view: SubtitleView, context: Context, heightScale: Float = 1f) {
        val manager = context.getSystemService(Context.CAPTIONING_SERVICE) as? CaptioningManager
        val enabled = manager?.isEnabled == true
        val systemStyle = if (enabled) CaptionStyleCompat.createFromCaptionStyle(manager!!.userStyle) else CaptionStyleCompat.DEFAULT
        val presentation = resolve(if (enabled) manager!!.fontScale else 1f, systemStyle)
        view.setViewType(SubtitleView.VIEW_TYPE_CANVAS)
        view.setStyle(presentation.style)
        view.setFractionalTextSize(presentation.textFraction * heightScale)
        // Explicit overrides should also override sizes/backgrounds embedded by the subtitle file.
        // SubtitleView preserves bitmap coordinates and dimensions when stripping text styling.
        view.setApplyEmbeddedStyles(background == SubtitleBackground.System && !styling.overrideEmbedded)
        view.setApplyEmbeddedFontSizes(size == SubtitleSize.System && !styling.overrideEmbedded)
    }

    internal fun resolve(systemScale: Float, systemStyle: CaptionStyleCompat): ResolvedSubtitleAppearance {
        val scale = when (size) {
            SubtitleSize.System -> systemScale.takeIf { it.isFinite() && it > 0 } ?: 1f
            SubtitleSize.Small -> 0.75f
            SubtitleSize.Normal -> 1f
            SubtitleSize.Large -> 1.25f
            SubtitleSize.ExtraLarge -> 1.5f
        }
        val base = when (background) {
            SubtitleBackground.System -> systemStyle
            SubtitleBackground.None -> overrideStyle(systemStyle, Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_NONE)
            SubtitleBackground.Shadow -> overrideStyle(systemStyle, Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW)
            SubtitleBackground.Box -> overrideStyle(systemStyle, Color.argb(204, 0, 0, 0), CaptionStyleCompat.EDGE_TYPE_NONE)
        }
        val custom = styling.normalized()
        val style = if (custom == SubtitleStyle()) {
            base
        } else {
            CaptionStyleCompat(
                withOpacity(color(custom.foreground, base.foregroundColor), custom.textOpacity),
                if (background == SubtitleBackground.None || background == SubtitleBackground.Shadow) {
                    Color.TRANSPARENT
                } else if (background == SubtitleBackground.System &&
                    custom.backgroundColor == "Black" &&
                    custom.backgroundOpacity == 80
                ) {
                    base.backgroundColor
                } else {
                    withOpacity(color(custom.backgroundColor, Color.BLACK), custom.backgroundOpacity)
                },
                base.windowColor,
                when (custom.edge) {
                    "None" -> CaptionStyleCompat.EDGE_TYPE_NONE
                    "Outline" -> CaptionStyleCompat.EDGE_TYPE_OUTLINE
                    "Shadow" -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
                    else -> base.edgeType
                },
                color(custom.edgeColor, base.edgeColor),
                if (custom.bold || custom.italic) {
                    Typeface.create(
                        base.typeface,
                        when {
                            custom.bold && custom.italic -> Typeface.BOLD_ITALIC
                            custom.bold -> Typeface.BOLD
                            custom.italic -> Typeface.ITALIC
                            else -> Typeface.NORMAL
                        }
                    )
                } else {
                    base.typeface
                }
            )
        }
        return ResolvedSubtitleAppearance(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * scale, style)
    }

    /** The height of two lines on a picture [videoHeight] tall, the most a caption usually has. */
    internal fun twoLines(context: Context, videoHeight: Int): Int {
        val manager = context.getSystemService(Context.CAPTIONING_SERVICE) as? CaptioningManager
        val systemScale = if (manager?.isEnabled == true) manager.fontScale else 1f
        return (resolve(systemScale, CaptionStyleCompat.DEFAULT).textFraction * videoHeight * 2 * CAPTION_LINE).toInt()
    }

    /** Called once per cue group/style, before safe-frame layout; image alpha never fades text. */
    internal fun cues(cues: List<Cue>): List<Cue> {
        val style = styling.normalized()
        if (style == SubtitleStyle()) return cues
        return cues.map { cue ->
            val builder = cue.buildUpon()
            cue.bitmap?.let { original ->
                if (style.imageOpacity < 100) {
                    val copy = createBitmap(original.width, original.height, Bitmap.Config.ARGB_8888)
                    Canvas(copy).drawBitmap(original, 0f, 0f, Paint().apply { alpha = style.imageOpacity * 255 / 100 })
                    builder.setBitmap(copy)
                }
            }
            if (cue.text != null) {
                if (style.bold || style.italic) {
                    val text = SpannableString(if (style.overrideEmbedded) cue.text.toString() else cue.text)
                    text.setSpan(
                        StyleSpan(
                            when {
                                style.bold && style.italic -> Typeface.BOLD_ITALIC
                                style.bold -> Typeface.BOLD
                                style.italic -> Typeface.ITALIC
                                else -> Typeface.NORMAL
                            }
                        ),
                        0,
                        text.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    builder.setText(text)
                }
                if (style.position != "Authored") {
                    builder.setLine(
                        when (style.position) {
                            "Top" -> 0.08f
                            "Middle" -> 0.5f
                            else -> 0.92f
                        },
                        Cue.LINE_TYPE_FRACTION
                    )
                        .setLineAnchor(
                            when (style.position) {
                                "Top" -> Cue.ANCHOR_TYPE_START
                                "Middle" -> Cue.ANCHOR_TYPE_MIDDLE
                                else -> Cue.ANCHOR_TYPE_END
                            }
                        )
                }
            }
            builder.build()
        }
    }

    private fun color(name: String, fallback: Int): Int = when (name) {
        "White" -> Color.WHITE
        "Yellow" -> Color.YELLOW
        "Black" -> Color.BLACK
        "Green" -> Color.GREEN
        "Cyan" -> Color.CYAN
        else -> fallback
    }

    private fun withOpacity(value: Int, opacity: Int) =
        Color.argb(opacity * 255 / 100, Color.red(value), Color.green(value), Color.blue(value))

    private fun overrideStyle(base: CaptionStyleCompat, backgroundColor: Int, edge: Int) = CaptionStyleCompat(
        base.foregroundColor,
        backgroundColor,
        Color.TRANSPARENT,
        edge,
        Color.BLACK,
        base.typeface
    )
}

/** A line of text with its own leading, against its size. */
private const val CAPTION_LINE = 1.2f

internal data class ResolvedSubtitleAppearance(val textFraction: Float, val style: CaptionStyleCompat)

/** Bounds of fit-mode video; bitmap subtitle fractions must be relative to these bounds. */
internal fun subtitleVideoFrame(width: Int, height: Int, videoSize: androidx.media3.common.VideoSize): android.graphics.Rect {
    if (width <= 0 || height <= 0 || videoSize.width <= 0 || videoSize.height <= 0) {
        return android.graphics.Rect(0, 0, width.coerceAtLeast(0), height.coerceAtLeast(0))
    }
    val pixels = videoSize.pixelWidthHeightRatio.takeIf { it.isFinite() && it > 0 } ?: 1f
    val ratio = videoSize.width.toDouble() * pixels / videoSize.height
    val frameWidth: Int
    val frameHeight: Int
    if (width.toDouble() / height > ratio) {
        frameHeight = height
        frameWidth = (height * ratio).toInt().coerceAtMost(width)
    } else {
        frameWidth = width
        frameHeight = (width / ratio).toInt().coerceAtMost(height)
    }
    val left = (width - frameWidth) / 2
    val top = (height - frameHeight) / 2
    return android.graphics.Rect(left, top, left + frameWidth, top + frameHeight)
}

/**
 * Keep the fitted video's origin and width, reserving only the area actually covered by our UI: controls from
 * [overlayTop] down, and a side sheet from [overlayLeft] rightwards.
 */
internal fun subtitleSafeFrame(video: android.graphics.Rect, overlayTop: Int?, gap: Int, overlayLeft: Int? = null): android.graphics.Rect =
    android.graphics.Rect(video).apply {
        if (overlayTop != null) bottom = minOf(bottom, (overlayTop - gap).coerceAtLeast(top + 1))
        if (overlayLeft != null) right = minOf(right, (overlayLeft - gap).coerceAtLeast(left + 1))
    }

/** Media3 rests text without a line of its own 8% above the bottom. Under an overlay it moves up only to the overlay's edge. */
internal fun subtitleBottomPadding(video: android.graphics.Rect, safe: android.graphics.Rect): Float {
    val resting = video.bottom - video.height() * SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION
    return ((safe.bottom - resting) / safe.height().coerceAtLeast(1)).coerceIn(0f, SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION)
}

/**
 * Text keeps its original size as the cue viewport shortens, and a placed cue its own spot on the picture, unless that
 * spot is covered. Explicit bitmap heights need the same compensation; implicit heights already use the unchanged
 * width. Clamp bitmap anchors as Media3's text painter does for text, so positioned PGS/DVD cues cannot extend beneath
 * the safe viewport.
 */
internal fun subtitleCuesInFrame(
    cues: List<Cue>,
    videoWidth: Int,
    videoHeight: Int,
    safeHeight: Int,
    safeWidth: Int = videoWidth
): List<Cue> {
    if (safeHeight <= 0 || videoHeight <= 0) return cues
    val beside = if (safeWidth in 1 until videoWidth) imagesBeside(cues, videoWidth, videoHeight, safeWidth) else cues
    if (safeHeight == videoHeight) return beside
    val scale = videoHeight.toFloat() / safeHeight
    return beside.map { cue ->
        val builder = cue.buildUpon()
        if (cue.textSize != Cue.DIMEN_UNSET &&
            cue.textSizeType != Cue.TEXT_SIZE_TYPE_ABSOLUTE
        ) {
            builder.setTextSize(cue.textSize * scale, cue.textSizeType)
        }
        val line = if (cue.line != Cue.DIMEN_UNSET && cue.lineType == Cue.LINE_TYPE_FRACTION) cue.line * scale else cue.line
        if (cue.bitmap == null && line != cue.line) builder.setLine(line.coerceAtMost(1f), Cue.LINE_TYPE_FRACTION)
        cue.bitmap?.let { bitmap ->
            val height = if (cue.bitmapHeight != Cue.DIMEN_UNSET) {
                cue.bitmapHeight * scale
            } else {
                videoWidth * cue.size * bitmap.height / bitmap.width / safeHeight
            }.coerceIn(0f, 1f)
            val anchor = anchorShare(cue.lineAnchor)
            builder.setBitmapHeight(height)
                .setLine(line.coerceIn(height * anchor, 1f - height * (1f - anchor)), Cue.LINE_TYPE_FRACTION)
        }
        builder.build()
    }
}

/** The part of the free width a line of image subtitles may take beside a side sheet. */
private const val IMAGE_LINE_ROOM = 0.94f

/** One image subtitle on the whole picture, in pixels, without the empty columns some discs put around the line. */
private class ImageLine(val image: Bitmap, val center: Float, val width: Float, val height: Float)

/**
 * PLAY-32: image subtitles beside a side sheet. Their places and sizes are shares of the picture's width, so a narrower
 * frame would squeeze them flat. They keep the size they have on the whole picture; only a line wider than the free part
 * gets smaller, in proportion, and the other lines on screen with it.
 */
private fun imagesBeside(cues: List<Cue>, videoWidth: Int, videoHeight: Int, safeWidth: Int): List<Cue> {
    val lines = cues.map { imageLine(it, videoWidth, videoHeight) }
    val widest = lines.maxOfOrNull { it?.width ?: 0f } ?: 0f
    if (widest <= 0f) return cues
    val room = safeWidth * IMAGE_LINE_ROOM
    val shrink = (room / widest).coerceAtMost(1f)
    return cues.zip(lines) { cue, line ->
        if (line == null) return@zip cue
        val width = line.width * shrink / safeWidth
        val margin = (1f - IMAGE_LINE_ROOM) / 2
        val height = line.height * shrink / videoHeight
        val builder = cue.buildUpon().setBitmap(line.image).setSize(width).setBitmapHeight(height)
            // A line in the middle of the picture is in the middle of the free part.
            .setPosition((line.center / videoWidth - width / 2).coerceIn(margin, (1f - margin - width).coerceAtLeast(margin)))
            .setPositionAnchor(Cue.ANCHOR_TYPE_START)
        if (cue.line != Cue.DIMEN_UNSET && cue.lineType == Cue.LINE_TYPE_FRACTION) {
            // Smaller around its own middle, so two lines stay apart.
            val anchor = anchorShare(cue.lineAnchor)
            builder.setLine(cue.line + (line.height / videoHeight - height) * (0.5f - anchor), Cue.LINE_TYPE_FRACTION)
        }
        builder.build()
    }
}

private fun imageLine(cue: Cue, videoWidth: Int, videoHeight: Int): ImageLine? {
    val bitmap = cue.bitmap ?: return null
    if (cue.size == Cue.DIMEN_UNSET || cue.size <= 0f || cue.position == Cue.DIMEN_UNSET) return null
    val width = cue.size * videoWidth
    val height = if (cue.bitmapHeight != Cue.DIMEN_UNSET) cue.bitmapHeight * videoHeight else width * bitmap.height / bitmap.width
    val left = cue.position * videoWidth - width * anchorShare(cue.positionAnchor)
    val ink = inkColumns(bitmap) ?: return ImageLine(bitmap, left + width / 2, width, height)
    val column = width / bitmap.width
    val image = if (ink.count() == bitmap.width) bitmap else Bitmap.createBitmap(bitmap, ink.first, 0, ink.count(), bitmap.height)
    return ImageLine(image, left + column * (ink.first + ink.last + 1) / 2, column * ink.count(), height)
}

/** The columns from the first to the last with anything drawn in them; null for an empty image. */
private fun inkColumns(bitmap: Bitmap): IntRange? {
    val row = IntArray(bitmap.width)
    var first = bitmap.width
    var last = -1
    for (y in 0 until bitmap.height) {
        bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
        val start = row.indexOfFirst { Color.alpha(it) != 0 }
        if (start < 0) continue
        first = minOf(first, start)
        last = maxOf(last, row.indexOfLast { Color.alpha(it) != 0 })
    }
    return if (last < 0) null else first..last
}

private fun anchorShare(anchor: Int): Float = when (anchor) {
    Cue.ANCHOR_TYPE_END -> 1f
    Cue.ANCHOR_TYPE_MIDDLE -> 0.5f
    else -> 0f
}

/**
 * PLAY-27 yields to subtitles placed in the top half of the frame (signs, forced translations, WebVTT `line:0`,
 * SSA `\an8`). Cues without an explicit line sit at the bottom, and a negative line number counts from the bottom.
 */
internal fun cuesNearTop(cues: List<Cue>): Boolean = cues.any { cue ->
    cue.line != Cue.DIMEN_UNSET &&
        when (cue.lineType) {
            Cue.LINE_TYPE_FRACTION -> cue.line < 0.5f
            Cue.LINE_TYPE_NUMBER -> cue.line >= 0f
            else -> false
        }
}
