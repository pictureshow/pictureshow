/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */

package app.pictureshow

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TouchLook
import app.pictureshow.ui.TvLook

/** The pages a viewer waits for, by what they are made of. */
internal enum class Arriving { Shelves, Wide, Posters, Rows, Page }

private class ArrivingSizes(
    val wide: Size,
    val poster: Size,
    val gap: Dp,
    val rowGap: Dp,
    val radius: Dp,
    val wideFirst: Boolean,
    val height: Dp
)

private const val ARRIVING_WAIT_MS = 150
private const val ARRIVING_FADE_MS = 200
private const val SWEEP_MS = 1_400

/** On a TV the shapes stand still at first: a page that comes at once has nothing moving to pay for. */
private const val TV_SWEEP_AFTER_MS = 2_000L

/**
 * A page on its way: nothing for a moment, then the shapes of what is coming, where it will be, with a slow light over them.
 * [label] is what a screen reader hears; null where the page says it already.
 */
@Composable
internal fun ArrivingShapes(
    kind: Arriving,
    label: String?,
    tv: Boolean,
    modifier: Modifier = Modifier,
    /** The least a card of the page's own grid is wide, so as many shapes stand in a row as cards will. */
    cell: Dp? = null
) {
    val sizes = if (tv) TvArriving else TouchArriving
    val scheme = androidx.compose.material3.MaterialTheme.colorScheme
    val shape = when {
        tv -> DarkLook.panel
        // White panels don't show on the light page.
        scheme.surface.luminance() > .5f -> scheme.surfaceContainerHighest
        else -> scheme.surfaceContainer
    }
    val light = if (tv) DarkLook.raised else lerp(shape, scheme.onSurface, .06f)
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(ARRIVING_FADE_MS, delayMillis = ARRIVING_WAIT_MS)) }
    val sweep = if (rememberAfterDelay(true, if (tv) TV_SWEEP_AFTER_MS else 0L)) arrivingSweep() else null
    Spacer(
        modifier.fillMaxWidth().height(sizes.height).clipToBounds()
            .graphicsLayer { alpha = shown.value }
            .then(
                if (label == null) {
                    Modifier
                } else {
                    Modifier.semantics {
                        text = AnnotatedString(label)
                        liveRegion = LiveRegionMode.Polite
                    }
                }
            )
            .drawBehind {
                val brush = sweep?.let {
                    val middle = it.value * size.width
                    Brush.horizontalGradient(listOf(shape, light, shape), middle - size.width * .3f, middle + size.width * .3f)
                } ?: SolidColor(shape)
                shapes(kind, sizes, brush, cell)
            }
    )
}

@Composable
private fun arrivingSweep(): State<Float> = rememberInfiniteTransition(label = "arriving").animateFloat(
    -.4f,
    1.4f,
    infiniteRepeatable(tween(SWEEP_MS, easing = LinearEasing), RepeatMode.Restart),
    label = "arriving-sweep"
)

