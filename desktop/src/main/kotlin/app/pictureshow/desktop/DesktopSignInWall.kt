/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import app.pictureshow.ui.LocalLook
import app.pictureshow.ui.WideLook
import coil3.compose.AsyncImage
import kotlin.math.ceil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The twelve posters that come with the app, for a computer that knows no server yet. */
private val ownPosters: List<ImageBitmap> by lazy {
    (1..12).mapNotNull { n ->
        runCatching { DesktopInputMode::class.java.getResourceAsStream("/signin-wall/%02d.webp".format(n))!!.use { org.jetbrains.skia.Image.makeFromEncoded(it.readBytes()).toComposeImageBitmap() } }.getOrNull()
    }
}
private const val WALL = .35f
private const val STEPS_A_SECOND = 8
/** A minute and a half, then they stand: a page left open with its code costs nothing. */
private const val STEPS = 90 * STEPS_A_SECOND
private fun drift(step: Int) = step / STEPS.toFloat()

/** Posters behind the sign-in pages: the app's own, or once a server is known here [posters] from it. They drift slowly, and stand still with less motion. */
@Composable
internal fun SignInWall(posters: List<String>, modifier: Modifier = Modifier) {
    val bundled by produceState(emptyList<ImageBitmap>()) { value = withContext(Dispatchers.IO) { ownPosters } }
    val page = LocalLook.current.page
    // Two or three points a second: a new frame for every one the screen can show would keep a processor busy for nothing anyone sees.
    val drifts = !LocalLessMotion.current && LocalWindowInfo.current.isWindowFocused
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(drifts) { while (drifts && step < STEPS) { delay(1_000L / STEPS_A_SECOND); step++ } }
    BoxWithConstraints(modifier.fillMaxSize().clipToBounds().clearAndSetSemantics {}) {
        val gap = 20.dp
        val wide = 168.dp
        val tall = wide * 3 / 2
        val columns = ceil((maxWidth + gap) / (wide + gap)).toInt() + 1
        val rows = ceil((maxHeight + gap) / (tall + gap)).toInt() + 1
        val count = if (posters.size >= 12) posters.size else bundled.size
        if (count > 0) Column(Modifier.wrapContentSize(androidx.compose.ui.Alignment.TopStart, unbounded = true).graphicsLayer {
            alpha = WALL
            translationX = -(wide + gap).toPx() * .5f * drift(step)
            translationY = -(tall + gap).toPx() * .8f * drift(step)
        }, verticalArrangement = Arrangement.spacedBy(gap)) {
            repeat(rows) { row ->
                Row(Modifier.offset(x = if (row % 2 == 0) 0.dp else -(wide + gap) / 2), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    repeat(columns) { column ->
                        // Each row starts elsewhere, so no poster stands under itself.
                        val n = (row * 5 + column) % count
                        val shape = Modifier.size(wide, tall).clip(RoundedCornerShape(WideLook.pictureRadius))
                        if (posters.size >= 12) AsyncImage(posters[n], null, shape.background(LocalLook.current.panel), contentScale = ContentScale.Crop)
                        else Image(bundled[n], null, shape, contentScale = ContentScale.Crop)
                    }
                }
            }
        }
        // The words stand on the left, on nearly the page's own colour.
        Box(Modifier.fillMaxSize().drawWithContent {
            drawRect(Brush.horizontalGradient(0f to page.copy(alpha = .9f), .5f to page.copy(alpha = .82f), 1f to page.copy(alpha = .3f)))
            drawRect(Brush.verticalGradient(0f to page.copy(alpha = .7f), .2f to page.copy(alpha = 0f)))
        })
    }
}
