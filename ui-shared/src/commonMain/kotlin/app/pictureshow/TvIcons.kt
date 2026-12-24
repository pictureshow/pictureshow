/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Original line marks for the TV navigation rail and detail actions, drawn in code like the app's other icons.
 * Kinds the app already draws (home, search, play, heart, check, live TV, captions) come from those sets so a mark means
 * the same thing on every screen.
 */
fun tvIcon(kind: String): ImageVector {
    when (kind) {
        "home", "search", "libraries" -> return touchNavIcon(kind)
        "play", "heart", "heart-outline", "check", "eye", "eye-off", "more", "sort" -> return touchActionIcon(kind)
        "live-tv" -> return app.pictureshow.ui.CatalogGlyphs.LiveTv
        "captions" -> return playerActionIcon("cc")
        "info" -> return playerActionIcon("info")
    }
    return ImageVector.Builder(kind, 24.dp, 24.dp, 24f, 24f).apply {
        path(
            stroke = SolidColor(Color.White),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            when (kind) {
                "chevron-down" -> {
                    moveTo(7f, 10f)
                    lineTo(12f, 15f)
                    lineTo(17f, 10f)
                }
                "restart" -> {
                    // An open circle turning back on itself, with its arrowhead at the top.
                    moveTo(5.5f, 9f)
                    arcTo(7.5f, 7.5f, 0f, true, true, 4.5f, 13f)
                    moveTo(5.5f, 4.5f)
                    lineTo(5.5f, 9f)
                    lineTo(10f, 9f)
                }
                "download" -> {
                    moveTo(12f, 4f)
                    lineTo(12f, 15f)
                    moveTo(7f, 10.5f)
                    lineTo(12f, 15.5f)
                    lineTo(17f, 10.5f)
                    moveTo(5f, 19.5f)
                    lineTo(19f, 19.5f)
                }
                "settings" -> {
                    // A gear: eight teeth around a hole.
                    val teeth = 8
                    for (corner in 0 until teeth * 4) {
                        // Two corners at the tooth's top, two at its foot; the top is the narrower.
                        val out = corner % 4 < 2
                        val turn = (corner / 4 + floatArrayOf(-.17f, .17f, .27f, .73f)[corner % 4]) * 2 * PI.toFloat() / teeth
                        val reach = if (out) 9.3f else 7f
                        val x = 12f + reach * sin(turn)
                        val y = 12f - reach * cos(turn)
                        if (corner == 0) moveTo(x, y) else lineTo(x, y)
                    }
                    close()
                    circle(12f, 12f, 2.8f)
                }
                "requests" -> {
                    circle(12f, 12f, 9f)
                    moveTo(12f, 8f)
                    lineTo(12f, 16f)
                    moveTo(8f, 12f)
                    lineTo(16f, 12f)
                }
                "customize" -> {
                    // A pencil.
                    moveTo(4f, 20f)
                    lineTo(4.5f, 16f)
                    lineTo(15.5f, 5f)
                    lineTo(19f, 8.5f)
                    lineTo(8f, 19.5f)
                    close()
                    moveTo(13f, 7.5f)
                    lineTo(16.5f, 11f)
                }
                "movies" -> {
                    roundRect(3.5f, 5f, 20.5f, 19f)
                    moveTo(8f, 5f)
                    lineTo(8f, 19f)
                    moveTo(16f, 5f)
                    lineTo(16f, 19f)
                    moveTo(3.5f, 12f)
                    lineTo(20.5f, 12f)
                }
                "shows" -> {
                    roundRect(3f, 5f, 21f, 16.5f)
                    moveTo(8.5f, 20f)
                    lineTo(15.5f, 20f)
                }
                "music" -> {
                    moveTo(9f, 17.5f)
                    lineTo(9f, 5.5f)
                    lineTo(19f, 3.5f)
                    lineTo(19f, 15.5f)
                    circle(6.5f, 17.5f, 2.5f)
                    circle(16.5f, 15.5f, 2.5f)
                }
                "collection" -> {
                    moveTo(7f, 4f)
                    lineTo(17f, 4f)
                    moveTo(5f, 7f)
                    lineTo(19f, 7f)
                    roundRect(3.5f, 10f, 20.5f, 20f)
                }
                "playlist" -> {
                    moveTo(4f, 6f)
                    lineTo(17f, 6f)
                    moveTo(4f, 11f)
                    lineTo(17f, 11f)
                    moveTo(4f, 16f)
                    lineTo(10f, 16f)
                    moveTo(14f, 14f)
                    lineTo(14f, 20f)
                    lineTo(19f, 17f)
                    close()
                }
                "photos" -> {
                    roundRect(3.5f, 5f, 20.5f, 19f)
                    moveTo(4f, 17f)
                    lineTo(9f, 12f)
                    lineTo(13f, 16f)
                    lineTo(15.5f, 13.5f)
                    lineTo(20f, 18f)
                    circle(15.5f, 9f, 1.5f)
                }
                "books" -> {
                    moveTo(12f, 6.5f)
                    lineTo(12f, 19.5f)
                    moveTo(12f, 6.5f)
                    lineTo(5f, 4.5f)
                    lineTo(3.5f, 4.5f)
                    lineTo(3.5f, 17.5f)
                    lineTo(5f, 17.5f)
                    lineTo(12f, 19.5f)
                    lineTo(19f, 17.5f)
                    lineTo(20.5f, 17.5f)
                    lineTo(20.5f, 4.5f)
                    lineTo(19f, 4.5f)
                    close()
                }
                "add" -> {
                    moveTo(12f, 4.5f)
                    lineTo(12f, 19.5f)
                    moveTo(4.5f, 12f)
                    lineTo(19.5f, 12f)
                }
                "switch-server" -> {
                    // Two opposed arrows: change to another server.
                    moveTo(4f, 8f)
                    lineTo(19f, 8f)
                    moveTo(15.5f, 4.5f)
                    lineTo(19f, 8f)
                    lineTo(15.5f, 11.5f)
                    moveTo(20f, 16f)
                    lineTo(5f, 16f)
                    moveTo(8.5f, 12.5f)
                    lineTo(5f, 16f)
                    lineTo(8.5f, 19.5f)
                }
                "downloads" -> {
                    moveTo(12f, 3.5f)
                    lineTo(12f, 13f)
                    moveTo(8f, 9f)
                    lineTo(12f, 13f)
                    lineTo(16f, 9f)
                    moveTo(4f, 14f)
                    lineTo(4f, 19.5f)
                    lineTo(20f, 19.5f)
                    lineTo(20f, 14f)
                }
                "videos" -> {
                    // Play-square for YouTube and home-video libraries (distinct from the TV Shows monitor).
                    roundRect(3f, 5f, 21f, 19f, 3f)
                    moveTo(10f, 9f)
                    lineTo(16f, 12f)
                    lineTo(10f, 15f)
                    close()
                }
                "repeat", "repeat-one" -> {
                    // Two arrows chasing each other round; repeating one song puts its 1 in the middle.
                    moveTo(4f, 11.5f)
                    lineTo(4f, 9.5f)
                    arcTo(2.5f, 2.5f, 0f, false, true, 6.5f, 7f)
                    lineTo(19.5f, 7f)
                    moveTo(16.5f, 4f)
                    lineTo(19.5f, 7f)
                    lineTo(16.5f, 10f)
                    moveTo(20f, 12.5f)
                    lineTo(20f, 14.5f)
                    arcTo(2.5f, 2.5f, 0f, false, true, 17.5f, 17f)
                    lineTo(4.5f, 17f)
                    moveTo(7.5f, 14f)
                    lineTo(4.5f, 17f)
                    lineTo(7.5f, 20f)
                    if (kind == "repeat-one") {
                        moveTo(11f, 10.8f)
                        lineTo(12.5f, 10f)
                        lineTo(12.5f, 14f)
                    }
                }
                "queue" -> {
                    // A list with a note at its end.
                    moveTo(3.5f, 6f)
                    lineTo(13f, 6f)
                    moveTo(3.5f, 11f)
                    lineTo(13f, 11f)
                    moveTo(3.5f, 16f)
                    lineTo(9f, 16f)
                    moveTo(17.5f, 16.5f)
                    lineTo(17.5f, 6f)
                    lineTo(21f, 6f)
                    circle(15.2f, 16.8f, 2.3f)
                }
                "lyrics" -> {
                    // Quoted words: a speech bubble with its quotation marks.
                    moveTo(6.5f, 4.5f)
                    lineTo(17.5f, 4.5f)
                    arcTo(3f, 3f, 0f, false, true, 20.5f, 7.5f)
                    lineTo(20.5f, 13.5f)
                    arcTo(3f, 3f, 0f, false, true, 17.5f, 16.5f)
                    lineTo(11.5f, 16.5f)
                    lineTo(7.5f, 20f)
                    lineTo(7.5f, 16.5f)
                    lineTo(6.5f, 16.5f)
                    arcTo(3f, 3f, 0f, false, true, 3.5f, 13.5f)
                    lineTo(3.5f, 7.5f)
                    arcTo(3f, 3f, 0f, false, true, 6.5f, 4.5f)
                    close()
                    moveTo(10f, 8.8f)
                    lineTo(9f, 12f)
                    moveTo(15f, 8.8f)
                    lineTo(14f, 12f)
                }
                "move" -> {
                    moveTo(8f, 19f)
                    lineTo(8f, 5f)
                    moveTo(4.5f, 8.5f)
                    lineTo(8f, 5f)
                    lineTo(11.5f, 8.5f)
                    moveTo(16f, 5f)
                    lineTo(16f, 19f)
                    moveTo(12.5f, 15.5f)
                    lineTo(16f, 19f)
                    lineTo(19.5f, 15.5f)
                }
                "shuffle" -> {
                    moveTo(3f, 7f)
                    lineTo(7.5f, 7f)
                    lineTo(15.5f, 17f)
                    lineTo(20.5f, 17f)
                    moveTo(3f, 17f)
                    lineTo(7.5f, 17f)
                    lineTo(15.5f, 7f)
                    lineTo(20.5f, 7f)
                    moveTo(18f, 4.5f)
                    lineTo(20.5f, 7f)
                    lineTo(18f, 9.5f)
                    moveTo(18f, 14.5f)
                    lineTo(20.5f, 17f)
                    lineTo(18f, 19.5f)
                }
                "history" -> {
                    circle(12f, 12f, 8.5f)
                    moveTo(12f, 7.5f)
                    lineTo(12f, 12f)
                    lineTo(15.5f, 14f)
                }
                "clear" -> {
                    moveTo(6f, 6f)
                    lineTo(18f, 18f)
                    moveTo(18f, 6f)
                    lineTo(6f, 18f)
                }
                "person" -> {
                    circle(12f, 8.5f, 3.5f)
                    moveTo(5.5f, 20f)
                    arcTo(6.5f, 6.5f, 0f, false, true, 18.5f, 20f)
                }
                "mic" -> {
                    roundRect(9f, 3.5f, 15f, 13.5f, r = 3f)
                    moveTo(6.5f, 11.5f)
                    arcTo(5.5f, 5.5f, 0f, false, false, 17.5f, 11.5f)
                    moveTo(12f, 17f)
                    lineTo(12f, 20.5f)
                    moveTo(8.5f, 20.5f)
                    lineTo(15.5f, 20.5f)
                }
                else -> {
                    // folder (any other library)
                    moveTo(3.5f, 6f)
                    lineTo(9.5f, 6f)
                    lineTo(11.5f, 8f)
                    lineTo(20.5f, 8f)
                    lineTo(20.5f, 19f)
                    lineTo(3.5f, 19f)
                    close()
                }
            }
        }
    }.build()
}

/** The rail mark for a library, from its collection type and name (YouTube/home videos ≠ TV Shows). */
fun libraryIconKind(collectionType: String?, name: String? = null): String =
    app.pictureshow.core.libraryRailIconKind(collectionType, name)

private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
    moveTo(cx - r, cy)
    arcTo(r, r, 0f, true, true, cx + r, cy)
    arcTo(r, r, 0f, true, true, cx - r, cy)
    close()
}

private fun PathBuilder.roundRect(left: Float, top: Float, right: Float, bottom: Float, r: Float = 2f) {
    moveTo(left + r, top)
    lineTo(right - r, top)
    arcTo(r, r, 0f, false, true, right, top + r)
    lineTo(right, bottom - r)
    arcTo(r, r, 0f, false, true, right - r, bottom)
    lineTo(left + r, bottom)
    arcTo(r, r, 0f, false, true, left, bottom - r)
    lineTo(left, top + r)
    arcTo(r, r, 0f, false, true, left + r, top)
    close()
}
