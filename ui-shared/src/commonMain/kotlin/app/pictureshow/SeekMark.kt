/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** The mark's size before a button scales it. */
const val LIVE_SEEK_MARK_DP = 32

/** A circular replay/forward mark with an actual numeral; the button owns its speech and disabled tint. */
@Composable
fun LiveSeekMark(forward: Boolean, seconds: Int, live: Boolean = true, scale: Float = 1f) {
    val content = LocalContentColor.current
    val tint = content.copy(alpha = 1f)
    // Apply the disabled opacity once to the whole mark: overlapping arc/arrow strokes must not brighten it.
    Box(
        Modifier.size(LIVE_SEEK_MARK_DP.dp).testTag(if (live) "touch:live-seek-mark" else "touch:video-seek-mark").graphicsLayer {
            alpha = content.alpha
            scaleX = scale
            scaleY = scale
            compositingStrategy = CompositingStrategy.Offscreen
        }.clearAndSetSemantics {},
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(32.dp)) {
            val unit = size.width / 32f
            scale(if (forward) -1f else 1f, 1f) {
                drawArc(
                    tint,
                    -70f,
                    290f,
                    false,
                    topLeft = Offset(5f * unit, 6f * unit),
                    size = Size(22f * unit, 22f * unit),
                    style = Stroke(2f * unit, cap = StrokeCap.Round)
                )
                drawPath(
                    Path().apply {
                        moveTo(5f * unit, 6f * unit)
                        lineTo(12f * unit, 6f * unit)
                        lineTo(5f * unit, 13f * unit)
                        close()
                    },
                    tint
                )
            }
        }
        // Part of the drawing: it keeps to its ring at any text size, and the button's name says the number.
        val number = with(LocalDensity.current) { 10.dp.toSp() }
        Text("$seconds", color = tint, fontSize = number, fontWeight = FontWeight.Bold)
    }
}
