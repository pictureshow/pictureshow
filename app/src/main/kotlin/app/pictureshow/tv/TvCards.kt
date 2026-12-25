/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */

/** What every picture on the television shares: how it takes the remote, its one badge and its progress line. */
package app.pictureshow.tv

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import app.pictureshow.touchActionIcon
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.Motion
import app.pictureshow.ui.TvLook
import app.pictureshow.ui.TvType
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

val PictureShape: Shape = RoundedCornerShape(TvLook.pictureRadius)

/** Material's surfaces cut their content to their shape; this one leaves room for a ring standing clear of a picture. */
internal object RingRoom : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val room = with(density) { 48.dp.toPx() }
        return Outline.Rectangle(Rect(-room, -room, size.width + room, size.height + room))
    }
}

/**
 * Under the remote a picture grows a little, lifts off the page and gets a white ring standing clear of it; the words under
 * it stay where they are. Goes before the clip. It is all drawing: a move of focus neither composes nor measures a card.
 */
fun Modifier.pictureFocus(focused: State<Boolean>, round: Boolean = false): Modifier = this then PictureFocus(focused, round)

private data class PictureFocus(val focused: State<Boolean>, val round: Boolean) : ModifierNodeElement<PictureFocusNode>() {
    override fun create() = PictureFocusNode(focused, round)
    override fun update(node: PictureFocusNode) = node.update(focused, round)
}

private class PictureFocusNode(private var focused: State<Boolean>, private var round: Boolean) :
    Modifier.Node(),
    DrawModifierNode,
    ObserverModifierNode {
    private val fraction = Animatable(0f)
    private var moving: Job? = null
    private var on = false

    override fun onAttach() = follow()
    override fun onObservedReadsChanged() = follow()

    fun update(focused: State<Boolean>, round: Boolean) {
        this.focused = focused
        this.round = round
        follow()
    }

    private fun follow() {
        val was = on
        observeReads { on = focused.value }
        // Not the animation's own target: that one changes only once it has begun, and a card the remote passes over
        // within a frame would keep its ring.
        if (on == was) return
        val target = if (on) 1f else 0f
        moving?.cancel()
        moving = coroutineScope.launch {
            fraction.animateTo(target, tween(if (on) Motion.focusIn else Motion.focusOut, easing = Motion.curve))
        }
    }

    override fun ContentDrawScope.draw() {
        val shown = fraction.value
        if (shown <= 0f) return drawContent()
        val grown = 1f + (TvLook.focusCardScale - 1f) * shown
        val radius = if (round) size.minDimension / 2f else TvLook.pictureRadius.toPx()
        val spread = TvLook.focusShadowBlur.toPx()
        val shadow = shadowOf(size, radius, spread)
        val reach = Size(size.width + spread * 2, size.height + spread * 2)
        scale(grown) {
            drawImage(
                shadow,
                dstOffset = IntOffset((-spread).roundToInt(), (TvLook.focusShadowOffset.toPx() - spread).roundToInt()),
                dstSize = IntSize(reach.width.roundToInt(), reach.height.roundToInt()),
                alpha = shown
            )
            this@draw.drawContent()
        }
        val width = TvLook.focusRingWidth.toPx()
        val out = TvLook.focusRingGap.toPx() + width / 2f
        val ring = Size(size.width * grown + out * 2, size.height * grown + out * 2)
        drawRoundRect(
            DarkLook.focus,
            topLeft = Offset((size.width - ring.width) / 2f, (size.height - ring.height) / 2f),
            size = ring,
            cornerRadius = CornerRadius(radius * grown + out),
            style = Stroke(width),
            alpha = shown
        )
    }
}

/** Drawn once per card size, at a quarter of it: the blur hides the difference, and moving focus only draws a picture. */
private val shadows = LruCache<Triple<Int, Int, Int>, ImageBitmap>(12)

