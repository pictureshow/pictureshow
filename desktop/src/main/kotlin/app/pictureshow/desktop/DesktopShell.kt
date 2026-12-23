/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.pictureshow.desktop

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.*
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.layout.onSizeChanged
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
import app.pictureshow.core.serverDisplayName
import app.pictureshow.libraryIconKind
import app.pictureshow.touchActionIcon
import app.pictureshow.tvIcon
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop

/** The first line of a page, level with the window's own buttons. */
internal val HEADER_HEIGHT = 56.dp
internal const val SIDEBAR_WIDTH_DP = 216
internal const val SIDEBAR_NARROW_DP = 72
/** Under this the side bar keeps only its icons, so the page has the room. */
internal val SIDEBAR_NARROW_BELOW = 1060.dp
private val RailColor: Color @Composable @androidx.compose.runtime.ReadOnlyComposable get() = if (LocalDesktopLight.current) Color(0xFFECEAF3) else Color(0xFF0B0D13)

/** What the window keeps for its own buttons at the ends of a page's first line, and the way back from this page. */
internal data class WindowEdges(val start: Dp = 0.dp, val end: Dp = 0.dp, val back: (() -> Unit)? = null, val fullscreen: Boolean = false)
internal val LocalWindowEdges = staticCompositionLocalOf { WindowEdges() }

