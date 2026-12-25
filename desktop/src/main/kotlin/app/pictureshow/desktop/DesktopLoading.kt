/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pictureshow.core.tr
import app.pictureshow.ui.*
import kotlinx.coroutines.delay

/** How wide a music cover is before the row shares out what is left. */
internal val COVER_WIDTH = 168.dp

/** What a page is about to hold. */
internal enum class LoadingPage { Home, Rows, Grid, Covers, List }

/** The page's own shapes while it loads, with a slow light passing over them. A page that is there at once never shows them. */
@Composable
internal fun LoadingShapes(page: LoadingPage, modifier: Modifier = Modifier, top: Dp = 8.dp, words: String = tr("Loading")) {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(Loading.delay.toLong()); late = true }
    if (!late) return
    val look = LocalLook.current
    val inset = LocalPageInset.current
    val buttons = heroButtons()
    val rows = page == LoadingPage.Home || page == LoadingPage.Rows
    // Not shown: animation label.
    val passing = if (LocalLessMotion.current) null else rememberInfiniteTransition(label = "Loading").animateFloat(-.4f, 1.4f, infiniteRepeatable(tween(Loading.sweep, easing = LinearEasing)), label = "Loading")
    Canvas(modifier.fillMaxSize().semantics { contentDescription = words }) {
        val at = passing?.value ?: -1f
        val light = look.text.copy(alpha = .06f).compositeOver(look.panel)
        val fill = Brush.linearGradient(0f to look.panel, .5f to light, 1f to look.panel, start = Offset(size.width * (at - .25f), 0f), end = Offset(size.width * (at + .25f), size.height * .25f))
        val round = CornerRadius(WideLook.pictureRadius.toPx())
        val gap = WideLook.cardGap.toPx()
        fun shape(x: Float, y: Float, w: Float, h: Float, corner: CornerRadius = round) = drawRoundRect(fill, Offset(x, y), Size(w, h), corner)
        var y = top.toPx()
        val left = inset.toPx()
        if (page == LoadingPage.Home) {
            // The title, what is said about it and its two buttons, where Home will have them.
            val foot = HERO_LOGO_FOOT.toPx()
            val words = minOf(WideLook.textWidth.toPx(), size.width - left * 2)
            fun line(at: Float, w: Float, h: Float) = shape(left, at, w, h, CornerRadius(h / 2))
            shape(left, foot - 44.dp.toPx(), words * .6f, 44.dp.toPx())
            line(foot + 18.dp.toPx(), words * .3f, 11.dp.toPx())
            line(foot + 42.dp.toPx(), words * .95f, 11.dp.toPx())
            line(foot + 62.dp.toPx(), words * .75f, 11.dp.toPx())
            y = buttons.toPx()
            val high = WideLook.buttonHeight.toPx()
            shape(left, y, 132.dp.toPx(), high, CornerRadius(high / 2))
            shape(left + 144.dp.toPx(), y, 120.dp.toPx(), high, CornerRadius(high / 2))
            y += high + 18.dp.toPx() + ROW_GAP.toPx()
        }
        if (page == LoadingPage.List) {
            // Songs: a small picture, the title and who sings it.
            while (y < size.height) {
                val side = 40.dp.toPx()
                shape(left, y, side, side, CornerRadius(4.dp.toPx()))
                shape(left + side + gap, y + 6.dp.toPx(), minOf(size.width * .3f, 280.dp.toPx()), 11.dp.toPx(), CornerRadius(5.dp.toPx()))
                shape(left + side + gap, y + 24.dp.toPx(), minOf(size.width * .18f, 160.dp.toPx()), 9.dp.toPx(), CornerRadius(4.dp.toPx()))
                y += 56.dp.toPx()
            }
            return@Canvas
        }
        val covers = page == LoadingPage.Covers
        val posterWidth = if (covers) COVER_WIDTH.toPx() else WideLook.posterWidth.toPx()
        var row = 0
        while (y < size.height) {
            val wide = rows && row == 0
            val w = if (wide) WideLook.wideCardWidth.toPx() else posterWidth
            val h = if (wide) w * 9 / 16 else if (covers) w else w * 3 / 2
            if (rows) { shape(left, y + 4.dp.toPx(), 168.dp.toPx(), 14.dp.toPx(), CornerRadius(7.dp.toPx())); y += 38.dp.toPx() }
            var x = left
            while (if (rows) x < size.width else x + w <= size.width - left) {
                shape(x, y, w, h)
                shape(x, y + h + 10.dp.toPx(), w * .7f, 10.dp.toPx(), CornerRadius(5.dp.toPx()))
                x += w + gap
            }
            y += h + (if (rows) 72 else 52).dp.toPx()
            row++
        }
    }
}

/** A page that opens fades in and comes up a little; with less motion it only fades. */
@Composable
internal fun Modifier.pageEnters(page: String): Modifier {
    val less = LocalLessMotion.current
    val first = remember { page }
    val at = remember(page) { androidx.compose.animation.core.Animatable(if (page == first) 1f else 0f) }
    LaunchedEffect(at) { at.animateTo(1f, androidx.compose.animation.core.tween(if (less) Motion.reduced else Motion.page, easing = Motion.curve)) }
    return graphicsLayer { alpha = at.value; translationY = if (less) 0f else (1f - at.value) * Motion.pageRise.toPx() }
}
