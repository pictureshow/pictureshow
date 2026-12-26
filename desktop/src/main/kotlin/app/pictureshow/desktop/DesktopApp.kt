/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)


package app.pictureshow.desktop

import androidx.compose.ui.layout.layout
import androidx.compose.ui.geometry.Offset
import app.pictureshow.ui.look.LinearProgressIndicator
import app.pictureshow.ui.look.CircularProgressIndicator
import androidx.compose.foundation.*
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import kotlinx.coroutines.delay
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

import app.pictureshow.core.*
import app.pictureshow.core.playback.*
import app.pictureshow.ui.*
import java.util.concurrent.ConcurrentHashMap

/** Geometry of real controls, used by the finite Robot smoke driver, never by normal input handling. */
internal val LocalDesktopPage = staticCompositionLocalOf { "" }
internal val LocalModalOpen = staticCompositionLocalOf { false }
/** Whether the keyboard is in the side menu. */
private fun inMenu() = DesktopUiProbe.focus.any { (tag, focused) -> focused && tag.startsWith("nav:") }

object DesktopUiProbe {
    /** The side menu's entry for the page that is open. */
    @Volatile internal var chosenNav: String? = null
    internal val owners = DesktopControlOwners()
    val bounds = ConcurrentHashMap<String, androidx.compose.ui.geometry.Rect>()
    val focus = ConcurrentHashMap<String, Boolean>()
    val pageOfTag = ConcurrentHashMap<String, String>()
    val requestFocus = ConcurrentHashMap<String, FocusRequester>()
    val lastFocus = ConcurrentHashMap<String, String>()
    val reveal = ConcurrentHashMap<String, () -> Unit>()
}
/** False for a second copy of a page, so the tags keep pointing at the first (the Linux smoke run shows the player twice). */
internal val LocalProbed = staticCompositionLocalOf { true }

fun Modifier.probe(tag: String): Modifier = composed {
    if (!LocalProbed.current) return@composed Modifier
    val owner = remember { Any() }
    val requester = remember { BringIntoViewRequester() }
    val focusRequester = remember { FocusRequester() }
    val page = LocalDesktopPage.current
    val scope = rememberCoroutineScope()
    DisposableEffect(tag) {
        DesktopUiProbe.owners.register(tag, owner) {
            DesktopUiProbe.bounds.remove(tag)
            DesktopUiProbe.focus[tag] = false
            DesktopUiProbe.pageOfTag[tag] = page
            DesktopUiProbe.requestFocus[tag] = focusRequester
            DesktopUiProbe.reveal[tag] = { scope.launch { requester.bringIntoView() } }
        }
        onDispose { DesktopUiProbe.owners.release(tag, owner) {
            DesktopUiProbe.bounds.remove(tag); DesktopUiProbe.focus.remove(tag); DesktopUiProbe.reveal.remove(tag); DesktopUiProbe.requestFocus.remove(tag); DesktopUiProbe.pageOfTag.remove(tag)
        } }
    }
    focusRequester(focusRequester).bringIntoViewRequester(requester).testTag(tag).onGloballyPositioned { DesktopUiProbe.owners.update(tag, owner) { DesktopUiProbe.bounds[tag] = it.boundsInWindow(); DesktopUiProbe.pageOfTag[tag] = page } }
        .onFocusChanged { DesktopUiProbe.owners.update(tag, owner) { DesktopUiProbe.focus[tag] = it.isFocused; if(it.isFocused && page.isNotBlank()) DesktopUiProbe.lastFocus[page] = tag } }
}
@Composable
internal fun Modifier.focusOutline(): Modifier {
    var focused by remember { mutableStateOf(false) }
    val drawRing = focused && DesktopInputMode.keyboard && !LocalModalOpen.current
    return onFocusChanged { focused = it.hasFocus }.border(if (drawRing) 2.dp else 0.dp, if (drawRing) app.pictureshow.ui.LocalLook.current.keyboardRing else Color.Transparent, RoundedCornerShape(12.dp))
}

/** A focus ring outside the control fill stays visible on primary and tonal controls. */
@Composable
internal fun Modifier.controlFocus(shape: Shape = RoundedCornerShape(50), allowInModal: Boolean = false, enabled: Boolean = true, insetRing: Boolean = false): Modifier {
    var focused by remember { mutableStateOf(false) }
    val color = app.pictureshow.ui.LocalLook.current.keyboardRing
    val modalOpen = LocalModalOpen.current
    return onFocusChanged { focused = it.isFocused }.drawWithContent {
        drawContent()
        if (focused && enabled && DesktopInputMode.keyboard && (!modalOpen || allowInModal)) {
            val gap = if (insetRing) 3.dp.toPx() else -4.dp.toPx()
            inset(gap, gap, gap, gap) {
                drawOutline(shape.createOutline(size, layoutDirection, this), color, style = Stroke(2.dp.toPx()))
            }
        }
    }
}