private fun DrawScope.shapes(kind: Arriving, sizes: ArrivingSizes, brush: Brush, cell: Dp?) {
    val round = CornerRadius(sizes.radius.toPx())
    val gap = sizes.gap.toPx()
    fun box(x: Float, y: Float, width: Float, height: Float) = drawRoundRect(brush, Offset(x, y), Size(width, height), round)
    fun line(x: Float, y: Float, width: Dp, height: Dp) =
        drawRoundRect(brush, Offset(x, y), Size(width.toPx().coerceAtMost(size.width - x), height.toPx()), CornerRadius(height.toPx() / 2))

    fun shelf(top: Float, card: Size): Float {
        line(0f, top + 6.dp.toPx(), 168.dp, 16.dp)
        val y = top + 36.dp.toPx()
        val width = card.width.dp.toPx()
        val height = card.height.dp.toPx()
        var x = 0f
        while (x < size.width) {
            box(x, y, width, height)
            x += width + gap
        }
        return y + height + sizes.rowGap.toPx()
    }

    /** As the grid fits them: as many as go in, sharing what is left over. */
    fun grid(card: Size) {
        val least = (cell ?: card.width.dp).toPx()
        val columns = ((size.width + gap) / (least + gap)).toInt().coerceAtLeast(1)
        val width = (size.width - gap * (columns - 1)) / columns
        val height = width * card.height / card.width
        var y = 0f
        while (y < size.height) {
            repeat(columns) { box(it * (width + gap), y, width, height) }
            y += height + sizes.rowGap.toPx()
        }
    }

    when (kind) {
        Arriving.Shelves -> {
            var y = 0f
            var wide = sizes.wideFirst
            while (y < size.height) {
                y = shelf(y, if (wide) sizes.wide else sizes.poster)
                wide = false
            }
        }

        Arriving.Wide -> grid(sizes.wide)

        Arriving.Posters -> grid(sizes.poster)

        Arriving.Rows -> {
            val height = 72.dp.toPx()
            val width = height * 16 / 9
            var y = 0f
            while (y < size.height) {
                box(0f, y, width, height)
                line(width + 16.dp.toPx(), y + 16.dp.toPx(), 200.dp, 14.dp)
                line(width + 16.dp.toPx(), y + 42.dp.toPx(), 120.dp, 12.dp)
                y += height + 16.dp.toPx()
            }
        }

        Arriving.Page -> {
            line(0f, 0f, 280.dp, 32.dp)
            line(0f, 52.dp.toPx(), 200.dp, 14.dp)
            line(0f, 84.dp.toPx(), 420.dp, 14.dp)
            line(0f, 108.dp.toPx(), 380.dp, 14.dp)
            line(0f, 144.dp.toPx(), 150.dp, 44.dp)
        }
    }
}

private val TvArriving = ArrivingSizes(
    wide = Size(TvLook.wideCardWidth.value, TvLook.wideCardHeight.value),
    poster = Size(TvLook.posterWidth.value, TvLook.posterHeight.value),
    gap = TvLook.cardGap,
    rowGap = 65.dp,
    radius = TvLook.pictureRadius,
    wideFirst = true,
    height = 440.dp
)

private val TouchArriving = ArrivingSizes(
    wide = Size(TouchLook.wideCardWidth.value, TouchLook.wideCardHeight.value),
    poster = Size(TouchLook.posterWidth.value, TouchLook.posterHeight.value),
    gap = TouchLook.cardGap,
    rowGap = 56.dp,
    radius = TouchLook.pictureRadius,
    wideFirst = true,
    height = 560.dp
)

/** A page with nothing on it: a picture, a line, and the one thing to do about it, in the middle. */
@Composable
internal fun EmptyPage(
    icon: ImageVector,
    line: String,
    tv: Boolean,
    modifier: Modifier = Modifier,
    more: String? = null,
    button: (@Composable () -> Unit)? = null
) {
    Column(
        modifier.fillMaxWidth().padding(vertical = if (tv) 72.dp else 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        val scheme = androidx.compose.material3.MaterialTheme.colorScheme
        val quiet: Color = if (tv) DarkLook.second else scheme.onSurfaceVariant
        Icon(icon, null, Modifier.size(if (tv) 48.dp else 56.dp), tint = quiet)
        val words = Modifier.widthIn(max = 480.dp)
        if (tv) {
            val type = androidx.tv.material3.MaterialTheme.typography
            val titleLarge = type.titleLarge.copy(lineBreak = LineBreak.Heading)
            val bodyLarge = type.bodyLarge.copy(lineBreak = LineBreak.Heading)
            androidx.tv.material3.Text(line, words.semantics { heading() }, style = titleLarge, textAlign = TextAlign.Center)
            more?.let { androidx.tv.material3.Text(it, words, color = quiet, style = bodyLarge, textAlign = TextAlign.Center) }
        } else {
            val type = androidx.compose.material3.MaterialTheme.typography
            val titleLarge = type.titleLarge.copy(lineBreak = LineBreak.Heading)
            val bodyLarge = type.bodyLarge.copy(lineBreak = LineBreak.Heading)
            androidx.compose.material3.Text(line, words.semantics { heading() }, style = titleLarge, textAlign = TextAlign.Center)
            more?.let { androidx.compose.material3.Text(it, words, color = quiet, style = bodyLarge, textAlign = TextAlign.Center) }
        }
        button?.invoke()
    }
}
