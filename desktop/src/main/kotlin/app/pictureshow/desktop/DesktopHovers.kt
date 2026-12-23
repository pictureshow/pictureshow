/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay

/**
 * What comes and goes over the window with the pointer: a button's name, the picture above the seek bar. The window draws
 * them itself, on top of everything. A popup is a scene of its own, and when one goes away because the pointer leaves the
 * window, Compose still lays it out: "RootNodeOwner is already disposed", and the app closes.
 */
internal class DesktopHovers {
    val shown = mutableStateMapOf<Any, DesktopHover>()
    var root: LayoutCoordinates? = null
}
/** [place] gets the window's size and its own, and answers in window pixels. */
internal class DesktopHover(val place: (window: IntSize, own: IntSize) -> IntOffset, val content: @Composable () -> Unit)
internal val LocalDesktopHovers = staticCompositionLocalOf<DesktopHovers?> { null }

@Composable
internal fun DesktopHoverHost(content: @Composable () -> Unit) {
    val hovers = remember { DesktopHovers() }
    Box(Modifier.fillMaxSize().onGloballyPositioned { hovers.root = it }) {
        CompositionLocalProvider(LocalDesktopHovers provides hovers, content = content)
        hovers.shown.entries.forEach { (owner, hover) -> key(owner) {
            Layout(hover.content, Modifier.matchParentSize()) { measurables, constraints ->
                val own = measurables.map { it.measure(Constraints(maxWidth = constraints.maxWidth, maxHeight = constraints.maxHeight)) }
                val window = IntSize(constraints.maxWidth, constraints.maxHeight)
                layout(window.width, window.height) { own.forEach { it.place(hover.place(window, IntSize(it.width, it.height))) } }
            }
        } }
    }
}

/** Shows [content] over the window for as long as this is composed, placed by where its parent stands. */
@Composable
internal fun DesktopHoverOver(place: (anchor: IntRect, window: IntSize, own: IntSize) -> IntOffset, content: @Composable () -> Unit) {
    val hovers = LocalDesktopHovers.current ?: return
    val key = remember { Any() }
    val latest by rememberUpdatedState(place)
    val drawn by rememberUpdatedState(content)
    var anchor by remember { mutableStateOf<IntRect?>(null) }
    Layout({}, Modifier.onGloballyPositioned { spot -> anchor = hovers.root?.let { root -> spot.parentLayoutCoordinates?.let { it.inside(root) } } }) { _, _ -> layout(0, 0) {} }
    val ready = anchor != null
    DisposableEffect(hovers, ready) {
        if (ready) hovers.shown[key] = DesktopHover({ window, own -> anchor?.let { latest(it, window, own) } ?: IntOffset.Zero }) { drawn() }
        onDispose { hovers.shown.remove(key) }
    }
}
/** Null for a place in a sheet or a dialog: those are scenes of their own, with no common ground to measure on. */
private fun LayoutCoordinates.inside(root: LayoutCoordinates): IntRect? =
    if (!isAttached || !root.isAttached || findRootCoordinates() != root.findRootCoordinates()) null else root.localBoundingBoxOf(this, clipBounds = false).let { IntRect(it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt()) }

internal enum class TipSide { Below, Above, Beside }

/** Where a tip goes: centred on its button, on the asked side, turned over where the window ends. */
internal fun tipPosition(side: TipSide, at: IntRect, window: IntSize, own: IntSize, gap: Int): IntOffset {
    fun inside(value: Int, own: Int, window: Int) = value.coerceIn(gap, (window - own - gap).coerceAtLeast(gap))
    if (side == TipSide.Beside) return IntOffset(inside(at.right + gap, own.width, window.width), inside(at.center.y - own.height / 2, own.height, window.height))
    val below = at.bottom + gap; val above = at.top - gap - own.height
    val y = if (side == TipSide.Below) below.takeIf { it + own.height <= window.height } ?: above else above.takeIf { it >= 0 } ?: below
    return IntOffset(inside(at.center.x - own.width / 2, own.width, window.width), y)
}

/** A button's name, once the pointer has rested on it. A click has said enough. */
@Composable
internal fun DesktopTooltip(label: String, above: Boolean = false, side: TipSide = if (above) TipSide.Above else TipSide.Below, delayMillis: Long = 500, enabled: Boolean = true, content: @Composable () -> Unit) {
    val hovers = LocalDesktopHovers.current
    val key = remember { Any() }
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    var over by remember { mutableStateOf(false) }
    val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
    Box(Modifier.onGloballyPositioned { place[0] = it }.pointerInput(Unit) {
        awaitPointerEventScope { while (true) when (awaitPointerEvent(PointerEventPass.Initial).type) { PointerEventType.Enter -> over = true; PointerEventType.Exit, PointerEventType.Press -> over = false } }
    }, propagateMinConstraints = true) { content() }
    LaunchedEffect(over, enabled, label, hovers) {
        if (!over || !enabled || hovers == null) return@LaunchedEffect
        delay(delayMillis)
        try {
            hovers.shown[key] = DesktopHover({ window, own -> hovers.root?.let { place[0]?.inside(it) }?.let { tipPosition(side, it, window, own, gap) } ?: IntOffset.Zero }) {
                Text(label, Modifier.clearAndSetSemantics {}.background(SheetColor, RoundedCornerShape(8.dp)).border(1.dp, Color.White.copy(alpha = .1f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp), color = Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
            kotlinx.coroutines.awaitCancellation()
        } finally { hovers.shown.remove(key) }
    }
}