/** Popups clip their full-width rows: keep the complete ring inside the row and away from neighbors. */
@Composable
internal fun Modifier.menuItemFocus(): Modifier = padding(horizontal = 4.dp)
    .controlFocus(RoundedCornerShape(6.dp), allowInModal = true, insetRing = true)
    // Material's menu row says nothing about itself: a screen reader would take it for plain text.
    .semantics { role = Role.Button }

@Composable
internal fun ShortcutRow(keys: String, action: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = RoundedCornerShape(4.dp)) {
            Text(keys, Modifier.width(160.dp).padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, textAlign = TextAlign.Center, maxLines = 1)
        }
        Text(action, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun DesktopApp(controller: DesktopController, onFullscreen: () -> Unit, fullscreen: Boolean, windowKeys: ((androidx.compose.ui.input.key.KeyEvent) -> Boolean) -> Unit,
    macChrome: Boolean = false,
    /** Receives the bubble-phase handler: keys that no focused control consumed. */
    windowFallbackKeys: ((androidx.compose.ui.input.key.KeyEvent) -> Boolean) -> Unit = {},
    /** macOS keeps ⌘, for the app menu's Settings item; elsewhere Ctrl+, is the window shortcut. */
    macShortcuts: Boolean = macChrome,
    mini: Boolean = false, onMini: () -> Unit = {},
    /** The film plays in a window of its own (Linux), so this one has nothing to show in its place. */
    filmElsewhere: Boolean = false,
    /** The player's controls came or went, so buttons the system draws over the picture can go with them. */
    onPlayerControls: (Boolean) -> Unit = {},
    chrome: @Composable (@Composable () -> Unit) -> Unit = { it() },
    windowControls: @Composable RowScope.() -> Unit = {}) {
    val state by controller.state.collectAsState()
    val linux = remember { com.sun.jna.Platform.isLinux() }
    // Semantics and tooltip callbacks may outlive this composition during sign-out.

    val menus = remember { DesktopMenuOwner() }
    val cardMenus = remember(controller) { DesktopCardMenus { controller.play(it, returnToOpener = true) } }
    val sidebarAccount = state.account
    val musicUi by controller.music.state.collectAsState()
    val pageKey = state.route.name + when(state.route) {
        DesktopRoute.Home -> ":${state.account?.key.orEmpty()}"
        DesktopRoute.Library -> ":${state.account?.key}:${state.library?.libraryKey}"
        DesktopRoute.Detail -> ":${state.detail?.id}"
        DesktopRoute.Person -> ":${state.person?.id}"
        DesktopRoute.MusicLibrary -> ":${state.library?.id}"
        DesktopRoute.MusicItem -> ":${state.detail?.id}:${state.musicRole}"
        else -> ""
    }
    val savedPages = rememberSaveableStateHolder()
    LaunchedEffect(state.returnFocus, pageKey) {
        if (state.route == DesktopRoute.Search && state.returnFocus == "search-field") {
            delay(100)
            runCatching { DesktopUiProbe.requestFocus["search-field"]?.requestFocus() }
            controller.returnFocusDone()
        }
    }
    val focus = LocalFocusManager.current
    var help by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf<Account?>(null) }
    var signOut by remember { mutableStateOf<Account?>(null) }
    var modalReturnFocus by remember { mutableStateOf<String?>(null) }
    DesktopPageEntryFocus(state, pageKey, blocked = help || remove != null || signOut != null)
    LaunchedEffect(help, remove, signOut) {
        delay(100)
        val modal = when {
            help -> "help-close"
            remove != null -> "remove-cancel"
            signOut != null -> "sign-out-cancel"
            else -> null
        }
        if (modal != null) DesktopUiProbe.requestFocus[modal]?.requestFocus()
        else modalReturnFocus?.let { DesktopUiProbe.requestFocus[it]?.requestFocus(); modalReturnFocus = null }
    }
    // AUTH-16/18: while the viewer's PIN is asked, nothing of that viewer composes, and a question left open is over.
    val pinGate by controller.pins.state.collectAsState()
    val locked = pinGate.gate != null && pinGate.gate?.key == state.account?.key
    LaunchedEffect(locked) { if (locked) { remove = null; signOut = null; cardMenus.open = null } }
    DesktopTheme(state.settings.look, state.route) {
        val density = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density.density * if (state.settings.largeInterface) 1.25f else 1f, density.fontScale),
            LocalScrollbarStyle provides desktopScrollbars()
        ) { DesktopHoverHost {
            // Preview phase: only what must win over every control (fullscreen, and keeping
            // modal dialogs modal). It stays active when resize or pointer input clears a
            // child's focus, and when focus is in the custom title bar.
            SideEffect { windowKeys { e ->
                    if (e.type == KeyEventType.KeyDown) DesktopInputMode.keyboard = true
                    if (e.type != KeyEventType.KeyDown) false
                    else when {
                        e.key == Key.F11 || (e.key == Key.Enter && e.isAltPressed) || (macChrome && e.key == Key.F && e.isCtrlPressed && e.isMetaPressed) -> { onFullscreen(); true }
                        e.key == Key.Escape && menus.escape() -> true
                        e.key == Key.Escape && help -> { help = false; true }
                        e.key == Key.Escape && remove != null -> { remove = null; true }
                        e.key == Key.Escape && signOut != null -> { signOut = null; true }
                        (help || remove != null || signOut != null) && e.key in listOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown) -> true
                        // The system's media panel hears this key itself once the film stands in it.
                        e.key == Key.MediaPlayPause && state.route == DesktopRoute.Player -> { if (!controller.musicPanel.registered) controller.playerToggle(); true }
                        // PLAY-29: the player page owns its keys (DesktopPlayerPage.kt, playerKeyAction), including a menu's Escape.
                        state.route == DesktopRoute.Player && !help && remove == null && signOut == null && PlayerKeyboard.handle(e) { modalReturnFocus = null; help = true } -> true
                        else -> false
                    }
            } }
            // Bubble phase (D-7, D-12): keys reach the window only after the focused control and
            // its groups declined them, so a focused button keeps Space and a row keeps its arrows.
            SideEffect { windowFallbackKeys { e ->
                if (help || remove != null || signOut != null) return@windowFallbackKeys false
                val typed = (e.nativeKeyEvent as? java.awt.event.KeyEvent)?.takeIf { it.id == java.awt.event.KeyEvent.KEY_TYPED }?.keyChar
                if (e.type != KeyEventType.KeyDown && typed == null) return@windowFallbackKeys false
                val press = ShellKeyPress(e.key, e.isCtrlPressed, e.isMetaPressed, e.isAltPressed, e.isShiftPressed, typed)
                if (typed != null && typed != '?') return@windowFallbackKeys false
                val onCast = state.route == DesktopRoute.Cast
                val action = shellFallbackAction(press, state.route, DesktopUiProbe.focus.any { (tag, focused) -> focused && tag != "player-surface" }, fullscreen, macShortcuts, state.account != null, music = musicUi.visible || controller.casting?.plays() == true)
                    ?: return@windowFallbackKeys false
                when (action) {
                    ShellAction.ExitFullscreen -> onFullscreen()
                    ShellAction.Back -> controller.back()
                    ShellAction.Fullscreen -> onFullscreen()
                    ShellAction.TogglePlay -> if (onCast) controller.casting?.toggle() else controller.playerToggle()
                    ShellAction.ToggleMusic -> if (controller.casting?.plays() == true) controller.casting?.toggle() else if (e.key != Key.MediaPlayPause || !controller.musicPanel.registered) controller.music.toggle()
                    ShellAction.Mute -> controller.casting?.mute()
                    ShellAction.SeekBack -> if (onCast) controller.casting?.seekBy(-10) else controller.seekBy(-state.settings.playback.tuning.skipBackMs / 1000.0)
                    ShellAction.SeekForward -> if (onCast) controller.casting?.seekBy(30) else controller.seekBy(state.settings.playback.tuning.skipForwardMs / 1000.0)
                    ShellAction.Help -> { modalReturnFocus = DesktopUiProbe.focus.entries.firstOrNull { it.value }?.key; help = true }
                    ShellAction.Search -> controller.search()
                    ShellAction.Settings -> if (state.route != DesktopRoute.Settings) controller.settings()
                    // Left of the page's first control stands the menu. Opened it lies over the page, so Right goes back to where the page was left.
                    ShellAction.Left -> if (!inMenu() && !focus.moveFocus(FocusDirection.Left)) DesktopUiProbe.chosenNav?.let { DesktopUiProbe.requestFocus[it] }?.requestFocus()
                    ShellAction.Right -> {
                        val back = if (inMenu()) DesktopUiProbe.lastFocus[pageKey]?.let { DesktopUiProbe.requestFocus[it] } else null
                        if (back?.let { runCatching { it.requestFocus() }.getOrDefault(false) } != true) focus.moveFocus(FocusDirection.Right)
                    }
                    ShellAction.Up -> focus.moveFocus(FocusDirection.Up)
                    ShellAction.Down -> focus.moveFocus(FocusDirection.Down)
                }
                true
            } }
            CompositionLocalProvider(LocalDesktopMenus provides menus, LocalCardMenus provides cardMenus.takeIf { state.account != null }, LocalModalOpen provides (help || remove != null || signOut != null || desktopAccountsModalOpen(controller))) {
            Column(Modifier.fillMaxSize().background(if (state.route == DesktopRoute.Player) Color.Transparent else MaterialTheme.colorScheme.background)
                .pointerInput(Unit) { awaitPointerEventScope { var last: Offset? = null; while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.firstOrNull()?.position?.let { DesktopInputMode.moved = it != last; last = it }
                    val press = event.takeIf { it.type == PointerEventType.Press } ?: continue
                    DesktopInputMode.keyboard = false
                    // The mouse's own Back button goes where the Back arrow does.
                    if (press.button == PointerButton.Back) {
                        press.changes.forEach { it.consume() }
                        if (!menus.escape() && !help && remove == null && signOut == null && desktopOffersBack(controller.state.value)) controller.back()
                    }
                } } }) {
                if (locked) DesktopPinGate(controller, Modifier.weight(1f)) else
                Row(Modifier.weight(1f).directionalFence()) {
                    val rail = sidebarAccount != null && state.route !in DESKTOP_NO_SIDEBAR
                    if (rail) {
                        DesktopSidebar(
                            account = sidebarAccount,
                            libraries = state.sidebarLibraries(),
                            root = state.root,
                            onHome = controller::homePressed,
                            onSearch = controller::search,
                            onLibrary = controller::browseRoot,
                            onSettings = { if (state.route != DesktopRoute.Settings) controller.settings() },
                            onAccounts = controller::accounts,
                            onRequests = controller::openRequests.takeIf { controller.seerr.state.collectAsState().value.connected },
                            onDownloads = { if (state.route != DesktopRoute.Downloads) controller.downloads() },
                            together = controller.together?.let { { DesktopTogetherNav(state.root, controller::watchTogether, controller::remoteControl) } },
                            onSignOut = { modalReturnFocus = "nav:account"; signOut = state.account },
                            serverName = serverDisplayName(sidebarAccount.server, state.rememberedServers + sidebarAccount.server),
                            top = if (macChrome) 34.dp else 0.dp,
                            onShortcuts = { modalReturnFocus = "nav:account"; help = true },
                            onFullscreen = onFullscreen,
                            fullscreen = fullscreen
                        )
                    }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                        val player = state.route == DesktopRoute.Player
                        // The picture on these pages runs to the window's top edge, under its buttons.
                        // A playlist, a collection and a person start with a picture, like a title.
                        val titles = state.route == DesktopRoute.Person || state.route == DesktopRoute.Library && isTitleList(state.library)
                        val art = state.route in DESKTOP_ART_PAGES || titles
                        val ownHeader = state.route in DESKTOP_HEADER_PAGES && !titles
                        val edges = WindowEdges(
                            start = if (macChrome && !rail) 72.dp else 0.dp,
                            end = if (macChrome || player) 0.dp else WINDOW_BUTTONS,
                            back = controller::back.takeIf { desktopOffersBack(state) }, fullscreen = fullscreen,
                            buttons = if (macChrome) 0.dp else WINDOW_BUTTONS
                        )
                        CompositionLocalProvider(LocalWindowEdges provides edges, LocalPageInset provides pageInset(maxWidth), LocalMenuWidth provides if (rail) MENU_WIDTH else 0.dp) {
                            if (!art && !player) chrome { Spacer(Modifier.fillMaxWidth().height(HEADER_HEIGHT)) }
                            Box(Modifier.fillMaxSize().padding(top = if (art || ownHeader || player) 0.dp else HEADER_HEIGHT).then(if (player) Modifier else Modifier.pageEnters(pageKey))) {
                                savedPages.SaveableStateProvider(pageKey) {
                                    CompositionLocalProvider(LocalDesktopPage provides pageKey) {
                                        when (state.route) {
                                            DesktopRoute.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Pictureshow", fontFamily = NameMark, style = MaterialTheme.typography.headlineLarge, color = app.pictureshow.ui.LocalLook.current.quiet) }
                                            DesktopRoute.Servers -> ServerPage(state, controller)
                                            DesktopRoute.SignIn -> SignInPage(state, controller)
                                            DesktopRoute.Accounts -> AccountsPage(state, controller, onRemove = { a -> modalReturnFocus = "remove:${a.key}"; remove = a })
                                            DesktopRoute.Home -> HomePage(state, controller)
                                            DesktopRoute.Search -> SearchPage(state, controller)
                                            DesktopRoute.Person -> PersonPage(state, controller)
                                            DesktopRoute.LiveTv -> DesktopLiveTvPage(controller)
                                            DesktopRoute.Library -> if (isTitleList(state.library)) TitleListPage(state, controller) else LibraryPage(state, controller)
                                            DesktopRoute.Detail -> DetailPage(state, controller)
                                            DesktopRoute.Player -> if (filmElsewhere) Spacer(Modifier.fillMaxSize().background(Color.Black)) else PlayerPage(state, controller, onFullscreen, mini, onMini.takeUnless { linux }, fullscreen, { modalReturnFocus = null; help = true }, onPlayerControls, overFilm = !linux) { visible ->
                                                chrome { Row(Modifier.fillMaxWidth().height(44.dp).padding(end = 8.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) { if (visible) windowControls() } }
                                            }
                                            DesktopRoute.Settings -> SettingsPage(state, controller) { modalReturnFocus = "sign-out"; signOut = state.account }
                                            DesktopRoute.Requests, DesktopRoute.SeerrTitle, DesktopRoute.About, DesktopRoute.Licenses, DesktopRoute.License, DesktopRoute.Supporter, DesktopRoute.ThisComputer -> DesktopAccountsPage(state, controller)
                                            DesktopRoute.HomeEditor -> HomeEditorPage(state, controller)
                                            DesktopRoute.Photo -> PhotoViewerPage(state, controller)
                                            DesktopRoute.MusicLibrary -> DesktopMusicLibraryPage(state, controller)
                                            DesktopRoute.MusicItem -> DesktopMusicItemPage(state, controller)
                                            DesktopRoute.MusicNow -> DesktopMusicNowPage(controller)
                                            DesktopRoute.Downloads -> DesktopDownloadsPage(controller)
                                            DesktopRoute.WatchTogether -> DesktopWatchTogetherPage(controller)
                                            DesktopRoute.Remote -> DesktopRemotePage(controller)
                                            DesktopRoute.Cast -> DesktopCastPage(controller)
                                        }
                                    }
                                }
                            }
                            if (!ownHeader && !player && state.route != DesktopRoute.Photo) Row(Modifier.fillMaxWidth().height(HEADER_HEIGHT).padding(start = edges.start + LocalPageInset.current - 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                edges.back?.let { BackButton(it, overArt = art) }
                                if (art) Box(Modifier.weight(1f)) { chrome { Spacer(Modifier.fillMaxWidth().height(40.dp)) } }
                            }
                        }
                        if (!player) Row(Modifier.align(Alignment.TopEnd).height(HEADER_HEIGHT).padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) { windowControls() }
                        if (state.busy && state.route != DesktopRoute.Search && !player && state.route != DesktopRoute.Home && (state.route != DesktopRoute.Library || isTitleList(state.library)))
                            LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(2.dp).semantics { contentDescription = tr("Loading") }, trackColor = Color.Transparent)
                        if (!player) controller.joinNotice.collectAsState().value?.let { JoinNoticeBar(it, Modifier.align(Alignment.BottomCenter)) { controller.joinNotice.value = null } }
                        state.error?.takeIf { state.errorKind != ErrorKind.INVALID_CREDENTIALS && !player && state.route != DesktopRoute.Servers }?.let { error ->
                            val retry = state.route == DesktopRoute.Loading || (state.errorKind in setOf(ErrorKind.NETWORK, ErrorKind.SERVER) && state.route in setOf(DesktopRoute.Servers, DesktopRoute.Home, DesktopRoute.Library, DesktopRoute.Detail, DesktopRoute.Person))
                            val form = state.route in setOf(DesktopRoute.Loading, DesktopRoute.Servers, DesktopRoute.SignIn)
                            DesktopErrorBar(error, controller::retry.takeIf { retry }, !state.busy, add = state.strangerAt?.takeIf { error == anotherServerText }?.let { { controller.addServerAt(it) } }, modifier = if (form) Modifier.align(Alignment.TopCenter).padding(top = HEADER_HEIGHT - 24.dp) else Modifier.align(Alignment.BottomCenter))
                        }
                    }
                }
                // MUS-03/04: music keeps playing while browsing; the bar stays put under every page but the player and Now playing.
                if (!locked && state.account != null && state.route !in setOf(DesktopRoute.Player, DesktopRoute.MusicNow, DesktopRoute.Cast, DesktopRoute.SignIn, DesktopRoute.Servers) && !castsMusic(controller)) DesktopMusicMiniBar(controller)
                if (!locked && state.account != null && state.route !in setOf(DesktopRoute.Player, DesktopRoute.Cast)) DesktopCastBar(controller)
                if (!locked && state.account != null && state.route != DesktopRoute.Player) DesktopTogetherBar(controller)
            }
            val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
            if (!locked) musicUi.prompt?.let { DesktopMusicReplacePrompt(controller, it) }
            if (!locked && state.account != null) DesktopCastQuestions(controller)
            if (help) DesktopShortcutsDialog(macShortcuts, macChrome, (windowHeight - 64.dp).coerceAtLeast(240.dp)) { help = false }
            signOut?.let { a ->
                SignOutConfirmation(a.user.name, onCancel = { signOut = null }, onConfirm = {
                    modalReturnFocus = null; signOut = null; controller.signOut()
                })
            }
            if (!locked) state.account?.takeIf { it.signedIn }?.let {
                NewDeviceQuestion(it, controller, quiet = state.route in setOf(DesktopRoute.Player, DesktopRoute.Cast, DesktopRoute.Settings))
            }
            if (!locked) controller.showMark.collectAsState().value?.let { ShowMarkDialog(it, controller::answerAboutShow) }
            remove?.let { a ->
                DesktopDialog(onDismissRequest = { remove = null }, title = { Text(tr("Remove {user}?", "user" to a.user.name)) }, text = { Text(tr("{user} will be removed from this computer. You can sign in again any time.", "user" to a.user.name)) }, dismissButton = { TextButton(onClick = { remove = null }, modifier = Modifier.controlFocus(allowInModal = true).probe("remove-cancel")) { Text(tr("Cancel")) } }, confirmButton = { TextButton(onClick = { modalReturnFocus = null; remove = null; controller.removeAccount(a.key) }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), modifier = Modifier.controlFocus(allowInModal = true).probe("remove-confirm")) { Text(tr("Remove account")) } }) }
            if (!locked) DesktopCardMenuHost(cardMenus, state.account, controller)
            DesktopPinDialogs(controller)
            }
        } }
    }
}