private fun shadowOf(size: Size, radius: Float, spread: Float): ImageBitmap {
    val key = Triple(size.width.roundToInt(), size.height.roundToInt(), radius.roundToInt())
    shadows.get(key)?.let { return it }
    val small = .25f
    val bitmap = createBitmap(
        ((size.width + spread * 2) * small).roundToInt().coerceAtLeast(1),
        ((size.height + spread * 2) * small).roundToInt().coerceAtLeast(1)
    )
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb((DarkLook.shadow.alpha * 255).roundToInt(), 0, 0, 0)
        // A design tool's blur is twice the spread the platform's radius gives.
        maskFilter = BlurMaskFilter((spread * small * .8f).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
    }
    Canvas(bitmap).drawRoundRect(
        RectF(spread * small, spread * small, (spread + size.width) * small, (spread + size.height) * small),
        radius * small,
        radius * small,
        paint
    )
    return bitmap.asImageBitmap().also { shadows.put(key, it) }
}

/** A card is its picture and the words under it, with no box: [pictureFocus] marks the picture, and the words brighten. */
@Composable
fun PictureCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) = Card(
    onClick = onClick,
    modifier = modifier.ownPress(),
    onLongClick = onLongClick,
    shape = CardDefaults.shape(RingRoom),
    colors = CardDefaults.colors(
        containerColor = Color.Transparent,
        contentColor = DarkLook.second,
        focusedContainerColor = Color.Transparent,
        focusedContentColor = DarkLook.text,
        pressedContainerColor = Color.Transparent,
        pressedContentColor = DarkLook.text
    ),
    scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f),
    border = CardDefaults.border(border = Border.None, focusedBorder = Border.None, pressedBorder = Border.None),
    content = content
)

/** Seen: an amber disc with a dark tick and a ring of page colour round it. */
@Composable
fun WatchedBadge(modifier: Modifier = Modifier) {
    Box(
        modifier.padding(TvLook.badgeInset - TvLook.badgeRing).size(TvLook.badge + TvLook.badgeRing * 2)
            .background(DarkLook.badge, CircleShape).padding(TvLook.badgeRing).background(DarkLook.amber, CircleShape)
            .testTag("card:watched"),
        contentAlignment = Alignment.Center
    ) { Icon(touchActionIcon("check"), null, Modifier.size(TvLook.badgeTick), tint = DarkLook.onAmber) }
}

/** A row of cards inside a page's margins that runs on to the screen's edges, as Home's do; pad its content by the margin. */
fun Modifier.toScreenEdges(): Modifier = layout { measurable, constraints ->
    val out = TvLook.margin.roundToPx()
    val row = measurable.measure(constraints.copy(minWidth = constraints.maxWidth + out * 2, maxWidth = constraints.maxWidth + out * 2))
    layout(constraints.maxWidth, row.height) { row.place(-out, 0) }
}

/** How many episodes are still to see. */
@Composable
fun CountBadge(label: String, modifier: Modifier = Modifier) {
    Text(
        label,
        modifier.padding(TvLook.badgeInset).heightIn(min = TvLook.badge).background(DarkLook.badge, CircleShape)
            .padding(horizontal = TvLook.badgeCountPadding, vertical = 2.dp).testTag("card:unplayed"),
        color = DarkLook.text,
        maxLines = 1,
        style = TvType.small
    )
}

/** How far the viewer is: amber on white, over a shade at the picture's foot so it shows on any of it. */
@Composable
fun ProgressLine(fraction: Float, modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxWidth().height(TvLook.progressShadeHeight)
            .background(Brush.verticalGradient(listOf(Color.Transparent, DarkLook.page.copy(alpha = .8f)))),
        contentAlignment = Alignment.BottomStart
    ) {
        Box(
            Modifier.padding(TvLook.progressInset).fillMaxWidth().height(TvLook.progressHeight).background(DarkLook.track, CircleShape)
        ) { Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(DarkLook.amber, CircleShape)) }
    }
}
