/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.ui.look

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.PlayerLook

/**
 * The seek bar over video on every screen: amber as far as it has played, a white knob, and a gap between chapters.
 * [marks] are the chapters' starts, 0 to 1; they go when any chapter would be narrower than [least], as a comb says nothing.
 */
fun DrawScope.drawSeekBar(
    played: Float,
    marks: List<Float>,
    thickness: Dp,
    knob: Dp,
    gap: Dp,
    least: Dp,
    /** The remote is on the bar: a quiet ring of light stands around the knob. */
    lit: Boolean = false,
    rtl: Boolean = false,
    knobShown: Boolean = true
) {
    val tall = thickness.toPx()
    val top = (size.height - tall) / 2f
    val at = played.coerceIn(0f, 1f) * size.width
    val cuts = (listOf(0f) + marks.filter { it > 0f && it < 1f }.sorted() + 1f).map { it * size.width }
        .takeIf { edges -> edges.zipWithNext().all { (a, b) -> b - a >= least.toPx() } } ?: listOf(0f, size.width)
    fun piece(from: Float, to: Float, color: Color) {
        if (to <= from) return
        drawRoundRect(color, Offset(if (rtl) size.width - to else from, top), Size(to - from, tall), CornerRadius(tall / 2f))
    }
    cuts.zipWithNext().forEachIndexed { i, (a, b) ->
        val from = if (i == 0) a else a + gap.toPx() / 2f
        val to = if (i == cuts.size - 2) b else b - gap.toPx() / 2f
        piece(from, to, DarkLook.track)
        piece(from, minOf(to, at), DarkLook.amber)
    }
    if (!knobShown) return
    val radius = knob.toPx() / 2f
    val x = (if (rtl) size.width - at else at).coerceIn(radius, (size.width - radius).coerceAtLeast(radius))
    val center = Offset(x, size.height / 2f)
    if (lit) drawCircle(DarkLook.track, radius * 1.7f, center)
    drawCircle(PlayerLook.shade.copy(alpha = .6f), radius + 1f, center)
    drawCircle(Color.White, radius, center)
}