/** Pages with the whole window to themselves. */
private val DESKTOP_NO_SIDEBAR = setOf(DesktopRoute.Photo, DesktopRoute.Player, DesktopRoute.MusicNow, DesktopRoute.MusicItem, DesktopRoute.SignIn, DesktopRoute.Accounts, DesktopRoute.Servers, DesktopRoute.Loading)
@Composable
internal fun desktopScrollbars() = ScrollbarStyle(
    minimalHeight = 32.dp, thickness = 8.dp, shape = RoundedCornerShape(4.dp), hoverDurationMillis = 300,
    unhoverColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .32f), hoverColor = MaterialTheme.colorScheme.onSurfaceVariant
)

private val DESKTOP_ART_PAGES = setOf(DesktopRoute.Home, DesktopRoute.Detail, DesktopRoute.Photo, DesktopRoute.MusicItem, DesktopRoute.MusicNow)
/** Pages that draw their own first line with [PageHeader]; the others get the way back above them. */
private val DESKTOP_HEADER_PAGES = setOf(DesktopRoute.About, DesktopRoute.Licenses, DesktopRoute.License, DesktopRoute.Supporter, DesktopRoute.ThisComputer, DesktopRoute.Library, DesktopRoute.Settings, DesktopRoute.MusicLibrary, DesktopRoute.Search, DesktopRoute.Person, DesktopRoute.HomeEditor, DesktopRoute.Requests, DesktopRoute.SeerrTitle, DesktopRoute.Downloads, DesktopRoute.LiveTv, DesktopRoute.WatchTogether, DesktopRoute.Remote, DesktopRoute.Cast)

