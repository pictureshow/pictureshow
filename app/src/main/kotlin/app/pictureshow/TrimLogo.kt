package app.pictureshow

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import coil3.size.Size
import coil3.transform.Transformation

/** Under this against the page colour a logo's own drawing can't be read there. */
private const val LOGO_CONTRAST = 3f

/** A logo that would vanish into the page; the request fails and the name is written out instead. */
// Not shown: the name stands there instead.
internal class UnreadableLogo : Exception("logo too close to the page colour")

/**
 * Cuts the empty border off a title's clear art. Many logo files center the drawing on a wide transparent canvas, so
 * fitting the file to the page's edge left the drawing itself standing well inside it. A logo whose average colour is too
 * close to [page] to be read on it is refused ([UnreadableLogo]).
 */
internal class TrimLogo(private val page: Color) : Transformation() {
    override val cacheKey = "trim-logo-2-${page.toArgb()}"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val width = input.width
        val row = IntArray(width)
        var left = width
        var right = -1
        var top = -1
        var bottom = -1
        var light = 0.0
        var weight = 0.0
        for (y in 0 until input.height) {
            input.getPixels(row, 0, width, 0, y, width, 1)
            val first = row.indexOfFirst(::drawn)
            if (first < 0) continue
            if (top < 0) top = y
            bottom = y
            left = minOf(left, first)
            right = maxOf(right, row.indexOfLast(::drawn))
            if (y % 4 == 0) {
                for (x in 0 until width step 4) {
                    val alpha = (row[x] ushr 24) / 255.0
                    light += alpha * Color(row[x] or 0xFF000000.toInt()).luminance()
                    weight += alpha
                }
            }
        }
        if (weight > 0) {
            val drawing = (light / weight + .05).toFloat()
            val paper = page.luminance() + .05f
            if (maxOf(drawing, paper) / minOf(drawing, paper) < LOGO_CONTRAST) throw UnreadableLogo()
        }
        // Nothing drawn, or nothing to cut.
        if (right < 0 || left == 0 && top == 0 && right == width - 1 && bottom == input.height - 1) return input
        return Bitmap.createBitmap(input, left, top, right - left + 1, bottom - top + 1)
    }

    private fun drawn(pixel: Int) = (pixel ushr 24) >= 8
}
