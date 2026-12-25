/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(ExperimentalComposeUiApi::class)

package app.pictureshow.desktop

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pictureshow.core.*
import app.pictureshow.touchActionIcon
import app.pictureshow.ui.CatalogArtwork
import app.pictureshow.ui.catalogCardIsPoster
import kotlinx.coroutines.launch

/** The space between a page's words and its sides: a fortieth of its width, as on the web. */
internal fun pageInset(width: Dp): Dp = (width * .025f).coerceIn(20.dp, 48.dp)
internal val LocalPageInset = staticCompositionLocalOf { 28.dp }

/** Posters and stills grow with the window, so a big screen shows bigger pictures and not only more of them. */
internal fun posterWidth(page: Dp): Dp = (page * .135f).coerceIn(136.dp, 208.dp)
internal fun stillWidth(page: Dp): Dp = (page * .205f).coerceIn(208.dp, 340.dp)

private val ArtShape = RoundedCornerShape(8.dp)

/** Art with its name and one line under it, standing on the page itself: the card every shelf and grid uses. */
@Composable
internal fun DesktopCard(
    item: MediaItem,
    account: Account,
    wide: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    announcement: String,
    tag: String = "card:${item.id}",
    /** Replaces the default line under the title, e.g. Home's "Next · S1 E2 · Show · Library" (HOME-12, HOME-13). */
    subtitle: String? = null,
    title: String = episodeTitle(item),
    /** A person: a round face with the words centred under it. */
    round: Boolean = item.type == "Person",
    /** Art from outside the server (a requested title's poster), loaded without any server credentials. */
    artworkUrl: String? = null,
    showState: Boolean = true,
    /** The card stands in Continue watching, the one place it can be taken out of (HOME-32). */
    inWatching: Boolean = false,
    artwork: (@Composable (Modifier) -> Unit)? = null
) {
    val poster = catalogCardIsPoster(item, wide)
    val opener = remember { FocusRequester() }
    val shape: Shape = if (round) CircleShape else ArtShape
    DesktopTile(onClick, announcement, tag, shape, if (round || item.type == "MusicAlbum" || item.type == "Audio") 1f else if (poster) 2f / 3f else 16f / 9f, modifier.cardMenu(item, inWatching, opener), over = { CardHoverActions(item, inWatching, opener) }, art = {
        if (artwork == null) CatalogArtwork(item, account, wide, Modifier.fillMaxSize(), artworkUrl = artworkUrl) else artwork(Modifier.fillMaxSize())
        if (showState) {
            DesktopWatchedMark(item, Modifier.align(Alignment.TopEnd).padding(6.dp))
            DesktopResumeBar(item, Modifier.align(Alignment.BottomCenter).padding(6.dp))
        }
    }) {
        val align = if (round) TextAlign.Center else TextAlign.Start
        Text(title, Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = align)
        val line = subtitle ?: when (item.type) { "Episode" -> cardCaption(item).orEmpty(); "BoxSet", "Playlist" -> ""; else -> item.productionYear?.toString().orEmpty() }
        Text(line, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = align)
    }
}

/** A picture you can click, with words under it. The ring goes round the picture, and only for people on the keyboard. */
@Composable
internal fun DesktopTile(
    onClick: () -> Unit, announcement: String, tag: String, shape: Shape, ratio: Float, modifier: Modifier = Modifier,
    /** What appears on the picture while a mouse rests on it. */
    over: (@Composable BoxScope.() -> Unit)? = null,
    art: @Composable BoxScope.() -> Unit, words: @Composable ColumnScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val steps = remember { MouseSteps() }
    Column(
        modifier.mouseSteps(steps).testTag(tag).clickable(interaction, indication = null, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = announcement },
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(ratio).pictureRing(interaction, shape).clip(shape)) {
            art()
            if (hovered) {
                Box(Modifier.matchParentSize().background(Color.White.copy(alpha = .10f)))
                if (over != null) {
                    val seen by animateFloatAsState(if (steps.moving) 1f else 0f, tween(120))
                    if (steps.moving) Box(Modifier.matchParentSize().graphicsLayer { alpha = seen }) { over() }
                }
            }
        }
        Column(Modifier.fillMaxWidth().clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(2.dp), content = words)
    }
}

/**
 * Whether the mouse is moving about on a card, and didn't just come to stand on it: a page that opens or scrolls under a
 * still mouse, or one quick move and click, reaches the card itself and not a button that has only just appeared there.
 */
