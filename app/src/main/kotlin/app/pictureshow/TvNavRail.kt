/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import kotlinx.coroutines.launch

/** One place the TV rail goes. [avatar] replaces the icon with a lettered circle (the signed-in account). */
internal class RailEntry(
    val key: String,
    val label: String,
    val icon: ImageVector?,
    val tag: String,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val selected: Boolean = false,
    val modifier: Modifier = Modifier,
    val description: String = label,
    val avatar: String? = null,
    /** A gap before this entry separates groups (navigation, libraries, settings). */
    val groupStart: Boolean = false,
    /** Stays in view at the rail's foot, outside the part that scrolls (Settings). */
    val foot: Boolean = false
)

internal val RailCollapsedWidth = 72.dp
private val RailExpandedWidth = 248.dp

/**
 * HOME-24: TV Home's navigation, a rail of icons along the left edge that opens into labels while it holds focus and
 * closes when focus goes back to the content. Right (or Back) returns to the content through [onExit], so the viewer
 * lands on the card they left rather than wherever spatial search would put them.
 *
 * Open, it is a solid panel with its soft edge outside the label column, over a dim of the whole page. The rc42 panel was
 * a 98%-opaque gradient that faded out over its last fifth, right where the hero's text starts: on the projector the
 * hero's summary read through beside the labels, half-faded, and white text at 2-5% still shows in a dark room
 * (leg 190 `rail-open2.jpg`). The account stays pinned at the top, outside the part that scrolls, so it is one press up
 * from Search however many libraries the rail lists. Settings stays at the foot the same way, and the two ends meet: Up from
 * the account is Settings, Down from Settings the account. An entry that doesn't fit whole isn't drawn.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TvNavRail(
    entries: List<RailEntry>,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Home has nothing left for Back to do (the first card of the first row): Back opens the rail on Home, and a Back
     * there leaves the app, as a TV navigation drawer does. A first Back never closes the app from a card (rc66 #13).
     */
    openOnBack: Boolean = false,
    /** The page has nothing to focus yet, so focus lands here by itself: the rail stays closed until a key is pressed in it. */
    waiting: Boolean = false,
    /** A key was pressed in the rail: the viewer is using it. */
    onUsed: () -> Unit = {}
) {
    var focused by remember { mutableStateOf(false) }
    var used by remember { mutableStateOf(false) }
    val expanded = focused && (used || !waiting)
    var openedByBack by remember { mutableStateOf(false) }
    val homeEntry = remember { FocusRequester() }
    LaunchedEffect(expanded) { if (!expanded) openedByBack = false }
    val width by animateDpAsState(if (expanded) RailExpandedWidth else RailCollapsedWidth, tween(180), label = "rail-width")
    val labelAlpha by animateFloatAsState(if (expanded) 1f else 0f, tween(if (expanded) 200 else 90), label = "rail-labels")
    val forward = if (LocalLayoutDirection.current == LayoutDirection.Rtl) Key.DirectionLeft else Key.DirectionRight
    // Opened by Back, the rail lets the next Back through to the system, which closes the app.
    BackHandler(enabled = expanded && !openedByBack) { onExit() }
    BackHandler(enabled = !expanded && openOnBack) {
        openedByBack = true
        used = true
        homeEntry.requestFocus()
    }
    val pinned = entries.takeWhile { it.avatar != null }
    val feet = entries.filter { it.foot }
    val scrolled = entries.drop(pinned.size) - feet.toSet()
    val ends = remember { listOf(FocusRequester(), FocusRequester()) }
    val lastEntry = remember { FocusRequester() }
    val firstEntry = remember { FocusRequester() }
    val (top, bottom) = listOf(entries.firstOrNull(), entries.lastOrNull())
    Box(modifier.fillMaxSize()) {
        // The page behind an open rail dims, as a drawer's does, so nothing under the panel's soft edge competes with
        // the labels. Paint alpha on a plain fill: no offscreen layer.
        if (labelAlpha > 0f) {
            Box(Modifier.matchParentSize().background(RailScrim.copy(alpha = RailScrim.alpha * labelAlpha)))
        }
        Box(
            Modifier.align(Alignment.CenterStart).fillMaxHeight().width(width + RailEdgeWidth * labelAlpha).clipToBounds()
                .drawBehind {
                    val edge = RailEdgeWidth.toPx() * labelAlpha
                    val panel = size.width - edge
                    if (expanded || labelAlpha > 0f) {
                        drawRect(RailPanel, size = androidx.compose.ui.geometry.Size(panel, size.height))
                        if (edge > 0f) {
                            drawRect(
                                Brush.horizontalGradient(listOf(RailPanel, RailPanel.copy(alpha = 0f)), startX = panel, endX = size.width),
                                topLeft = androidx.compose.ui.geometry.Offset(panel, 0f),
                                size = androidx.compose.ui.geometry.Size(edge, size.height)
                            )
                        }
                    } else {
                        drawRect(Brush.horizontalGradient(listOf(Color(0x99080A10), Color(0x00080A10))))
                    }
                }.testTag("home:rail")
        ) {
            Column(
                Modifier.fillMaxHeight().width(RailExpandedWidth)
                    .padding(start = 12.dp, end = 16.dp, top = 28.dp, bottom = 20.dp)
                    .onFocusChanged {
                        focused = it.hasFocus
                        if (!it.hasFocus) used = false
                    }
                    .onPreviewKeyEvent {
                        if (it.type == KeyEventType.KeyDown && it.key == forward) {
                            onExit()
                            true
                        } else {
                            if (it.type == KeyEventType.KeyDown && it.key != Key.Back) {
                                used = true
                                onUsed()
                            }
                            false
                        }
                    }.focusGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Fast presses can leave several bring-into-view requests in flight, and the strip can settle between entry
                // edges (seen on the emulator: Home half under the account with Downloads focused). Once a scroll that a
                // focus move started stops, put the top edge back on an entry that keeps the focused one whole. The key is
                // dropped when the rail closes or a pinned entry takes focus, so reopening on the account never scrolls
                // the strip back to an entry left earlier (review-f1 #4).
                var focusedKey by remember { mutableStateOf<String?>(null) }
                var settlePending by remember { mutableStateOf(false) }

                @Composable
                fun Fixed(entry: RailEntry) = key(entry.key) {
                    Box(
                        Modifier.onFocusChanged { if (it.hasFocus) focusedKey = null }
                            .then(if (entry === top) Modifier.railEnd(ends[0], Key.DirectionUp, ends[1]) else Modifier)
                            .then(if (entry === bottom) Modifier.railEnd(ends[1], Key.DirectionDown, ends[0]) else Modifier)
                    ) { RailItem(entry, labelAlpha) }
                }
                val scroll = rememberScrollState()
                val scope = rememberCoroutineScope()
                Box(
                    // The list starts under the account: Down goes to its first entry and not to whichever is nearest.
                    Modifier.onFocusChanged { if (it.hasFocus) scope.launch { scroll.animateScrollTo(0) } }.onPreviewKeyEvent {
                        if (it.type != KeyEventType.KeyDown || it.key != Key.DirectionDown || scrolled.isEmpty()) {
                            return@onPreviewKeyEvent false
                        }
                        firstEntry.requestFocus()
                    }
                ) { Column(verticalArrangement = Arrangement.spacedBy(RailGap)) { pinned.forEach { Fixed(it) } } }
                val placed = remember { mutableStateMapOf<String, IntRange>() }
                var viewport by remember { mutableIntStateOf(0) }
                val gap = with(LocalDensity.current) { RailGap.roundToPx() }
                val wholeItems = remember(scroll, gap) { RailScrollSpec(scroll, placed, gap) }
                // Closing the rail brings the current place back into the strip (the top on Home), so the closed rail never
                // keeps a half-scrolled list with icons cut under the account.
                val selectedKey = scrolled.firstOrNull { it.selected }?.key
                LaunchedEffect(expanded, selectedKey, viewport) {
                    if (!expanded) {
                        focusedKey = null
                        settlePending = false
                    }
                    if (!expanded && viewport > 0) {
                        val target = selectedKey?.let(placed::get)?.let { railScrollTarget(it, 0, viewport, gap, placed.values) } ?: 0
                        if (target != scroll.value) scroll.animateScrollTo(target)
                    }
                }
                // An entry that leaves the rail (Live TV once the server says no tuners, a library removed) takes its
                // remembered focus with it, so the settle never aims at a place that no longer exists.
                val keys = scrolled.map { it.key }.toSet()
                LaunchedEffect(keys) { if (focusedKey != null && focusedKey !in keys) focusedKey = null }
                LaunchedEffect(expanded, scroll, viewport) {
                    if (!expanded || viewport <= 0) return@LaunchedEffect
                    snapshotFlow { scroll.isScrollInProgress }.collect { moving ->
                        // Only a scroll that a focus move started settles; a pointer or wheel scroll stays where it stops.
                        if (moving || !settlePending) return@collect
                        settlePending = false
                        val item = focusedKey?.let(placed::get) ?: return@collect
                        val target = railSettleTarget(item, scroll.value, viewport, gap, placed.values).coerceAtMost(scroll.maxValue)
                        if (target != scroll.value) scroll.animateScrollTo(target)
                    }
                }
                CompositionLocalProvider(LocalBringIntoViewSpec provides wholeItems) {
                    // Room under the last entry so the furthest scroll also starts on an entry's top edge. Padding, not a
                    // spacer: a spacer would add one more RailGap and the furthest scroll would end that much past it.
                    val tail = with(LocalDensity.current) { railTailSpace(placed.values, viewport).toDp() }
                    Column(
                        Modifier.fillMaxWidth().weight(1f).onSizeChanged { viewport = it.height }
                            .railTopFade(scroll).focusGroup().verticalScroll(scroll).padding(bottom = tail),
                        verticalArrangement = Arrangement.spacedBy(RailGap)
                    ) {
                        scrolled.forEach { entry ->
                            // Keyed by entry, so focus and place follow the entry, not its index, when libraries arrive
                            // or Live TV leaves (review-f1 #1).
                            key(entry.key) {
                                if (entry.groupStart) Spacer(Modifier.height(14.dp))
                                DisposableEffect(Unit) { onDispose { placed.remove(entry.key) } }
                                val whole by remember(entry.key) {
                                    derivedStateOf { placed[entry.key]?.let { it.last < scroll.value + viewport } ?: true }
                                }
                                val shown by animateFloatAsState(if (whole) 1f else 0f, tween(120), label = "rail-entry")
                                Box(
                                    Modifier.graphicsLayer { alpha = shown }.then(
                                        if (entry === scrolled.last()) Modifier.focusRequester(lastEntry) else Modifier
                                    ).then(
                                        if (entry === scrolled.first()) Modifier.focusRequester(firstEntry) else Modifier
                                    ).then(
                                        if (entry.key ==
                                            "home"
                                        ) {
                                            Modifier.focusRequester(homeEntry)
                                        } else {
                                            Modifier
                                        }
                                    ).onPlaced {
                                        val top = it.positionInParent().y.toInt()
                                        placed[entry.key] = top until top + it.size.height
                                    }.onFocusChanged {
                                        if (it.hasFocus) {
                                            focusedKey = entry.key
                                            settlePending = true
                                        }
                                    }
                                ) { RailItem(entry, labelAlpha) }
                            }
                        }
                    }
                }
                Box(
                    // Settings follows the list's last entry, shown or not, so Up from it goes there and not to the nearest mark.
                    Modifier.onPreviewKeyEvent {
                        if (it.type != KeyEventType.KeyDown ||
                            it.key != Key.DirectionUp ||
                            scrolled.isEmpty()
                        ) {
                            return@onPreviewKeyEvent false
                        }
                        lastEntry.requestFocus()
                    }
                ) { Column(verticalArrangement = Arrangement.spacedBy(RailGap)) { feet.forEach { Fixed(it) } } }
            }
        }
    }
}