/** Every page but the ones the side bar starts from, and the account picker while someone is signed in (CAT-01a). */
internal fun desktopOffersBack(state: DesktopState): Boolean = when (state.route) {
    DesktopRoute.Loading, DesktopRoute.Servers, DesktopRoute.Home -> false
    DesktopRoute.Accounts -> state.account != null
    else -> true
}

/** What went wrong, at the foot of the page it happened on, with a way to try again when trying can help. */
@Composable
private fun DesktopErrorBar(message: String, retry: (() -> Unit)?, enabled: Boolean, add: (() -> Unit)? = null, modifier: Modifier) {
    Surface(modifier.padding(24.dp).widthIn(max = 620.dp).semantics { liveRegion = LiveRegionMode.Polite }, shape = RoundedCornerShape(14.dp), color = SheetColor, contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 8.dp, border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = .45f))) {
        val again: @Composable () -> Unit = { retry?.let { TextButton(it, Modifier.controlFocus().probe("retry"), enabled = enabled) { Text(tr("Try again")) } } }
        if (add != null) Column(Modifier.padding(start = 18.dp, end = 8.dp, top = 14.dp, bottom = 6.dp)) {
            Text(message + "\n" + serverSetUpAgainText, Modifier.padding(end = 10.dp), style = MaterialTheme.typography.bodyMedium)
            FlowRow(Modifier.align(Alignment.End)) {
                TextButton(add, Modifier.controlFocus().probe("add-server"), enabled = enabled) { Text(tr("Add this server")) }
                again()
            }
        } else Row(Modifier.padding(start = 18.dp, end = 8.dp, top = 6.dp, bottom = 6.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(message, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium)
            if (retry != null) again() else Spacer(Modifier.width(4.dp))
        }
    }
}

