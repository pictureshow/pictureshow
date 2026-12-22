/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Small local Material-style glyphs for desktop actions; keeps desktop free of an icons dependency. */
object DesktopGlyph {
    val Dice by lazy { outlineGlyph("Dice") { moveTo(6f, 4f); lineTo(18f, 4f); curveTo(19.1f, 4f, 20f, 4.9f, 20f, 6f); lineTo(20f, 18f); curveTo(20f, 19.1f, 19.1f, 20f, 18f, 20f); lineTo(6f, 20f); curveTo(4.9f, 20f, 4f, 19.1f, 4f, 18f); lineTo(4f, 6f); curveTo(4f, 4.9f, 4.9f, 4f, 6f, 4f); close(); moveTo(8.5f, 8.5f); lineTo(8.6f, 8.6f); moveTo(15.4f, 8.5f); lineTo(15.5f, 8.6f); moveTo(12f, 12f); lineTo(12.1f, 12.1f); moveTo(8.5f, 15.4f); lineTo(8.6f, 15.5f); moveTo(15.4f, 15.4f); lineTo(15.5f, 15.5f) } }
    val Minus by lazy { outlineGlyph("Minus") { moveTo(5f, 12f); lineTo(19f, 12f) } }
    val Plus by lazy { outlineGlyph("Plus") { moveTo(5f, 12f); lineTo(19f, 12f); moveTo(12f, 5f); lineTo(12f, 19f) } }
    val VolumeOff by lazy { outlineGlyph("VolumeOff") { moveTo(4f, 9.5f); lineTo(7.5f, 9.5f); lineTo(11.5f, 6f); lineTo(11.5f, 18f); lineTo(7.5f, 14.5f); lineTo(4f, 14.5f); close(); moveTo(16f, 9.5f); lineTo(21f, 14.5f); moveTo(21f, 9.5f); lineTo(16f, 14.5f) } }
    val ExitFullscreen by lazy { outlineGlyph("ExitFullscreen") { moveTo(9f, 4f); lineTo(9f, 9f); lineTo(4f, 9f); moveTo(15f, 4f); lineTo(15f, 9f); lineTo(20f, 9f); moveTo(9f, 20f); lineTo(9f, 15f); lineTo(4f, 15f); moveTo(15f, 20f); lineTo(15f, 15f); lineTo(20f, 15f) } }
    val EnterFullscreen by lazy { outlineGlyph("EnterFullscreen") { moveTo(4f, 9f); lineTo(4f, 4f); lineTo(9f, 4f); moveTo(15f, 4f); lineTo(20f, 4f); lineTo(20f, 9f); moveTo(4f, 15f); lineTo(4f, 20f); lineTo(9f, 20f); moveTo(20f, 15f); lineTo(20f, 20f); lineTo(15f, 20f) } }
    val Minimize by lazy { outlineGlyph("Minimize") { moveTo(6f, 12f); lineTo(18f, 12f) } }
    val Maximize by lazy { outlineGlyph("Maximize") { moveTo(6f, 6f); lineTo(18f, 6f); lineTo(18f, 18f); lineTo(6f, 18f); close() } }
    val Close by lazy { outlineGlyph("Close") { moveTo(6.5f, 6.5f); lineTo(17.5f, 17.5f); moveTo(17.5f, 6.5f); lineTo(6.5f, 17.5f) } }
    val TransportBack by lazy { outlineGlyph("TransportBack") { moveTo(5f,12f); curveTo(5f,16.4f,8.6f,20f,13f,20f); curveTo(17.4f,20f,21f,16.4f,21f,12f); curveTo(21f,7.6f,17.4f,4f,13f,4f); curveTo(10f,4f,7.3f,5.6f,5.9f,8f); moveTo(6f,4f); lineTo(6f,8f); lineTo(10f,8f) } }
    val Info by lazy { outlineGlyph("Info") { moveTo(12f,2f); arcTo(10f,10f,0f,true,true,11.9f,22f); arcTo(10f,10f,0f,false,true,12f,2f); close(); moveTo(12f,10f); lineTo(12f,17f); moveTo(12f,6f); lineTo(12f,7f) } }
    val Star by lazy { glyph("Star") { starPath() } }
    val StarOutline by lazy { outlineGlyph("StarOutline") { starPath() } }
    val Play by lazy { glyph("Play") { moveTo(7f,4f); lineTo(20f,12f); lineTo(7f,20f); close() } }
    val Pause by lazy { glyph("Pause") { moveTo(6f,4f); lineTo(10f,4f); lineTo(10f,20f); lineTo(6f,20f); close(); moveTo(14f,4f); lineTo(18f,4f); lineTo(18f,20f); lineTo(14f,20f); close() } }
    val TransportForward by lazy { outlineGlyph("TransportForward") { moveTo(19f,12f); curveTo(19f,16.4f,15.4f,20f,11f,20f); curveTo(6.6f,20f,3f,16.4f,3f,12f); curveTo(3f,7.6f,6.6f,4f,11f,4f); curveTo(14f,4f,16.7f,5.6f,18.1f,8f); moveTo(18f,4f); lineTo(18f,8f); lineTo(14f,8f) } }
    val Audio by lazy { glyph("Audio") { moveTo(3f,9f); lineTo(7f,9f); lineTo(12f,5f); lineTo(12f,19f); lineTo(7f,15f); lineTo(3f,15f); close(); moveTo(15f,9f); curveTo(17f,11f,17f,13f,15f,15f); close(); moveTo(18f,6f); curveTo(22f,10f,22f,14f,18f,18f); lineTo(16f,16f); curveTo(19f,13f,19f,11f,16f,8f); close() } }
    val Subtitles by lazy { glyph("Subtitles") { moveTo(3f,5f); lineTo(21f,5f); lineTo(21f,19f); lineTo(3f,19f); close(); moveTo(6f,9f); lineTo(18f,9f); lineTo(18f,11f); lineTo(6f,11f); close(); moveTo(6f,14f); lineTo(13f,14f); lineTo(13f,16f); lineTo(6f,16f); close() } }
    val Stop by lazy { glyph("Stop") { moveTo(5f,5f); lineTo(19f,5f); lineTo(19f,19f); lineTo(5f,19f); close() } }
    val Back by lazy { glyph("Back") { moveTo(20f,10f); lineTo(7f,10f); lineTo(13f,4f); lineTo(10f,1f); lineTo(1f,12f); lineTo(10f,23f); lineTo(13f,20f); lineTo(7f,14f); lineTo(20f,14f); close() } }
    val Fullscreen by lazy { glyph("Fullscreen") { moveTo(3f,3f); lineTo(10f,3f); lineTo(10f,6f); lineTo(6f,6f); lineTo(6f,10f); lineTo(3f,10f); close(); moveTo(14f,3f); lineTo(21f,3f); lineTo(21f,10f); lineTo(18f,10f); lineTo(18f,6f); lineTo(14f,6f); close(); moveTo(3f,14f); lineTo(6f,14f); lineTo(6f,18f); lineTo(10f,18f); lineTo(10f,21f); lineTo(3f,21f); close(); moveTo(18f,14f); lineTo(21f,14f); lineTo(21f,21f); lineTo(14f,21f); lineTo(14f,18f); lineTo(18f,18f); close() } }
    val Keyboard by lazy { glyph("Keyboard") { moveTo(2f,5f); lineTo(22f,5f); lineTo(22f,19f); lineTo(2f,19f); close(); moveTo(5f,8f); lineTo(8f,8f); lineTo(8f,11f); lineTo(5f,11f); close(); moveTo(10f,8f); lineTo(13f,8f); lineTo(13f,11f); lineTo(10f,11f); close(); moveTo(15f,8f); lineTo(18f,8f); lineTo(18f,11f); lineTo(15f,11f); close(); moveTo(5f,13f); lineTo(8f,13f); lineTo(8f,16f); lineTo(5f,16f); close(); moveTo(10f,13f); lineTo(18f,13f); lineTo(18f,16f); lineTo(10f,16f); close() } }
    val Watched by lazy { glyph("Watched") { moveTo(12f,1f); arcTo(11f,11f,0f,true,true,11.9f,23f); arcTo(11f,11f,0f,false,true,12f,1f); close(); moveTo(5f,12f); lineTo(8f,9f); lineTo(11f,12f); lineTo(17f,6f); lineTo(20f,9f); lineTo(11f,18f); close() } }
    val Favorite by lazy { glyph("Favorite") { moveTo(12f,21f); curveTo(10f,19f,2f,14f,2f,8f); curveTo(2f,3f,9f,1f,12f,7f); curveTo(15f,1f,22f,3f,22f,8f); curveTo(22f,14f,14f,19f,12f,21f); close() } }