private val RailGap = 4.dp
private val RailTopFade = 16.dp

/** The icon column's centre, where the mark for more entries below sits. */
private val RailMoreCentre = 22.dp

/**
 * The scroll value that shows [item] (content pixels) whole with [gap] around it, starting from [current] in a strip
 * [viewport] tall, with the strip's top on an item's top edge so no entry is ever cut in half at either end. Going up, the
 * entry before it shows too: it says there is more above, and takes the strip's top fade off the one in focus.
 */
internal fun railScrollTarget(item: IntRange, current: Int, viewport: Int, gap: Int, items: Collection<IntRange>): Int {
    val top = item.first
    val bottom = item.last + 1
    val tops = items.map { it.first }.sorted()
    return when {
        top - gap < current -> tops.lastOrNull { it < top } ?: 0
        bottom + gap > current + viewport -> {
            val least = bottom + gap - viewport
            // The first item top at or past the least scroll keeps the top edge whole; never past the item itself.
            (tops.firstOrNull { it >= least } ?: least).coerceAtMost(top).coerceAtLeast(0)
        }
        else -> current
    }
}

/**
 * Where a settled strip at [current] should rest so its top edge is an entry's top and [item] (the focused entry) is
 * whole: the scroll [railScrollTarget] asks for, then the nearest entry top below it when that still shows [item],
 * else the nearest above it.
 */
