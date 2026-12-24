/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt

/** Where the row that was at [from] lands when its middle is at [middle]: past every row whose own middle its nearer edge, [half] a row on, has crossed. */
internal fun landing(from: Int, middle: Float, half: Float, middles: Map<Int, Float>): Int {
    // Carried so far that its own place is out of sight, it goes the way the rows in sight lie from there.
    val down = middles[from]?.let { middle >= it } ?: middles.keys.any { it > from }
    val crossed = if (down) middles.filter { (i, at) -> i > from && middle + half > at }.keys.maxOrNull()
        else middles.filter { (i, at) -> i < from && middle - half < at }.keys.minOrNull()
    return crossed ?: from
}

/** Rows of a list that a mouse takes hold of and puts somewhere else; [keys] are their lazy keys in order. */
@Stable
internal class DragOrder(private val list: LazyListState) {
    var keys by mutableStateOf<List<Any>>(emptyList())
    var onMove: (Int, Int) -> Unit = { _, _ -> }
    var held by mutableStateOf<Int?>(null)
        private set
    private var pulled by mutableFloatStateOf(0f)
    /** Where the held row's middle was when it was taken, in the list's own window. */
    private var origin = 0f
    private var height by mutableFloatStateOf(0f)
    var target by mutableIntStateOf(0)
        private set

    private fun rows() = list.layoutInfo.visibleItemsInfo.mapNotNull { info -> keys.indexOf(info.key).takeIf { it >= 0 }?.let { it to info } }

    fun take(index: Int) {
        val row = rows().firstOrNull { it.first == index }?.second ?: return
        held = index; target = index; pulled = 0f; origin = row.offset + row.size / 2f; height = row.size + list.layoutInfo.mainAxisItemSpacing.toFloat()
    }
    fun pull(by: Float) { pulled += by; aim() }
    private fun aim() { held?.let { from -> target = landing(from, origin + pulled, height / 2, rows().associate { (i, info) -> i to info.offset + info.size / 2f }) } }
    fun drop(keep: Boolean) {
        val from = held ?: return
        held = null
        if (keep && target != from) onMove(from, target)
    }
    /** How far a row stands from its own place while another is on its way past it. */
    fun offset(index: Int): Float {
        val from = held ?: return 0f
        if (index == from) return rows().firstOrNull { it.first == from }?.second?.let { origin + pulled - it.offset - it.size / 2f } ?: pulled
        return when (index) { in from + 1..target -> -height; in target..<from -> height; else -> 0f }
    }
    /** Near the top or the foot the list goes on by itself. */
    suspend fun creep() {
        while (held != null) {
            withFrameNanos { }
            val at = origin + pulled
            val info = list.layoutInfo
            val near = 72f
            val step = when { at < info.viewportStartOffset + near -> -((info.viewportStartOffset + near - at) / 5).coerceAtMost(18f); at > info.viewportEndOffset - near -> ((at - info.viewportEndOffset + near) / 5).coerceAtMost(18f); else -> 0f }
            if (step.roundToInt() != 0 && list.scrollBy(step) != 0f) aim()
        }
    }
}

@Composable
internal fun rememberDragOrder(list: LazyListState, keys: List<Any>, onMove: (from: Int, to: Int) -> Unit): DragOrder {
    val order = remember(list) { DragOrder(list) }
    SideEffect { order.keys = keys; order.onMove = onMove }
    LaunchedEffect(order.held != null) { order.creep() }
    return order
}

/** The row at [index] can be dragged up and down with the mouse; a plain click on it stays a click. */
internal fun Modifier.dragRow(order: DragOrder, index: Int, enabled: Boolean): Modifier = composed {
    val pin = LocalPinnableContainer.current
    val at by rememberUpdatedState(index)
    val held = order.held == index
    // The others step aside; the held row stays with the mouse, and a row that was let go is in its place at once.
    val aside by animateFloatAsState(if (held) 0f else order.offset(index), if (order.held == null) snap() else tween(120))
    zIndex(if (held) 1f else 0f)
        .graphicsLayer { translationY = if (order.held == index) order.offset(index) else if (order.held == null) 0f else aside; shadowElevation = if (held) 24f else 0f; shape = RoundedCornerShape(12.dp); clip = false }
        .then(if (!enabled) Modifier else Modifier.pointerInput(order) {
            var kept: androidx.compose.ui.layout.PinnableContainer.PinnedHandle? = null
            fun end(keep: Boolean) { order.drop(keep); kept?.release(); kept = null }
            // The list can be locked, or its page left, in the middle of a drag: the row is let go of then too.
            try {
                detectVerticalDragGestures(onDragStart = { kept = pin?.pin(); order.take(at) }, onDragEnd = { end(true) }, onDragCancel = { end(false) }) { change, by -> change.consume(); order.pull(by) }
            } finally { end(false) }
        })
}

/** Says that its row can be dragged; the whole row can. */
@Composable
internal fun DragGrip(shown: Boolean = true) = Icon(DesktopGlyph.Grip, null,
    Modifier.size(20.dp).graphicsLayer { alpha = if (shown) .7f else 0f }.pointerHoverIcon(PointerIcon(java.awt.Cursor(java.awt.Cursor.MOVE_CURSOR))), tint = MaterialTheme.colorScheme.onSurfaceVariant)