    val WatchedOutline by lazy { outlineGlyph("WatchedOutline") { moveTo(12f,1f); arcTo(11f,11f,0f,true,true,11.9f,23f); arcTo(11f,11f,0f,false,true,12f,1f); close(); moveTo(6f,12f); lineTo(9f,15f); lineTo(18f,7f) } }
    val FavoriteOutline by lazy { outlineGlyph("FavoriteOutline") { moveTo(12f,21f); curveTo(10f,19f,2f,14f,2f,8f); curveTo(2f,3f,9f,1f,12f,7f); curveTo(15f,1f,22f,3f,22f,8f); curveTo(22f,14f,14f,19f,12f,21f); close() } }
    val ChevronDown by lazy { glyph("ChevronDown") { moveTo(5f,8f); lineTo(12f,15f); lineTo(19f,8f); lineTo(21f,10f); lineTo(12f,19f); lineTo(3f,10f); close() } }
    val Shuffle by lazy { outlineGlyph("Shuffle") { moveTo(3f,7f); lineTo(7f,7f); lineTo(15f,17f); lineTo(21f,17f); moveTo(3f,17f); lineTo(7f,17f); lineTo(15f,7f); lineTo(21f,7f); moveTo(18f,4f); lineTo(21f,7f); lineTo(18f,10f); moveTo(18f,14f); lineTo(21f,17f); lineTo(18f,20f) } }
    val Repeat by lazy { outlineGlyph("Repeat") { moveTo(4f,11f); lineTo(4f,8f); lineTo(19f,8f); moveTo(16f,5f); lineTo(19f,8f); lineTo(16f,11f); moveTo(20f,13f); lineTo(20f,16f); lineTo(5f,16f); moveTo(8f,19f); lineTo(5f,16f); lineTo(8f,13f) } }
    val ArrowUp by lazy { outlineGlyph("ArrowUp") { moveTo(12f,20f); lineTo(12f,4f); moveTo(6f,10f); lineTo(12f,4f); lineTo(18f,10f) } }
    val ArrowDown by lazy { outlineGlyph("ArrowDown") { moveTo(12f,4f); lineTo(12f,20f); moveTo(6f,14f); lineTo(12f,20f); lineTo(18f,14f) } }
    val ChevronRight by lazy { outlineGlyph("ChevronRight") { moveTo(9f,5f); lineTo(16f,12f); lineTo(9f,19f) } }
    val Remove by lazy { glyph("Remove") { moveTo(7f,3f); lineTo(17f,3f); lineTo(17f,5f); lineTo(21f,5f); lineTo(21f,7f); lineTo(3f,7f); lineTo(3f,5f); lineTo(7f,5f); close(); moveTo(5f,8f); lineTo(19f,8f); lineTo(18f,21f); lineTo(6f,21f); close(); moveTo(9f,10f); lineTo(11f,10f); lineTo(11f,19f); lineTo(9f,19f); close(); moveTo(13f,10f); lineTo(15f,10f); lineTo(15f,19f); lineTo(13f,19f); close() } }
    val Download by lazy { outlineGlyph("Download") { moveTo(12f,3f); lineTo(12f,15f); moveTo(7f,10f); lineTo(12f,15f); lineTo(17f,10f); moveTo(5f,20f); lineTo(19f,20f) } }

}

private fun glyph(name: String, body: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit) = ImageVector.Builder(
    name = name,
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f
).apply {

    path(fill = SolidColor(Color.White), pathFillType = PathFillType.EvenOdd) { body() }
}.build()

private fun outlineGlyph(name: String, body: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit) = ImageVector.Builder(
    name = name,
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f
).apply {
    path(fill = null, stroke = SolidColor(Color.White), strokeLineWidth = 2f,
        strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round,
        strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round) { body() }

}.build()

private fun androidx.compose.ui.graphics.vector.PathBuilder.starPath() {
    moveTo(12f,2f); lineTo(15f,8.5f); lineTo(22f,9.3f); lineTo(17f,14.2f); lineTo(18.3f,21f); lineTo(12f,17.6f); lineTo(5.7f,21f); lineTo(7f,14.2f); lineTo(2f,9.3f); lineTo(9f,8.5f); close()
}