internal fun railSettleTarget(item: IntRange, current: Int, viewport: Int, gap: Int, items: Collection<IntRange>): Int {
    val wanted = railScrollTarget(item, current, viewport, gap, items)
    val tops = items.map { it.first }.sorted()
    if (wanted == 0 || wanted in tops) return wanted
    val below = tops.firstOrNull { it >= wanted }
    if (below != null && below <= item.first) return below
    return tops.lastOrNull { it <= wanted } ?: 0
}

/**
 * Extra space after the last entry so the strip's furthest scroll ([viewport] tall) lands on an entry's top edge rather
 * than wherever the content happens to end, which would leave the top entry cut in half under the account.
 */
internal fun railTailSpace(items: Collection<IntRange>, viewport: Int): Int {
    if (items.isEmpty() || viewport <= 0) return 0
    val end = items.maxOf { it.last + 1 }
    val need = end - viewport
    if (need <= 0) return 0
    val top = items.map { it.first }.filter { it >= need }.minOrNull() ?: return 0
    return top - need
}

/** Focus moves inside the rail scroll by whole entries ([railScrollTarget]) instead of the TV pivot's third-of-the-way. */
private class RailScrollSpec(private val scroll: ScrollState, private val placed: Map<String, IntRange>, private val gap: Int) :
    BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        // offset is the focused entry's top relative to the strip's visible top; content position = offset + scroll.
        val top = (offset + scroll.value).toInt()
        val item = placed.values.minByOrNull { kotlin.math.abs(it.first - top) } ?: (top until top + size.toInt())
        return (railScrollTarget(item, scroll.value, containerSize.toInt(), gap, placed.values) - scroll.value).toFloat()
    }
}

