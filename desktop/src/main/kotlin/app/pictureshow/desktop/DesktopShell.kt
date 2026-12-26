/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package app.pictureshow.desktop

import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.zIndex
import app.pictureshow.ui.LocalLook
import app.pictureshow.ui.Motion
import app.pictureshow.ui.WideLook
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.*
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Constraints
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.remark
import app.pictureshow.core.serverDisplayName
import app.pictureshow.core.tr
import app.pictureshow.libraryIconKind
import app.pictureshow.touchActionIcon
import app.pictureshow.tvIcon
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop

/** The first line of a page, level with the window's own buttons. */
internal val HEADER_HEIGHT = 56.dp
/** The side menu's icons, and the menu with its names while a mouse rests on it or the keys are in it. */
internal val MENU_WIDTH = 72.dp
private val MENU_OPEN_WIDTH = 248.dp

/** What the window keeps for its own buttons at the ends of a page's first line, and the way back from this page. */
internal data class WindowEdges(val start: Dp = 0.dp, val end: Dp = 0.dp, val back: (() -> Unit)? = null, val fullscreen: Boolean = false,
    /** What the window's own buttons take at the top right, on a page with [end] and over a film alike. */
    val buttons: Dp = 0.dp)

internal val WINDOW_BUTTONS = 148.dp
internal val LocalWindowEdges = staticCompositionLocalOf { WindowEdges() }

/** A page's first line: the way back, its name, then whatever belongs beside the name. */
@Composable
internal fun PageHeader(title: String, modifier: Modifier = Modifier, heading: Modifier = Modifier, content: @Composable FlowRowScope.() -> Unit = {}) {
    val edges = LocalWindowEdges.current
    val inset = LocalPageInset.current
    Row(
        modifier.fillMaxWidth().heightIn(min = HEADER_HEIGHT).padding(start = edges.start + if (edges.back != null) inset - 10.dp else inset, end = maxOf(edges.end, inset)),
        verticalAlignment = Alignment.Top
    ) {
        // Beside the name also where what follows it takes a second line.
        edges.back?.let { Box(Modifier.height(HEADER_HEIGHT), contentAlignment = Alignment.Center) { BackButton(it) }; Spacer(Modifier.width(6.dp)) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.heightIn(min = HEADER_HEIGHT).padding(end = 18.dp), contentAlignment = Alignment.CenterStart) {
                Text(title, heading.semantics { heading() }, style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            content()
        }
    }
}

@Composable
internal fun BackButton(onClick: () -> Unit, overArt: Boolean = false) {
    DesktopTooltip(tr("Back")) {
        IconButton(onClick, Modifier.controlFocus(CircleShape).size(40.dp).then(if (overArt) Modifier.background(LocalLook.current.overPicture, CircleShape) else Modifier).probe("back")) {
            Icon(touchActionIcon("back"), tr("Back"), Modifier.size(22.dp), tint = Ink)
        }
    }
}

/** Every page's second kind of button: a soft fill rather than an outline, as in the other apps. */
@Composable
internal fun QuietButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    /** Over a picture it brings its own dark ground. */
    overArt: Boolean = false, content: @Composable RowScope.() -> Unit) = Button(
    onClick, modifier, enabled, contentPadding = contentPadding, content = content,
    colors = if (overArt) app.pictureshow.ui.look.overPictureButtonColors() else app.pictureshow.ui.look.quietButtonColors()
)

private val LocalNarrowSidebar = staticCompositionLocalOf { false }
private val LocalSidebarChosen = staticCompositionLocalOf { {} }

/** The page's one white button. */
@Composable
internal fun MainButton(label: String, icon: ImageVector?, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, modifier.height(WideLook.buttonHeight).controlFocus(), enabled = enabled, contentPadding = PaddingValues(horizontal = WideLook.buttonPadding)) {
        icon?.let { Icon(it, null, Modifier.size(WideLook.buttonIcon)); Spacer(Modifier.width(WideLook.buttonIconGap)) }
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }

/**
 * The side bar (D-1, D-6, D-14): who is signed in, Home and Search, then the libraries in a list of their own that
 * scrolls, and the rest pinned under them, so every destination stays inside the window at 800×600 with Living-room size
 * and any number of libraries. Focus moving into a hidden item scrolls it into view. It takes the width of its icons, and
 * opens over the page with their names while a mouse rests on it or the keyboard is in it.
 */
