/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(ExperimentalComposeUiApi::class)

package app.pictureshow.desktop

import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.LocalLook
import app.pictureshow.ui.Motion
import app.pictureshow.ui.WideLook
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

/** The space between a page's words and its sides; a small window gives some of it to the page. */
internal fun pageInset(width: Dp): Dp = (width * .035f).coerceIn(20.dp, WideLook.margin)
internal val LocalPageInset = staticCompositionLocalOf { WideLook.margin }

internal val ArtShape = RoundedCornerShape(WideLook.pictureRadius)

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
            DesktopResumeBar(item, Modifier.align(Alignment.BottomCenter))
            DesktopWatchedMark(item, Modifier.align(Alignment.TopEnd).padding(WideLook.badgeInset))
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
    onClick: () -> Unit, announcement: String, tag: String, shape: Shape, ratio: Float, modifier: Modifier = Modifier, enabled: Boolean = true,
    /** What appears on the picture while a mouse rests on it. */
    over: (@Composable BoxScope.() -> Unit)? = null,
    art: @Composable BoxScope.() -> Unit, words: @Composable ColumnScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val steps = remember { MouseSteps() }
    Column(
        modifier.mouseSteps(steps).testTag(tag).clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = announcement },
        verticalArrangement = Arrangement.spacedBy(WideLook.captionGap)
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(ratio).pictureRing(interaction, shape).clip(shape).background(LocalLook.current.panel)) {
            art()
            if (hovered) {
                val seen by animateFloatAsState(if (steps.moving) 1f else 0f, tween(Motion.hover))
                Box(Modifier.matchParentSize().graphicsLayer { alpha = seen }.background(LocalLook.current.mouseDim))
                if (over != null && steps.moving) Box(Modifier.matchParentSize().graphicsLayer { alpha = seen }) { over() }
            }
        }
        Column(Modifier.fillMaxWidth().clearAndSetSemantics {}, content = words)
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

/** The keyboard's ring, standing clear of the picture so it reads on any artwork. */
@Composable
internal fun Modifier.pictureRing(interaction: MutableInteractionSource, shape: Shape): Modifier {
    val focused by interaction.collectIsFocusedAsState()
    val shown = focused && DesktopInputMode.keyboard && !LocalModalOpen.current
    return if (shown) keyboardRing(shape, LocalLook.current.keyboardRing) else this
}

/** Two dp of ring, two dp outside what it goes round. */
internal fun Modifier.keyboardRing(shape: Shape, color: Color, gap: Dp = 2.dp): Modifier = drawWithContent {
    drawContent()
    val out = -(gap + 1.dp).toPx()
    inset(out, out, out, out) { drawOutline(shape.createOutline(size, layoutDirection, this), color, style = Stroke(2.dp.toPx())) }
}

/** How far the viewer is, over a shade at the picture's foot; nothing once it is watched (CAT-02). */
@Composable
internal fun DesktopResumeBar(item: MediaItem, modifier: Modifier = Modifier) {
    val fraction = progress(item).coerceIn(0f, 1f)
    if (fraction <= 0f || item.isWatched || item.isEmptyContainer) return
    DesktopProgressLine(fraction, modifier)
}

/** How far along something is, on a shade at the foot of its picture. */
@Composable
internal fun DesktopProgressLine(fraction: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(WideLook.progressShadeHeight).background(FootShade).testTag("catalog:resume"), contentAlignment = Alignment.BottomCenter) {
        Box(Modifier.padding(WideLook.progressInset).fillMaxWidth().height(WideLook.progressHeight).clip(CircleShape).background(DarkLook.track)) {
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().clip(CircleShape).background(DarkLook.amber))
        }
    }
}

/** Dark in both themes: it lies on a picture, not on the page. */
private val FootShade = Brush.verticalGradient(0f to DarkLook.page.copy(alpha = 0f), .6f to DarkLook.page.copy(alpha = .8f), 1f to DarkLook.page.copy(alpha = .8f))

/** An amber tick in the corner of what has been watched, or how many episodes are left (SET-28). */
@Composable
internal fun DesktopWatchedMark(item: MediaItem, modifier: Modifier = Modifier) {
    if (!LocalDesktopLook.current.ticks) return
    when (val badge = cardBadge(item)) {
        CardBadge.Watched -> Box(modifier.size(WideLook.badge).drawBehind { drawCircle(DarkLook.badge, size.minDimension / 2 + WideLook.badgeRing.toPx()) }.background(DarkLook.amber, CircleShape).testTag("catalog:watched"), contentAlignment = Alignment.Center) {
            Icon(touchActionIcon("check"), null, Modifier.size(WideLook.badgeTick), tint = DarkLook.onAmber)
        }
        is CardBadge.Counted -> Box(modifier.heightIn(min = WideLook.badge).widthIn(min = WideLook.badge).background(DarkLook.badge, CircleShape).padding(horizontal = WideLook.badgeCountPadding).testTag("catalog:left"), contentAlignment = Alignment.Center) {
            Text(badge.label, style = MaterialTheme.typography.labelMedium, color = DarkLook.text, maxLines = 1)
        }
        null -> Unit
    }
}

/**
 * A row of cards from edge to edge of the page. A mouse without a sideways wheel gets an arrow at either end while it is
 * over the row; the keys and a trackpad walk it as before.
 */
@Composable
internal fun DesktopLane(modifier: Modifier = Modifier, state: LazyListState = rememberLazyListState(), gap: Dp = WideLook.cardGap, inset: Dp = LocalPageInset.current, content: LazyListScope.() -> Unit) {
    var over by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Box(Modifier.onPointerEvent(PointerEventType.Enter) { over = true }.onPointerEvent(PointerEventType.Exit) { over = false }) {
        LazyRow(modifier.fillMaxWidth(), state = state, contentPadding = PaddingValues(horizontal = inset, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(gap), content = content)
        val still = LocalLessMotion.current
        fun turn(by: Int) { scope.launch { val far = by * state.layoutInfo.viewportSize.width * .8f; if (still) state.scrollBy(far) else state.animateScrollBy(far) } }
        if (over && state.canScrollBackward) LaneArrow(tr("Back along this row"), true, Modifier.align(Alignment.CenterStart).padding(start = 10.dp)) { turn(-1) }
        if (over && state.canScrollForward) LaneArrow(tr("Along this row"), false, Modifier.align(Alignment.CenterEnd).padding(end = 10.dp)) { turn(1) }
    }
}

@Composable
private fun LaneArrow(label: String, back: Boolean, modifier: Modifier, onClick: () -> Unit) =
    Surface(onClick, modifier.pressed().offset(y = (-18).dp).focusProperties { canFocus = false }.size(44.dp), shape = CircleShape, color = LocalLook.current.raised, shadowElevation = 6.dp) {
        Box(contentAlignment = Alignment.Center) { Icon(touchActionIcon("chevron-right"), label, Modifier.size(24.dp).rotate(if (back) 180f else 0f), tint = Ink) }
    }
