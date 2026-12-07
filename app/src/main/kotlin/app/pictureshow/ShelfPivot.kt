/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The one pivot every vertical list of shelves uses (Home, the Movies/TV/YouTube Recommended tabs, Music Recommended):
 * the shelf holding the focused card scrolls so its own top (its heading) sits exactly at the top of the list's
 * viewport. Nothing of the shelf above stays in view, so its captions never float under the hero, and every shelf
 * lands at the same place whatever its cards are (posters, wide tiles, round faces). The lead from the shelf's top to
 * the card is measured from the laid-out shelf each time, never a constant.
 *
 * Shelves inside the list must re-provide [platform] for their own horizontal scrolling ([ShelfRowScrolling]). Items
 * that aren't shelves ([pivots] false for their key, e.g. Home's Switch user / Sign out footer) scroll only as far as
 * it takes to show them, so the shelf above keeps its place instead of being cut in half at the top.
 */
internal class ShelfPivotSpec(
    private val list: LazyListState,
    private val platform: BringIntoViewSpec,
    private val pivots: (Any) -> Boolean = { true }
) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        shelfPivotDistance(list.layoutInfo, offset, size, containerSize, pivots)
            ?: platform.calculateScrollDistance(offset, size, containerSize)
}

/**
 * The scroll that puts the list item containing the focused rect ([offset], [size], relative to the viewport) at the
 * top of the viewport, or null when no laid-out item holds it or the focused rect itself is taller than the viewport
 * (the platform pivot then decides). A shelf a little taller than the viewport (large type, a short screen) still
 * starts at the top, heading first, unless that would put the focused card's bottom off screen; then the card's
 * bottom meets the viewport's and as much of the heading shows as fits (review-f1 #11).
 */
internal fun shelfPivotDistance(
    info: LazyListLayoutInfo,
    offset: Float,
    size: Float,
    containerSize: Float,
    pivots: (Any) -> Boolean = { true }
): Float? {
    val center = offset + size / 2f
    // Item offsets count from the content start; the viewport begins viewportStartOffset (minus the top padding) before it.
    val start = info.viewportStartOffset
    val item = info.visibleItemsInfo.firstOrNull { item ->
        val top = (item.offset - start).toFloat()
        center >= top && center < top + item.size
    } ?: return null
    if (size > containerSize) return null
    val top = (item.offset - start).toFloat()
    if (item.size > containerSize && pivots(item.key)) {
        val cardBottom = offset + size
        return if (cardBottom - top <= containerSize) top else cardBottom - containerSize
    }
    if (item.size > containerSize) return null
    if (!pivots(item.key)) {
        val bottom = top + item.size
        return when {
            top < 0f -> top
            bottom > containerSize -> bottom - containerSize
            else -> 0f
        }
    }
    return top
}

/** Provides the shelf pivot for a vertical list of shelves; see [ShelfPivotSpec]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ShelfPivot(list: LazyListState, pivots: (Any) -> Boolean = { true }, content: @Composable () -> Unit) {
    val platform = LocalBringIntoViewSpec.current
    val currentPivots by rememberUpdatedState(pivots)
    val spec = remember(list, platform) { ShelfPivotSpec(list, platform) { currentPivots(it) } }
    CompositionLocalProvider(LocalShelfRowBringIntoView provides platform, LocalBringIntoViewSpec provides spec, content = content)
}

private val LocalShelfRowBringIntoView = androidx.compose.runtime.staticCompositionLocalOf<BringIntoViewSpec?> { null }

/** A shelf's own (horizontal) scrolling keeps the platform's behaviour under a [ShelfPivot]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ShelfRowScrolling(content: @Composable () -> Unit) {
    val platform = LocalShelfRowBringIntoView.current
    if (platform == null) content() else CompositionLocalProvider(LocalBringIntoViewSpec provides platform, content = content)
}

/**
 * Space under the last shelf so it too can pivot to the top: the viewport less [shortestShelf], never under [minimum].
 * Pass the returned modifier to the list so it can measure its viewport.
 */
@Composable
internal fun rememberShelfListEnd(shortestShelf: Dp = 160.dp, minimum: Dp = 28.dp): Pair<Modifier, Dp> {
    // A restored near-end scroll position is clamped during the first measure if its tail starts at the minimum.
    // Restore the previous viewport together with that scroll position, then measure again for width/font changes.
    var viewport by rememberSaveable { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val end = with(density) { (viewport.toDp() - shortestShelf).coerceAtLeast(minimum) }
    return Modifier.onSizeChanged { viewport = it.height } to end
}