@Composable
internal fun DesktopSidebar(
    account: Account,
    libraries: List<MediaItem>,
    root: String?,
    onHome: () -> Unit,
    onLibrary: (MediaItem) -> Unit,
    onSettings: () -> Unit,
    onAccounts: () -> Unit,
    onSignOut: () -> Unit,
    onSearch: () -> Unit = {},
    onRequests: (() -> Unit)? = null,
    onDownloads: () -> Unit = {},
    together: (@Composable () -> Unit)? = null,
    /** SHELL-01: null when the server has no name worth showing. */
    serverName: String? = serverDisplayName(account.server, listOf(account.server)),
    /** Room for the window's own buttons above the bar. */
    top: Dp = 0.dp,
    onShortcuts: (() -> Unit)? = null,
    onFullscreen: (() -> Unit)? = null,
    fullscreen: Boolean = false
) {
    val scale = LocalDensity.current.fontScale
    val shortWindow = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() < 700.dp * scale }
    val side = 12.dp
    var over by remember { mutableStateOf(false) }
    var within by remember { mutableStateOf(false) }
    // Where the mouse was when it chose a page: the menu gets out of that page's way until the mouse goes for something else in it.
    var mouse by remember { mutableFloatStateOf(0f) }
    var chosenAt by remember { mutableStateOf<Float?>(null) }
    val keys = within && DesktopInputMode.keyboard
    val wanted = keys || over && chosenAt == null
    var rested by remember { mutableStateOf(false) }
    // Passing by on the way to a card doesn't open it, and leaving it for a moment doesn't close it.
    LaunchedEffect(wanted, chosenAt) { delay(if (wanted) 220 else if (chosenAt != null) 0 else 120); rested = wanted }
    val open = rested || keys
    val away = with(LocalDensity.current) { 40.dp.toPx() }
    val moved: (Float) -> Unit = { y ->
        mouse = y
        if (DesktopInputMode.moved) { over = true; chosenAt?.let { if (kotlin.math.abs(it - y) > away) chosenAt = null } }
    }
    // Not shown: animation label.
    val width by androidx.compose.animation.core.animateDpAsState(if (open) maxOf(MENU_OPEN_WIDTH, 164.dp * scale) else MENU_WIDTH, moving(Motion.page), label = "Side menu")
    // Not shown: animation label.
    val ground by androidx.compose.animation.animateColorAsState(if (open) LocalLook.current.panel else LocalLook.current.panel.copy(alpha = 0f), moving(Motion.hover), label = "Side menu ground")
    Box(Modifier.width(MENU_WIDTH).fillMaxHeight().zIndex(2f)) {
    CompositionLocalProvider(LocalNarrowSidebar provides !open, LocalSidebarChosen provides { if (over) chosenAt = mouse }) {
        val secondary: @Composable () -> Unit = {
            SidebarItem(tr("Downloads"), root == DESKTOP_ROOT_DOWNLOADS, "nav:downloads", tvIcon("downloads"), onDownloads)
            onRequests?.let { SidebarItem(tr("Requests"), root == DESKTOP_ROOT_REQUESTS, "nav:requests", tvIcon("requests"), it) }
            together?.invoke()
        }
        Column(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).width(width).fillMaxHeight()
            .onPointerEvent(PointerEventType.Enter) { moved(it.changes.first().position.y) }.onPointerEvent(PointerEventType.Move) { moved(it.changes.first().position.y) }
            .onPointerEvent(PointerEventType.Exit) { over = false; chosenAt = null }.onFocusChanged { within = it.hasFocus }
            .drawBehind { drawRect(ground) }.padding(top = top + 14.dp, bottom = 12.dp).testTag("sidebar")) {
            DesktopAccountMenu(account, onSettings, onAccounts, onSignOut, Modifier.padding(horizontal = side), serverName, !open, onShortcuts, onFullscreen, fullscreen)
            Spacer(Modifier.height(10.dp))
            Column(Modifier.padding(horizontal = side), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                SidebarItem(tr("Home"), root == DESKTOP_ROOT_HOME, "nav:home", tvIcon("home"), onHome)
                SidebarItem(tr("Search"), root == DESKTOP_ROOT_SEARCH, "nav:search", tvIcon("search"), onSearch)
            }
            Spacer(Modifier.height(4.dp))
            val scroll = rememberScrollState()
            // The fade says there is more; the bar shows while the list moves, or while the pointer holds it.
            val bar = remember { MutableInteractionSource() }
            val held by bar.collectIsHoveredAsState()
            var moving by remember { mutableStateOf(false) }
            LaunchedEffect(scroll) { snapshotFlow { scroll.value }.drop(1).collectLatest { moving = true; delay(900); moving = false } }
            Box(Modifier.weight(1f).fillMaxWidth().testTag("sidebar-list")) {
                Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = side), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    libraries.forEach { library ->
                        SidebarItem(library.name, root == desktopLibraryRoot(library.id), "nav:library:${library.id}", tvIcon(libraryIconKind(library.collectionType, library.name))) { onLibrary(library) }
                    }
                    if (shortWindow) secondary()
                }
                val fade = if (open) LocalLook.current.panel else LocalLook.current.page
                if (scroll.canScrollForward) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(48.dp)
                    .background(Brush.verticalGradient(0f to fade.copy(alpha = 0f), .55f to fade, 1f to fade)).testTag("sidebar-more-below"))
                androidx.compose.animation.AnimatedVisibility(moving || held, Modifier.align(Alignment.CenterEnd).fillMaxHeight(), enter = fadeIn(moving(220)), exit = fadeOut(moving(220))) {
                    VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.fillMaxHeight().hoverable(bar).padding(vertical = 2.dp).testTag("sidebar-scrollbar"))
                }
            }
            Spacer(Modifier.height(4.dp))
            Column(Modifier.padding(horizontal = side).testTag("sidebar-footer"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (!shortWindow) secondary()
                SidebarItem(tr("Settings"), root == DESKTOP_ROOT_SETTINGS, "nav:settings", tvIcon("settings"), onSettings)
            }
        }
    }
    }
}