/** One end of the rail: a fresh press past it goes [to] the other end; a held key stops here. */
private fun Modifier.railEnd(here: FocusRequester, past: Key, to: FocusRequester): Modifier = focusRequester(here).onPreviewKeyEvent {
    if (it.type != KeyEventType.KeyDown || it.key != past) return@onPreviewKeyEvent false
    if (it.nativeKeyEvent.repeatCount == 0) to.requestFocus()
    true
}

/**
 * A 16 dp fade at the strip's top while entries sit above it, so they slide under the pinned account softly, and a small
 * down mark at its bottom while more entries wait below it.
 */
private fun Modifier.railTopFade(scroll: ScrollState): Modifier =
    // The fade needs an offscreen layer only while there is something to fade; a rail that fits draws straight.
    graphicsLayer { compositingStrategy = fadeLayer(scroll.value > 0) }.drawWithContent {
        drawContent()
        val fade = RailTopFade.toPx()
        if (scroll.value > 0) {
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), startY = 0f, endY = fade), blendMode = BlendMode.DstIn)
        }
        if (scroll.canScrollForward) {
            val (middle, foot, reach) = Triple(RailMoreCentre.toPx(), size.height - 3.dp.toPx(), 5.dp.toPx())
            listOf(-reach, reach).forEach { side ->
                drawLine(CatalogMuted, Offset(middle + side, foot - reach), Offset(middle, foot), 1.5.dp.toPx(), StrokeCap.Round)
            }
        }
    }

private val RailPanel = Color(0xFF080A10)
private val RailScrim = Color(0x8C000000)
private val RailEdgeWidth = 56.dp

@Composable
private fun RailItem(entry: RailEntry, labelAlpha: Float) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = entry.onClick,
        enabled = entry.enabled,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(22.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = Color(0xFFC3C9D8),
            focusedContainerColor = Color(0xFFF1F3F8),
            focusedContentColor = Color(0xFF10131C),
            pressedContainerColor = Color(0xFFDADFEA),
            pressedContentColor = Color(0xFF10131C),
            disabledContainerColor = Color.Transparent,
            disabledContentColor = Color(0x80C3C9D8)
        ),
        modifier = entry.modifier.fillMaxWidth().height(44.dp).onFocusChanged { focused = it.isFocused }.testTag(entry.tag)
            .semantics {
                contentDescription = entry.description
                if (entry.selected) selected = true
            }
    ) {
        Row(Modifier.fillMaxHeight().padding(horizontal = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                if (entry.avatar != null) {
                    Box(
                        Modifier.size(26.dp).background(if (focused) Color(0xFF3D4A80) else Color(0xFF5B6AA8), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(entry.avatar, color = Color.White, style = MaterialTheme.typography.labelMedium)
                    }
                } else if (entry.icon != null) {
                    Icon(
                        entry.icon,
                        contentDescription = null,
                        // The current place keeps the accent colour, so the closed rail still says where the viewer is.
                        tint = if (entry.selected && !focused) Color(0xFFB8C4FF) else androidx.tv.material3.LocalContentColor.current,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            Text(
                entry.label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f).alpha(labelAlpha)
            )
        }
    }
}

/** Left (Right in a right-to-left layout) on this card moves focus to [rail] instead of stopping at the shelf's start. */
internal fun Modifier.leadsToRail(rail: FocusRequester): Modifier = composed {
    val backward = if (LocalLayoutDirection.current == LayoutDirection.Rtl) Key.DirectionRight else Key.DirectionLeft
    onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown && it.key == backward) rail.requestFocus() else false
    }
}

internal fun fadeLayer(fading: Boolean): CompositingStrategy = if (fading) CompositingStrategy.Offscreen else CompositingStrategy.Auto