/** A page's first line: the way back, its name, then whatever belongs beside the name. */
@Composable
internal fun PageHeader(title: String, modifier: Modifier = Modifier, heading: Modifier = Modifier, content: @Composable FlowRowScope.() -> Unit = {}) {
    val edges = LocalWindowEdges.current
    val inset = LocalPageInset.current
    Row(
        modifier.fillMaxWidth().heightIn(min = HEADER_HEIGHT).padding(start = edges.start + if (edges.back != null) inset - 10.dp else inset, end = maxOf(edges.end, inset)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        edges.back?.let { BackButton(it); Spacer(Modifier.width(6.dp)) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(title, heading.padding(end = 18.dp).semantics { heading() }, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            content()
        }
    }
}

@Composable
internal fun BackButton(onClick: () -> Unit, overArt: Boolean = false) {
    DesktopTooltip("Back") {
        IconButton(onClick, Modifier.controlFocus(CircleShape).size(40.dp).then(if (overArt) Modifier.background(LetterShade.copy(alpha = if (LocalDesktopLight.current) .7f else .38f), CircleShape) else Modifier).probe("back")) {
            Icon(touchActionIcon("back"), "Back", Modifier.size(22.dp), tint = Ink)
        }
    }
}

/** Every page's second kind of button: a soft fill rather than an outline, as in the other apps. */
@Composable
internal fun QuietButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    /** Over a picture it brings its own dark ground and a thin edge. */
    overArt: Boolean = false, content: @Composable RowScope.() -> Unit) = Button(
    onClick, modifier, enabled, contentPadding = contentPadding, content = content,
    border = if (overArt) androidx.compose.foundation.BorderStroke(1.dp, veil(.26f)) else null,
    colors = if (overArt) ButtonDefaults.buttonColors(containerColor = OverArtGround, contentColor = Ink)
        else ButtonDefaults.buttonColors(containerColor = veil(.09f), contentColor = MaterialTheme.colorScheme.onSurface)
)

private val LocalNarrowSidebar = staticCompositionLocalOf { false }

/**
 * The side bar (D-1, D-6, D-14): who is signed in, Home and Search, then the libraries in a list of their own that
 * scrolls, and the rest pinned under them, so every destination stays inside the window at 800×600 with Living-room size
 * and any number of libraries. Focus moving into a hidden item scrolls it into view. [compact] keeps the icons only.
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
    compact: Boolean = false,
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
    val width = if (compact) SIDEBAR_NARROW_DP.dp else maxOf(SIDEBAR_WIDTH_DP.dp, 148.dp * scale)
    val side = if (compact) 12.dp else 10.dp
    CompositionLocalProvider(LocalNarrowSidebar provides compact) {
        val secondary: @Composable () -> Unit = {
            SidebarItem("Downloads", root == DESKTOP_ROOT_DOWNLOADS, "nav:downloads", tvIcon("downloads"), onDownloads)
            onRequests?.let { SidebarItem("Requests", root == DESKTOP_ROOT_REQUESTS, "nav:requests", tvIcon("requests"), it) }
            together?.invoke()
        }
        Column(Modifier.width(width).fillMaxHeight().background(RailColor).padding(top = top + 10.dp, bottom = 10.dp).testTag("sidebar")) {
            DesktopAccountMenu(account, onSettings, onAccounts, onSignOut, Modifier.padding(horizontal = side), serverName, compact, onShortcuts, onFullscreen, fullscreen)
            Spacer(Modifier.height(10.dp))
            Column(Modifier.padding(horizontal = side), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                SidebarItem("Home", root == DESKTOP_ROOT_HOME, "nav:home", tvIcon("home"), onHome)
                SidebarItem("Search", root == DESKTOP_ROOT_SEARCH, "nav:search", tvIcon("search"), onSearch)
            }
            SidebarGap()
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
                    if (shortWindow) { SidebarGap(); secondary() }
                }
                if (scroll.canScrollForward) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(48.dp)
                    .background(Brush.verticalGradient(listOf(RailColor.copy(alpha = 0f), RailColor))).testTag("sidebar-more-below"))
                androidx.compose.animation.AnimatedVisibility(moving || held, Modifier.align(Alignment.CenterEnd).fillMaxHeight(), enter = fadeIn(moving(220)), exit = fadeOut(moving(220))) {
                    VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.fillMaxHeight().hoverable(bar).padding(vertical = 2.dp).testTag("sidebar-scrollbar"))
                }
            }
            SidebarGap()
            Column(Modifier.padding(horizontal = side).testTag("sidebar-footer"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (!shortWindow) secondary()
                SidebarItem("Settings", root == DESKTOP_ROOT_SETTINGS, "nav:settings", tvIcon("settings"), onSettings)
            }
        }
    }
}

@Composable
private fun SidebarGap() = HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = veil(.07f))

private val SidebarShape = RoundedCornerShape(12.dp)

/** A place to go: its icon and its name, or the icon alone with the name beside the pointer when the bar is narrow. */
@Composable
internal fun SidebarItem(label: String, selected: Boolean, tag: String, icon: ImageVector, onClick: () -> Unit) {
    val narrow = LocalNarrowSidebar.current
    var clipped by remember(label) { mutableStateOf(false) }
    val color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    // In a low window the page that is open may lie under the fade; it comes up clear of it, or of the top edge.
    val view = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    var size by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val clear = with(LocalDensity.current) { 52.dp.toPx() }
    LaunchedEffect(selected, size) { if (selected && size.height > 0) view.bringIntoView(androidx.compose.ui.geometry.Rect(0f, -clear, size.width.toFloat(), size.height + clear)) }
    // Beside the bar rather than over the item under it.
    DesktopTooltip(label, side = TipSide.Beside, delayMillis = 350, enabled = narrow || clipped) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).bringIntoViewRequester(view).onSizeChanged { size = it }.controlFocus(SidebarShape, insetRing = true).probe(tag).clip(SidebarShape)
                .background(if (selected) veil(.11f) else Color.Transparent)
                .selectable(selected, role = Role.Tab, onClick = onClick)
                .semantics(mergeDescendants = true) { if (narrow) contentDescription = label }
                .padding(horizontal = if (narrow) 0.dp else 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (narrow) Arrangement.Center else Arrangement.spacedBy(14.dp)
        ) {
            Icon(icon, null, Modifier.size(22.dp), tint = if (selected) MaterialTheme.colorScheme.primary else color)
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
    val spoken = listOfNotNull(account.user.name, serverName).joinToString(" on ")
    Box(modifier) {
        DesktopTooltip(spoken, side = TipSide.Beside, delayMillis = 350, enabled = compact) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).focusRequester(opener).controlFocus(SidebarShape, enabled = !open, insetRing = true).probe("nav:account").clip(SidebarShape)
                    .clickable(role = Role.DropdownList) { open = true }
                    .semantics(mergeDescendants = true) { contentDescription = "$spoken. Account menu" }
                    .padding(horizontal = if (compact) 0.dp else 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (compact) Arrangement.Center else Arrangement.spacedBy(10.dp)
            ) {
                Box(Modifier.clearAndSetSemantics {}) { AccountAvatar(account, 34.dp) }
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
            AccountMenuItem("Switch account", tvIcon("switch-server"), "switch", Modifier.focusRequester(initialFocus)) { open = false; onAccounts() }
            AccountMenuItem("Settings", tvIcon("settings"), "settings") { open = false; onSettings() }
            onFullscreen?.let { AccountMenuItem(if (fullscreen) "Leave full screen" else "Full screen", if (fullscreen) DesktopGlyph.ExitFullscreen else DesktopGlyph.EnterFullscreen, "fullscreen") { open = false; it() } }
            onShortcuts?.let { AccountMenuItem("Keyboard shortcuts", DesktopGlyph.Keyboard, "shortcuts") { open = false; it() } }
            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = veil(.08f))
            AccountMenuItem("Sign out", null, "sign-out") { open = false; onSignOut() }
        }
    }
}

@Composable
private fun AccountMenuItem(label: String, icon: ImageVector?, tag: String, modifier: Modifier = Modifier, onClick: () -> Unit) = DropdownMenuItem(
    { Text(label, style = MaterialTheme.typography.bodyLarge) }, onClick, modifier.menuItemFocus().probe("account-menu:$tag"),
    leadingIcon = { if (icon != null) Icon(icon, null, Modifier.size(20.dp)) else Spacer(Modifier.size(20.dp)) }
)

/** A page with nothing on it yet: what belongs here, and how to get it here, in the middle of the space it will fill. */
@Composable
internal fun EmptyPage(icon: ImageVector, title: String, words: String, modifier: Modifier = Modifier) {
    Column(modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = .06f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(30.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(title, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleMedium)
        Text(words, Modifier.widthIn(max = 420.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