private val SidebarShape = RoundedCornerShape(12.dp)

/** A place to go: its icon and its name, or the icon alone with the name beside the pointer when the bar is narrow. */
@Composable
internal fun SidebarItem(label: String, selected: Boolean, tag: String, icon: ImageVector, onClick: () -> Unit) {
    if (selected) SideEffect { DesktopUiProbe.chosenNav = tag }
    val narrow = LocalNarrowSidebar.current
    val chosen by rememberUpdatedState(LocalSidebarChosen.current)
    var clipped by remember(label) { mutableStateOf(false) }
    val color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    // In a low window the page that is open may lie under the fade; it comes up clear of it, or of the top edge.
    val view = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    var size by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val clear = with(LocalDensity.current) { 52.dp.toPx() }
    LaunchedEffect(selected, size) { if (selected && size.height > 0) view.bringIntoView(androidx.compose.ui.geometry.Rect(0f, -clear, size.width.toFloat(), size.height + clear)) }
    DesktopTooltip(label, side = TipSide.Beside, delayMillis = 350, enabled = !narrow && clipped) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).bringIntoViewRequester(view).onSizeChanged { size = it }.controlFocus(SidebarShape, insetRing = true).probe(tag).clip(SidebarShape)
                .selectable(selected, role = Role.Tab, onClick = { chosen(); onClick() })
                .semantics(mergeDescendants = true) { if (narrow) contentDescription = label }
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Icon(icon, null, Modifier.size(24.dp), tint = if (selected) LocalLook.current.amber else MaterialTheme.colorScheme.onSurfaceVariant)
            if (!narrow) Text(label, Modifier.weight(1f), color = color, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, onTextLayout = { clipped = it.hasVisualOverflow })
        }
    }
}