internal data class ShortcutSection(val title: String, val rows: List<Pair<String, String>>, val note: String? = null)

/** The ? sheet. The playback rows are the PLAY-29 set; the player page owns M and the volume keys. */
internal fun desktopShortcutSheet(mac: Boolean, macChrome: Boolean): List<ShortcutSection> = listOf(
    ShortcutSection(tr("Anywhere"), listOf(
        // For translators: keyboard keys.
        (if (mac) tr("Tab / ⇧Tab") else tr("Tab / Shift+Tab")) to
            tr("Move between controls and rows"),
        "↑ ↓ ← →" to tr("Move within a row; browse menus"),
        // For translators: keyboard keys.
        tr("Enter / Space") to
            tr("Activate focused control"),
        "Esc" to tr("Close a dialog, leave full screen, or go back"),
        (if (mac) "⌘," else tr("Ctrl+,")) to
            tr("Settings"),
        // For translators: keyboard keys.
        (if (macChrome) "⌃⌘F" else tr("F11 / Alt+Enter")) to
            tr("Full screen"),
        "?" to tr("This list")
    )),
    ShortcutSection(tr("Browsing"), listOf(
        (if (mac) "⌘F" else tr("Ctrl+F")) to
            tr("Search your libraries")
    ), note = tr("Search opens with the field focused. Down enters results; Escape goes back. Unavailable during playback.")),
    ShortcutSection(tr("During playback"), PLAYER_SHORTCUT_ROWS.filterNot { it.first == "?" }, note = tr("Space and the arrows act on the video when no button has focus. Playback actions are also in the control bar."))
)