@Stable
internal class MouseSteps {
    private var count by mutableIntStateOf(0)
    private var last: Offset? = null
    val moving get() = count >= 2
    /** [at] is a place in the window, so a list that scrolls by isn't a movement. */
    fun seen(at: Offset) { if (at != last) { last = at; count++ } }
    fun left() { last = null; count = 0 }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
internal fun Modifier.mouseSteps(steps: MouseSteps): Modifier = composed {
    var place by remember { mutableStateOf<LayoutCoordinates?>(null) }
    fun note(e: PointerEvent) { place?.takeIf { it.isAttached }?.let { steps.seen(it.localToWindow(e.changes.first().position)) } }
    onGloballyPositioned { place = it }
        .onPointerEvent(PointerEventType.Enter, PointerEventPass.Initial) { note(it) }
        .onPointerEvent(PointerEventType.Move, PointerEventPass.Initial) { note(it) }
        .onPointerEvent(PointerEventType.Exit) { steps.left() }
}

/** The keyboard's ring, three dp clear of the picture so it reads on any artwork. */
@Composable
internal fun Modifier.pictureRing(interaction: MutableInteractionSource, shape: Shape): Modifier {
    val focused by interaction.collectIsFocusedAsState()
    val shown = focused && DesktopInputMode.keyboard && !LocalModalOpen.current
    return border(if (shown) 3.dp else 0.dp, if (shown) MaterialTheme.colorScheme.primary else Color.Transparent, shape).padding(if (shown) 5.dp else 0.dp)
}

/** How far the viewer is, drawn inside the picture's foot; nothing once it is watched (CAT-02). */
@Composable
internal fun DesktopResumeBar(item: MediaItem, modifier: Modifier = Modifier) {
    val fraction = progress(item).coerceIn(0f, 1f)
    if (fraction <= 0f || item.isWatched || item.isEmptyContainer) return
    Box(modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(markGround(.6f)).testTag("catalog:resume")) {
        Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().clip(CircleShape).background(MaterialTheme.colorScheme.primary))
    }
}

/** A tick in the corner of what has been watched, or how many episodes are left (SET-28). */
@Composable
internal fun DesktopWatchedMark(item: MediaItem, modifier: Modifier = Modifier) {
    if (!LocalDesktopLook.current.ticks) return
    when (val badge = cardBadge(item)) {
        CardBadge.Watched -> Box(modifier.size(24.dp).background(markGround(.72f), CircleShape).testTag("catalog:watched"), contentAlignment = Alignment.Center) {
            Icon(touchActionIcon("check"), null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        }
        is CardBadge.Counted -> Box(modifier.heightIn(min = 24.dp).widthIn(min = 24.dp).background(markGround(.72f), CircleShape).padding(horizontal = 7.dp).testTag("catalog:left"), contentAlignment = Alignment.Center) {
            Text(badge.label, style = MaterialTheme.typography.labelMedium, color = Ink, maxLines = 1)
        }
        null -> Unit
    }
}

/**
 * A row of cards from edge to edge of the page. A mouse without a sideways wheel gets an arrow at either end while it is
 * over the row; the keys and a trackpad walk it as before.
 */
@Composable
internal fun DesktopLane(modifier: Modifier = Modifier, state: LazyListState = rememberLazyListState(), gap: Dp = 16.dp, inset: Dp = LocalPageInset.current, content: LazyListScope.() -> Unit) {
    var over by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Box(Modifier.onPointerEvent(PointerEventType.Enter) { over = true }.onPointerEvent(PointerEventType.Exit) { over = false }) {
        LazyRow(modifier.fillMaxWidth(), state = state, contentPadding = PaddingValues(horizontal = inset, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(gap), content = content)
        val still = LocalLessMotion.current
        fun turn(by: Int) { scope.launch { val far = by * state.layoutInfo.viewportSize.width * .8f; if (still) state.scrollBy(far) else state.animateScrollBy(far) } }
        if (over && state.canScrollBackward) LaneArrow("Back along this row", true, Modifier.align(Alignment.CenterStart).padding(start = 10.dp)) { turn(-1) }
        if (over && state.canScrollForward) LaneArrow("Along this row", false, Modifier.align(Alignment.CenterEnd).padding(end = 10.dp)) { turn(1) }
    }
}

@Composable
private fun LaneArrow(label: String, back: Boolean, modifier: Modifier, onClick: () -> Unit) =
    Surface(onClick, modifier.offset(y = (-18).dp).focusProperties { canFocus = false }.size(44.dp), shape = CircleShape, color = SheetColor.copy(alpha = .9f), shadowElevation = 6.dp) {
        Box(contentAlignment = Alignment.Center) { Icon(touchActionIcon("chevron-right"), label, Modifier.size(24.dp).rotate(if (back) 180f else 0f), tint = Ink) }
    }
