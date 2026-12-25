/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(ExperimentalComposeUiApi::class)

package app.pictureshow.desktop

import androidx.compose.foundation.LocalIndication
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.Motion
import app.pictureshow.ui.WideLook
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import app.pictureshow.core.*
import app.pictureshow.touchActionIcon
import app.pictureshow.tvIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val CARD_MENU_TYPES = setOf("Movie", "Episode", "Video", "Series", "Season")
private val CARD_PLAY_TYPES = CARD_MENU_TYPES - "Season"

/** A card's menu, asked for at [at] (window pixels): the pointer, the card's own button, or its middle from the keyboard. */
internal class DesktopCardMenuRequest(val item: MediaItem, val inWatching: Boolean, val at: Offset, val opener: FocusRequester, val extra: CardMenuExtra? = null)

/** One more line, for the place a card stands in: "Remove from playlist". */
internal class CardMenuExtra(val title: String, val act: () -> Unit)
internal val LocalCardExtra = compositionLocalOf<CardMenuExtra?> { null }

/** Where cards ask for their menu, and for Play. Null where nobody is signed in or a card stands alone. */
internal class DesktopCardMenus(val play: (MediaItem) -> Unit) {
    var open by mutableStateOf<DesktopCardMenuRequest?>(null)
}

internal val LocalCardMenus = staticCompositionLocalOf<DesktopCardMenus?> { null }

internal fun hasCardMenu(item: MediaItem) = item.type in CARD_MENU_TYPES && item.extraType == null
internal fun MediaItem.playsFromCard() = type in CARD_PLAY_TYPES && !isMissing && !isEmptyContainer

/** CAT-40: right click, the Menu key and Shift+F10 open the card's menu. */
internal fun Modifier.cardMenu(item: MediaItem, inWatching: Boolean, opener: FocusRequester): Modifier = composed {
    val menus = LocalCardMenus.current?.takeIf { hasCardMenu(item) } ?: return@composed Modifier
    val extra = LocalCardExtra.current
    var place by remember { mutableStateOf<LayoutCoordinates?>(null) }
    focusRequester(opener).onGloballyPositioned { place = it }
        .onPointerEvent(PointerEventType.Press) { e ->
            if (e.button != PointerButton.Secondary) return@onPointerEvent
            val at = place?.takeIf { it.isAttached }?.positionInWindow() ?: return@onPointerEvent
            e.changes.forEach { it.consume() }
            menus.open = DesktopCardMenuRequest(item, inWatching, at + e.changes.first().position, opener, extra)
        }
        .onKeyEvent { e ->
            val code = (e.nativeKeyEvent as? java.awt.event.KeyEvent)?.keyCode ?: (e.key.nativeKeyCode)
            val asked = code == java.awt.event.KeyEvent.VK_CONTEXT_MENU || code == java.awt.event.KeyEvent.VK_F10 && e.isShiftPressed
            if (!asked || e.type != KeyEventType.KeyDown) return@onKeyEvent false
            place?.takeIf { it.isAttached }?.boundsInWindow()?.let { menus.open = DesktopCardMenuRequest(item, inWatching, it.center, opener, extra) }
            true
        }
}

/** What a mouse finds on a card it rests on: Play in the middle and the menu in the corner. The keyboard has Enter and the Menu key. */
@Composable
internal fun BoxScope.CardHoverActions(item: MediaItem, inWatching: Boolean, opener: FocusRequester) {
    val menus = LocalCardMenus.current?.takeIf { hasCardMenu(item) } ?: return
    BoxWithConstraints(Modifier.matchParentSize()) {
        if (item.playsFromCard()) HoverButton(if (item.isResumable) tr("Resume") else tr("Play"), touchActionIcon("play"), if (maxWidth < 130.dp) WideLook.mousePlaySmall else WideLook.mousePlay, WideLook.mousePlayIcon,
            DarkLook.main, DarkLook.onMain, Modifier.align(Alignment.Center)) { menus.play(item) }
        var at by remember { mutableStateOf(Rect.Zero) }
        val started = progress(item) > 0f && !item.isWatched
        HoverButton(tr("More for {name}", "name" to episodeTitle(item)), DesktopGlyph.More, WideLook.mouseMore, WideLook.mouseMoreIcon, DarkLook.mouseMore, DarkLook.text,
            Modifier.align(Alignment.BottomEnd).padding(end = WideLook.mouseMoreInset, bottom = if (started) 16.dp else WideLook.mouseMoreInset).onGloballyPositioned { at = it.boundsInWindow() }) {
            menus.open = DesktopCardMenuRequest(item, inWatching, at.bottomLeft, opener)
        }
    }
}

@Composable
internal fun HoverButton(label: String, icon: ImageVector, size: Dp, glyph: Dp, ground: Color, mark: Color, modifier: Modifier, onClick: () -> Unit) {
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val over by interaction.collectIsHoveredAsState()
    val grown by androidx.compose.animation.core.animateFloatAsState(if (over) 1f + Motion.hoverFill else 1f, moving(Motion.hover))
    Box(modifier.size(size).graphicsLayer { scaleX = grown; scaleY = grown }.focusProperties { canFocus = false }.clip(CircleShape).background(ground).clickable(interaction, LocalIndication.current, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(glyph), tint = mark)
    }
}

/** At the point it was asked for, turned back from any side of the window it would cross. */
internal class AtPoint(private val at: IntOffset, private val edge: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        fun side(point: Int, room: Int, own: Int) = (if (point + own + edge <= room) point else point - own).coerceIn(edge, (room - own - edge).coerceAtLeast(edge))
        return IntOffset(side(at.x, windowSize.width, popupContentSize.width), side(at.y, windowSize.height, popupContentSize.height))
    }
}

