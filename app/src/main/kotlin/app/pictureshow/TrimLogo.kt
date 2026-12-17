package app.pictureshow

import android.graphics.Bitmap
import coil3.size.Size
import coil3.transform.Transformation

/**
 * Cuts the empty border off a title's clear art. Many logo files center the drawing on a wide transparent canvas, so
 * fitting the file to the page's edge left the drawing itself standing well inside it.
 */
internal object TrimLogo : Transformation() {
    override val cacheKey = "trim-logo-1"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val width = input.width
        val row = IntArray(width)
        var left = width
        var right = -1
        var top = -1
        var bottom = -1
        for (y in 0 until input.height) {
            input.getPixels(row, 0, width, 0, y, width, 1)
            val first = row.indexOfFirst(::drawn)
            if (first < 0) continue
            if (top < 0) top = y
            bottom = y
            left = minOf(left, first)
            right = maxOf(right, row.indexOfLast(::drawn))
        }
        // Nothing drawn, or nothing to cut.
        if (right < 0 || left == 0 && top == 0 && right == width - 1 && bottom == input.height - 1) return input
        return Bitmap.createBitmap(input, left, top, right - left + 1, bottom - top + 1)
    }

    private fun drawn(pixel: Int) = (pixel ushr 24) >= 8
}