/** Arrow keys never leave this group (D-7); Tab and Shift+Tab still do. */
internal fun Modifier.directionalFence(): Modifier = focusProperties {
    onExit = { if (requestedFocusDirection in listOf(FocusDirection.Left, FocusDirection.Right, FocusDirection.Up, FocusDirection.Down)) cancelFocusChange() }
}.focusGroup()

@Composable
internal fun DesktopUtility(label: String, glyph: androidx.compose.ui.graphics.vector.ImageVector, tag: String, action: () -> Unit) {
    DesktopTooltip(label) {
        IconButton(onClick=action, modifier = Modifier.controlFocus().probe(tag)) { Icon(glyph, label, tint=MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
internal fun InlineTextAction(label: String, tag: String, onClick: () -> Unit, enabled: Boolean = true) {
    TextButton(onClick = onClick, enabled = enabled, contentPadding = PaddingValues(horizontal = 10.dp), modifier = Modifier.outsetSides(10.dp).controlFocus().heightIn(min = 48.dp).probe(tag)) { Text(label) }
}

/** The words stand in line with what is above them; the highlight reaches [by] past them on both sides. */
private fun Modifier.outsetSides(by: androidx.compose.ui.unit.Dp) = layout { measurable, constraints ->
    val side = by.roundToPx()
    val placeable = measurable.measure(if (constraints.hasBoundedWidth) constraints.copy(maxWidth = constraints.maxWidth + 2 * side, minWidth = 0) else constraints)
    layout((placeable.width - 2 * side).coerceAtLeast(0), placeable.height) { placeable.place(-side, 0) }
}

internal fun shortTrackLabel(stream: app.pictureshow.core.playback.MediaStream): String =
    trackLanguage(stream.language) ?: trackLabel(stream).substringBefore(" · ").ifBlank { tr("Track {n}", "n" to stream.index + 1) }

/** Entry focus applies after loading and after pointer navigation, without stealing focus during an edit. */
@Composable
internal fun DesktopPageEntryFocus(state: DesktopState, pageKey: String, blocked: Boolean = false) {
    val blockedNow by rememberUpdatedState(blocked)
    fun destinationHasFocus() = DesktopUiProbe.focus.entries.any { (tag, focused) -> focused && DesktopUiProbe.pageOfTag[tag] == pageKey }
    // Restore Search once on entry, not on every debounce completion: a viewer may have
    // deliberately moved to the sidebar while a query is pending.
    LaunchedEffect(pageKey) {
        if (state.route == DesktopRoute.Search) {
            delay(150)
            if (!blockedNow && !destinationHasFocus()) {
                val tag = if (state.returnFocus == "search-field") "search-field" else DesktopUiProbe.lastFocus[pageKey]?.takeIf { DesktopUiProbe.requestFocus.containsKey(it) } ?: "search-field"
                runCatching { DesktopUiProbe.requestFocus[tag]?.requestFocus() }
            }
        }
    }

    val entryReady = !state.busy || state.route == DesktopRoute.Home && state.homeRows.isNotEmpty()
    LaunchedEffect(pageKey, entryReady) {
        if(entryReady && state.route != DesktopRoute.Search) {
            delay(150)
            if(!blockedNow && !destinationHasFocus()) {
                // PLAY-29: the player opens with focus on its playback surface (tag `player-surface`,
                // when the player page provides one) or on nothing, so Space and arrows reach playback.
                val target = if (state.route == DesktopRoute.Player) "player-surface".takeIf { DesktopUiProbe.requestFocus.containsKey(it) }
                else DesktopUiProbe.lastFocus[pageKey]?.takeIf { DesktopUiProbe.requestFocus.containsKey(it) && !destructiveEntryTarget(it) }
                    ?: desktopEntryTarget(state)
                target?.let { runCatching { DesktopUiProbe.requestFocus[it]?.requestFocus() } }
            }
        }
    }
}
internal fun desktopAudioChoices(streams: List<MediaStream>): List<Pair<Int, String>> =
    streams.zip(trackLabels(streams)).map { (track, label) -> track.index to label }

/** Route defaults and remembered focus may never select an account/session destructive action. */
internal fun destructiveEntryTarget(tag: String): Boolean = tag == "sign-out" || tag == "accounts-sign-out" ||
    tag.startsWith("remove:") || tag == "remove-confirm" || tag == "sign-out-confirm" || tag.endsWith(":sign-out")

internal fun desktopEntryTarget(state: DesktopState): String? = when(state.route) {
    // AUTH-01: the last server, else the first one known here, else the address.
    DesktopRoute.Servers -> (state.rememberedServers.firstOrNull { it.id == state.server?.id } ?: state.rememberedServers.firstOrNull())?.let { "server:${it.id}" } ?: state.discovered.firstOrNull()?.let { "server:${it.id}" } ?: "type-address"
    DesktopRoute.SignIn -> if (DesktopUiProbe.bounds.containsKey("use-password")) "use-password" else "username"
    // The page's first control, so Settings opens at its top (pilot 172), not scrolled to Video quality.
    DesktopRoute.Settings -> "jump:Account"
    DesktopRoute.LiveTv -> "live:tab:Channels"
    DesktopRoute.Downloads -> "downloads:cap"
    DesktopRoute.Detail -> "play"
    DesktopRoute.Home -> state.homeRows.firstOrNull()?.let { row -> row.items.firstOrNull()?.let { "card:${row.key}:${it.id}" } }
    DesktopRoute.Library -> if (isTitleList(state.library)) "queue-play" else state.items.firstOrNull()?.let { "grid:${it.id}" } ?: "sort"
    DesktopRoute.HomeEditor -> "editor-first"
    DesktopRoute.Photo -> "photo-viewer"
    DesktopRoute.Person -> filmographyRows(state.items).firstOrNull()?.items?.firstOrNull()?.let { "person:${it.id}" }
    DesktopRoute.Search -> "search-field"
    DesktopRoute.Player -> "player-surface"
    DesktopRoute.Accounts -> (state.accounts.firstOrNull { it.key == state.account?.key } ?: state.accounts.firstOrNull())?.let { "account:${it.key}" }
    DesktopRoute.MusicLibrary -> "music:tab:ALBUMS"
    DesktopRoute.MusicItem -> "music:play"
    DesktopRoute.MusicNow -> "music:now:toggle"
    DesktopRoute.WatchTogether -> "together-refresh"
    DesktopRoute.Remote -> "remote-disconnect"
    DesktopRoute.Cast -> "cast:toggle"
    else -> desktopAccountsEntryTarget(state)
}

@Composable
internal fun ShowMarkDialog(ask: DesktopController.ShowMark, answer: (Boolean) -> Unit) {
    val watched = !ask.show.isWatched
    DesktopDialog(onDismissRequest = { answer(false) }, modifier = Modifier.probe("show-mark"),
        title = { Text(if (watched) tr("Mark all of {show} watched?", "show" to ask.show.name) else tr("Mark all of {show} unwatched?", "show" to ask.show.name)) },
        text = ask.episodes?.let { n -> { Text(trn(n, "{n} episode", "{n} episodes")) } },
        dismissButton = { TextButton({ answer(false) }, Modifier.controlFocus(allowInModal = true).probe("show-mark:no")) { Text(tr("Cancel")) } },
        confirmButton = { TextButton({ answer(true) }, Modifier.controlFocus(allowInModal = true).probe("show-mark:yes")) { Text(if (watched) tr("Mark watched") else tr("Mark unwatched")) } })
}

@Composable
internal fun SignOutConfirmation(name: String, onCancel: () -> Unit, onConfirm: () -> Unit) {
    val cancelFocus = remember { FocusRequester() }
    DesktopDialog(onDismissRequest = onCancel, title = { Text(tr("Sign out of {user}?", "user" to name)) },
        text = { Text(SIGN_OUT_CONSEQUENCE_COPY) },
        dismissButton = { TextButton(onCancel, Modifier.focusRequester(cancelFocus).controlFocus(allowInModal = true).probe("sign-out-cancel")) { Text(tr("Cancel")) } },
        confirmButton = { TextButton(onConfirm, Modifier.controlFocus(allowInModal = true).probe("sign-out-confirm")) { Text(tr("Sign out")) } })
    LaunchedEffect(Unit) { withFrameNanos { }; cancelFocus.requestFocus() }
}

@Composable
internal fun DesktopShortcutsDialog(mac: Boolean, macChrome: Boolean, maxHeight: Dp, onDismiss: () -> Unit) {
    DesktopDialog(onDismissRequest = onDismiss, modifier = Modifier.heightIn(max = maxHeight).probe("help-dialog"),
        title = { Text(tr("Keyboard shortcuts")) }, text = {
            val sheet = rememberScrollState()
            Box(Modifier.heightIn(max = (maxHeight - 160.dp).coerceAtLeast(80.dp))) {
                Column(Modifier.verticalScroll(sheet).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    desktopShortcutSheet(mac, macChrome).forEachIndexed { i, section ->
                        if (i > 0) HorizontalDivider()
                        Text(section.title, style = MaterialTheme.typography.titleSmall)
                        section.rows.forEach { (keys, action) -> ShortcutRow(keys, action) }
                        section.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
                VerticalScrollbar(rememberScrollbarAdapter(sheet), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        }, confirmButton = { TextButton(onDismiss, Modifier.controlFocus(allowInModal = true).probe("help-close")) { Text(tr("Close")) } })
}