/** The one open card menu, over the whole window. Each change can be undone where it was made, and the page hears of them once the menu is gone. */
@Composable
internal fun DesktopCardMenuHost(menus: DesktopCardMenus, account: Account?, c: DesktopController) {
    val asked = menus.open
    LaunchedEffect(account?.key) { menus.open = null }
    if (asked == null || account == null) return
    key(asked) {
        val focus = LocalFocusManager.current
        val first = remember { FocusRequester() }
        var item by remember { mutableStateOf(asked.item) }
        var takenOut by remember { mutableStateOf(false) }
        var changed by remember { mutableStateOf(false) }
        var moved by remember { mutableStateOf(false) }
        var note by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        var gone by remember { mutableStateOf(false) }
        /** The page hears of the changes once, and only while this viewer is still the one watching. */
        fun tell() {
            val watching = moved; val any = changed
            moved = false; changed = false
            if (c.state.value.account?.key == account.key) if (watching) c.watchingChanged(item, takenOut) else if (any) c.cardChanged(item)
        }
        fun close() { menus.open = null; gone = true; tell() }
        // Another card's menu, or another page, ends this one too.
        DisposableEffect(Unit) { onDispose { gone = true; tell() } }
        /** One change at a time: a second click while the server answers would undo the first. */
        fun <T> ask(send: suspend () -> ClientResult<T>, done: (T) -> Unit) {
            if (busy) return
            busy = true
            // Not the menu's own scope: closing it a moment later must not leave a change half made.
            c.scope.launch {
                val answer = send()
                withContext(Dispatchers.Main) {
                    when (answer) {
                        is ClientResult.Failure -> note = answer.error.message
                        is ClientResult.Success -> done(answer.value)
                    }
                    busy = false
                    if (gone) tell()
                }
            }
        }
        val keys = DesktopMenuRegistration(true, asked.opener, ::close)
        val edge = with(LocalDensity.current) { 8.dp.roundToPx() }
        Popup(popupPositionProvider = remember { AtPoint(IntOffset(asked.at.x.toInt(), asked.at.y.toInt()), edge) }, onDismissRequest = ::close, properties = PopupProperties(focusable = true)) {
            LaunchedEffect(Unit) { withFrameNanos { }; runCatching { first.requestFocus() } }
            CompositionLocalProvider(LocalModalOpen provides false) {
                Surface(shape = RoundedCornerShape(16.dp), color = SheetColor.copy(alpha = .98f), contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 12.dp, border = BorderStroke(1.dp, veil(.08f)),
                    modifier = Modifier.width(320.dp).onPreviewKeyEvent(keys).onKeyEvent { e ->
                        val way = when (e.key) { Key.DirectionDown -> FocusDirection.Down; Key.DirectionUp -> FocusDirection.Up; else -> return@onKeyEvent false }
                        if (e.type == KeyEventType.KeyDown) focus.moveFocus(way)
                        true
                    }.probe("card-menu")) {
                    Column(Modifier.padding(8.dp)) {
                        Text(episodeTitle(item), Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val plays = item.playsFromCard()
                        if (plays) MenuLine(if (item.isResumable) tr("Resume") else tr("Play"), "play", touchActionIcon("play"), Modifier.focusRequester(first)) { close(); menus.play(item) }
                        MenuLine(tr("Open"), "open", playIcon(item), if (plays) Modifier else Modifier.focusRequester(first)) { close(); c.open(item) }
                        if (!item.isMissing && !item.isEmptyContainer) MenuLine(if (item.isWatched) tr("Mark unwatched") else tr("Mark watched"), "watched", touchActionIcon("check")) {
                            if (item.type == "Series") { close(); c.askAboutShow(item) { c.refreshHome() } }
                            else ask({ c.client.played(account, item.id, !item.isWatched, watchedNow()) }) { c.forgetPlace(account, item.id); item = item.copy(userData = it); changed = true; note = null }
                        }
                        MenuLine(if (item.userData.isFavorite) tr("Remove from favorites") else tr("Add to favorites"), "favorite", touchActionIcon(if (item.userData.isFavorite) "heart" else "heart-outline")) {
                            ask({ c.client.favorite(account, item.id, !item.userData.isFavorite) }) { item = item.copy(userData = it); changed = true; note = null }
                        }
                        if (asked.inWatching) MenuLine(if (takenOut) PUT_BACK_IN_WATCHING else REMOVE_FROM_WATCHING, "watching", if (takenOut) DesktopGlyph.Plus else touchActionIcon("close")) {
                            ask({ if (takenOut) c.watching.putBack(account, item) else c.watching.takeOut(account, item) }) {
                                item = it; takenOut = !takenOut; moved = true; note = if (takenOut) removedNote(it) else null
                            }
                        }
                        asked.extra?.let { extra -> MenuLine(extra.title, "extra", touchActionIcon("close")) { close(); extra.act() } }
                        note?.let { SheetNote(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                    }
                }
            }
        }
    }
}

private fun playIcon(item: MediaItem): ImageVector = if (item.type == "Movie" || item.type == "Video") tvIcon("movies") else tvIcon("shows")

@Composable
private fun MenuLine(title: String, tag: String, icon: ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) = Row(
    modifier.fillMaxWidth().controlFocus(RoundedCornerShape(10.dp), allowInModal = true, insetRing = true).probe("card-menu:$tag").clip(RoundedCornerShape(10.dp))
        .clickable(role = Role.Button, onClick = onClick).heightIn(min = 40.dp).padding(horizontal = 12.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
) {
    Icon(icon, null, Modifier.size(20.dp))
    Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp))
}