/** Who is signed in, as one button; its menu holds Switch account, Settings and Sign out (D-6, CAT-01a). */
@Composable
internal fun DesktopAccountMenu(
    account: Account, onSettings: () -> Unit, onAccounts: () -> Unit, onSignOut: () -> Unit, modifier: Modifier = Modifier,
    serverName: String? = serverDisplayName(account.server, listOf(account.server)), compact: Boolean = false,
    onShortcuts: (() -> Unit)? = null, onFullscreen: (() -> Unit)? = null, fullscreen: Boolean = false
) {
    var open by remember { mutableStateOf(false) }
    val opener = remember { FocusRequester() }
    val initialFocus = remember { FocusRequester() }
    val spoken = if (serverName != null) tr("{user} on {server}", "user" to account.user.name, "server" to serverName) else account.user.name
    Box(modifier) {
        DesktopTooltip(spoken, side = TipSide.Beside, delayMillis = 350, enabled = false) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).focusRequester(opener).controlFocus(SidebarShape, enabled = !open, insetRing = true).probe("nav:account").clip(SidebarShape)
                    .clickable(role = Role.DropdownList) { open = true }
                    .semantics(mergeDescendants = true) { contentDescription = remark(spoken, tr("Account menu")) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(Modifier.clearAndSetSemantics {}) { AccountAvatar(account, 32.dp) }
                if (!compact) {
                    Column(Modifier.weight(1f)) {
                        Text(account.user.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        serverName?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    Icon(touchActionIcon("chevron-down"), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        DesktopDropdownMenu(open, { open = false }, opener, initialFocus, Modifier.widthIn(min = 212.dp)) {
            AccountMenuItem(tr("Switch user"), tvIcon("switch-server"), "switch", Modifier.focusRequester(initialFocus)) { open = false; onAccounts() }
            AccountMenuItem(tr("Settings"), tvIcon("settings"), "settings") { open = false; onSettings() }
            onFullscreen?.let { AccountMenuItem(if (fullscreen) tr("Leave full screen") else tr("Full screen"), if (fullscreen) DesktopGlyph.ExitFullscreen else DesktopGlyph.EnterFullscreen, "fullscreen") { open = false; it() } }
            onShortcuts?.let { AccountMenuItem(tr("Keyboard shortcuts"), DesktopGlyph.Keyboard, "shortcuts") { open = false; it() } }
            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = veil(.08f))
            AccountMenuItem(tr("Sign out"), null, "sign-out") { open = false; onSignOut() }
        }
    }
}

@Composable
private fun AccountMenuItem(label: String, icon: ImageVector?, tag: String, modifier: Modifier = Modifier, onClick: () -> Unit) = DropdownMenuItem(
    { Text(label, style = MaterialTheme.typography.bodyLarge) }, onClick, modifier.menuItemFocus().probe("account-menu:$tag"),
    leadingIcon = { if (icon != null) Icon(icon, null, Modifier.size(20.dp)) else Spacer(Modifier.size(20.dp)) }
)

/** For a centred text without a limit of lines: as many lines as it needs, all about as long, so that no single word is left for the last. */
internal fun Modifier.evenLines(): Modifier = layout { text, limits ->
    val most = limits.maxWidth
    var width = most
    if (limits.hasBoundedWidth && text.maxIntrinsicWidth(Constraints.Infinity) > most) {
        val height = text.minIntrinsicHeight(most)
        var tooNarrow = text.minIntrinsicWidth(height).coerceAtMost(most) - 1
        while (width - tooNarrow > 2) {
            val middle = (width + tooNarrow) / 2
            if (text.minIntrinsicHeight(middle) > height) tooNarrow = middle else width = middle
        }
    }
    val placed = text.measure(limits.copy(minWidth = limits.minWidth.coerceAtMost(width), maxWidth = width))
    layout(placed.width, placed.height) { placed.place(0, 0) }
}

/** A page with nothing on it yet: what belongs here in one line, and the way to get it here, in the middle of the space it will fill. */
@Composable
internal fun EmptyPage(icon: ImageVector, title: String, words: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.padding(bottom = 8.dp).size(WideLook.emptyIcon), tint = LocalLook.current.quiet)
        if (title.isNotBlank()) Text(title, Modifier.widthIn(max = 520.dp).evenLines(), style = MaterialTheme.typography.titleLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (words.isNotBlank()) Text(words, Modifier.widthIn(max = 420.dp).evenLines(), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        action?.let { Box(Modifier.padding(top = 16.dp)) { it() } }
    }
}
