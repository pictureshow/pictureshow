/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.pictureshow.desktop

import androidx.compose.animation.core.animateDpAsState
import app.pictureshow.ui.Motion
import app.pictureshow.ui.WideLook
import app.pictureshow.ui.PlayerLook
import app.pictureshow.ui.look.Slider
import app.pictureshow.ui.look.CircularProgressIndicator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import app.pictureshow.LiveSeekMark
import app.pictureshow.core.*
import app.pictureshow.core.playback.*
import app.pictureshow.playerActionIcon
import app.pictureshow.touchActionIcon
import app.pictureshow.tvIcon
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** PLAY-29 on desktop: what a key press in the player means. Pure, so the rules are unit-tested. */
internal enum class PlayerKey { Toggle, Back, Forward, Fullscreen, Mute, VolumeUp, VolumeDown, Help, Info, Slower, Faster }

/**
 * Space/K play or pause, Left/Right and J/L go back or forward by the viewer's own steps, Up/Down change volume, F full screen, M mute, ? the
 * shortcut sheet. Nothing while Ctrl, Alt or Cmd is held (those belong to the system and the menu bar). Space and
 * the arrows act only when no control has focus: a focused button keeps Space, a focused slider keeps its arrows.
 */
internal fun playerKeyAction(key: Key, codePoint: Int, shift: Boolean, ctrl: Boolean, alt: Boolean, meta: Boolean, controlFocused: Boolean): PlayerKey? {
    if (ctrl || alt || meta) return null
    if (codePoint == '?'.code || (key == Key.Slash && shift)) return PlayerKey.Help
    fun surface(action: PlayerKey) = action.takeUnless { controlFocused }
    if (codePoint == 91 || key == Key.LeftBracket) return PlayerKey.Slower
    if (codePoint == 93 || key == Key.RightBracket) return PlayerKey.Faster
    return when (key) {
        Key.Spacebar -> surface(PlayerKey.Toggle)
        Key.DirectionLeft -> surface(PlayerKey.Back)
        Key.DirectionRight -> surface(PlayerKey.Forward)
        Key.DirectionUp -> surface(PlayerKey.VolumeUp)
        Key.DirectionDown -> surface(PlayerKey.VolumeDown)
        Key.K -> PlayerKey.Toggle
        Key.J -> PlayerKey.Back
        Key.L -> PlayerKey.Forward
        Key.F -> PlayerKey.Fullscreen
        Key.M -> PlayerKey.Mute
        Key.I -> PlayerKey.Info
        else -> null
    }
}

/** The rows the Keyboard shortcuts sheet lists for the player (area 1's sheet reads them, so the two never drift). */
internal val PLAYER_SHORTCUT_ROWS: List<Pair<String, String>>
    get() = listOf(
        // For translators: keyboard keys: the Space bar or the K key.
        tr("Space / K") to
            tr("Play or pause"),
        "← → / J L" to tr("Back or forward"),
        "↑ ↓" to tr("Volume up or down"),
        "M" to tr("Mute or unmute"),
        "[ / ]" to tr("Slower or faster"),
        // For translators: pressing the mouse button on the picture and keeping it down.
        tr("Hold the mouse button") to tr("Double speed until you let go"),
        "I" to tr("Playback info"),
        "F" to tr("Full screen"),
        "Esc" to tr("Close a menu, leave full screen, then leave the player"),
        "?" to tr("Keyboard shortcuts")
    )

/**
 * The window's key handler calls [handle] on the Player route before its own Escape rules. While a player page is
 * composed it owns the player keys; otherwise nothing is consumed.
 */
internal object PlayerKeyboard {
    @Volatile internal var handler: ((KeyEvent, () -> Unit) -> Boolean)? = null
    fun handle(e: KeyEvent, openHelp: () -> Unit): Boolean = e.type == KeyEventType.KeyDown && (handler?.invoke(e, openHelp) ?: false)
}

/** What the player shows over the picture right now, and when it goes away again. */
internal class PlayerChrome {
    var visible by mutableStateOf(true)
    /** Counts every sign of a viewer; each one starts the wait over. */
    var stirred by mutableStateOf(0)
        private set
    /** The control people on the keyboard land on when the controls come back. */
    var focus by mutableStateOf<String?>(null)
    fun wake(focusOn: String? = null) { if (focusOn != null) focus = focusOn; visible = true; stirred++ }
}

private val Quiet = Color.White.copy(alpha = .76f)
private val BarInk = PlayerLook.shade
/** The smallest fill that still takes the mouse on a see-through window. */
internal val TouchableGlass = Color.Black.copy(alpha = 1f / 255f)
internal val NoCursor by lazy {
    PointerIcon(java.awt.Toolkit.getDefaultToolkit().createCustomCursor(java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB), java.awt.Point(0, 0), "none"))
}
private val OPTION_PAGES = setOf("options", "speed", "quality", "sleep", "chapters", "info", "boost", "stereo", "together", "sound")

/**
 * The film fills the window and everything else lies over it: Play in the middle, the title and the seek bar at the
 * foot, and the menus beside the buttons that open them. The controls show when the mouse moves or a key is pressed
 * and go away with the pointer after the viewer's own wait.
 *
 * [strip] is what lets the window be dragged and holds its own buttons where the system doesn't draw them. [overFilm] is
 * false where the picture is in another window and nothing may show through this one.
 */
@Composable
fun PlayerPage(
    state: DesktopState, c: DesktopController, fullscreen: () -> Unit, mini: Boolean = false, onMini: (() -> Unit)? = {}, full: Boolean = false,
    openHelp: () -> Unit = {}, onControls: (Boolean) -> Unit = {}, overFilm: Boolean = true, strip: @Composable (visible: Boolean) -> Unit = {}
) {
    val p = state.playback
    if (p == null) {
        // The keys count from the moment Play is pressed, not from the first picture.
        val tuned by rememberUpdatedState(state.settings.preferences().tuning)
        val probedOpening = LocalProbed.current
        val fullscreenNow by rememberUpdatedState(fullscreen)
        DisposableEffect(c) {
            val handler = handler@{ e: KeyEvent, _: () -> Unit ->
                val onControl = DesktopUiProbe.focus.values.any { it }
                val trailer = c.state.value.trailer != null
                when (playerKeyAction(e.key, e.utf16CodePoint, e.isShiftPressed, e.isCtrlPressed, e.isAltPressed, e.isMetaPressed, onControl && !trailer)) {
                    PlayerKey.Toggle -> if (trailer) c.toggleTrailer() else return@handler false
                    // During a trailer a jump would count for the film that hasn't begun.
                    PlayerKey.Back -> if (!trailer) c.seekBy(-tuned.skipBackMs / 1000.0)
                    PlayerKey.Forward -> if (!trailer) c.seekBy(tuned.skipForwardMs / 1000.0)
                    PlayerKey.Fullscreen -> fullscreenNow()
                    PlayerKey.VolumeUp -> c.changeVolume(5)
                    PlayerKey.VolumeDown -> c.changeVolume(-5)
                    else -> return@handler false
                }
                true
            }
            if (probedOpening) PlayerKeyboard.handler = handler
            onDispose { if (PlayerKeyboard.handler === handler) PlayerKeyboard.handler = null }
        }
        Box(Modifier.fillMaxSize().then(if (state.trailer?.ready == true && overFilm) Modifier else Modifier.background(Color.Black))) {
            val error = state.error
            if (error != null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { PlayerProblem(error, c) } else state.trailer?.let { TrailerPage(it, state, mini, c, overFilm) } ?: PlayerOpening(state.account, state.openingItem, state.opening, mini, c, state.openingAt, state.openingWaited)
            strip(true)
        }
        return
    }
    val tuning = state.settings.preferences().tuning
    LaunchedEffect(p.decision) { c.videoViewport(0.0, 0.0) }
    // PLAY-63: the picture moves between the whole frame and the band in 450 ms; mpv is told each step.
    val zoomProgress by animateFloatAsState(if (p.zoom.zoomed) 1f else 0f, if (LocalLessMotion.current) androidx.compose.animation.core.snap() else tween(PICTURE_ZOOM_MILLIS, easing = FastOutSlowInEasing), label = "picture-zoom")
    LaunchedEffect(p.decision, p.ready, p.zoom.band, p.zoom.zoomed, zoomProgress) { if (p.ready) c.pictureZoom(p.zoom.band, zoomProgress, p.zoom.zoomed) }
    val surfaceFocus = remember { FocusRequester() }
    val chrome = remember { PlayerChrome() }
    var menu by remember { mutableStateOf<String?>(null) }
    // A sheet opened with a click gives the keyboard back to the film, so the arrows seek again; one opened with a key to its button.
    var clickedOpen by remember { mutableStateOf(false) }
    LaunchedEffect(menu == null) { if (menu == null && clickedOpen) { clickedOpen = false; repeat(4) { withFrameNanos { } }; runCatching { surfaceFocus.requestFocus() } } }
    var overControls by remember { mutableStateOf(false) }
    var opened by remember(p.item.id) { mutableStateOf(false) }
    LaunchedEffect(p.ready) { if (p.ready) opened = true }
    var fast by remember { mutableStateOf(false) }
    var flash by remember { mutableStateOf<String?>(null) }
    var flashSerial by remember { mutableStateOf(0) }
    var flashFor by remember { mutableStateOf(0L) }
    fun say(text: String?, forMs: Long = 1500) { flash = text; flashFor = forMs; flashSerial++ }
    LaunchedEffect(p.note) { p.note?.let { say(it.text, 6000) } }
    LaunchedEffect(flashSerial) { if (flash != null) { delay(flashFor); flash = null } }

    val hold = p.paused || menu != null || overControls || !p.ready || p.end != null || state.error != null
    LaunchedEffect(chrome.stirred, hold) {
        if (hold) { chrome.visible = true; return@LaunchedEffect }
        delay(tuning.controlsTimeoutMs(3_000).toLong())
        chrome.visible = false
        runCatching { surfaceFocus.requestFocus() }
    }
    LaunchedEffect(chrome.visible, chrome.focus) {
        val tag = chrome.focus ?: return@LaunchedEffect
        withFrameNanos { }; withFrameNanos { }
        runCatching { DesktopUiProbe.requestFocus[tag]?.requestFocus() }
        chrome.focus = null
    }
    // A mini player is all picture: its controls and window buttons come only with the pointer, or with a key.
    var pointed by remember { mutableStateOf(false) }
    LaunchedEffect(mini) { pointed = false }
    val chromeVisible = chrome.visible && (!mini || pointed || DesktopInputMode.keyboard)
    val showControls = chromeVisible && p.end == null
    LaunchedEffect(chromeVisible, full) { onControls(chromeVisible && !full) }
    DisposableEffect(Unit) { onDispose { onControls(true) } }

    // PLAY-29: the picture holds focus when a viewing opens, so every key works before anything is clicked.
    LaunchedEffect(p.decision) { withFrameNanos { }; runCatching { surfaceFocus.requestFocus() } }
    LaunchedEffect(p.end != null) { if (p.end != null && menu != "info") menu = null }
    // What a Cast device had paused comes back paused.
    LaunchedEffect(p.ready, p.item.id) { if (p.ready && c.casting?.host?.consumeStartPaused(p.item.id) == true) c.togetherPlayback.enginePlaying(false) }
    LaunchedEffect(menu == "info") { c.playbackInformationOpen(menu == "info") }
    DisposableEffect(c) { onDispose { c.playbackInformationOpen(false) } }
    LaunchedEffect(state.sleep.asleep) { if (state.sleep.asleep) menu = null }
    val current by rememberUpdatedState(p)
    val currentMenu by rememberUpdatedState(menu)
    val asleep by rememberUpdatedState(state.sleep.asleep)
    val currentFullscreen by rememberUpdatedState(fullscreen)
    val steps by rememberUpdatedState(tuning)
    val probed = LocalProbed.current
    DisposableEffect(c) {
        val handler = handler@{ e: KeyEvent, help: () -> Unit ->
            if (asleep) { c.wakePlayer(); return@handler true }
            val open = currentMenu
            if (e.key == Key.Escape) {
                if (open == null) return@handler false
                menu = null
                return@handler true
            }
            if (open != null) return@handler false
            val focused = DesktopUiProbe.focus.entries.firstOrNull { it.value }?.key?.takeUnless { it == "player-surface" }
            val plain = !e.isCtrlPressed && !e.isAltPressed && !e.isMetaPressed
            if (plain && focused == null && current.end == null && (e.key == Key.Tab || e.key == Key.Enter || e.key == Key.NumPadEnter)) {
                chrome.wake(focusOn = "pause")
                return@handler true
            }
            if (focused != null && !chrome.visible) chrome.wake()
            // The seek bar keeps the picture's own keys: Left and Right go by the viewer's steps, Space plays or pauses.
            val onSeek = focused == "seek" && e.key != Key.DirectionUp && e.key != Key.DirectionDown
            val action = playerKeyAction(e.key, e.utf16CodePoint, e.isShiftPressed, e.isCtrlPressed, e.isAltPressed, e.isMetaPressed, focused != null && !onSeek)
            if (action == null) { if (focused != null) chrome.wake(); return@handler false }
            // After the end only the window-level keys apply; the card's buttons own the rest.
            if (current.end != null && action != PlayerKey.Fullscreen && action != PlayerKey.Help) return@handler false
            when (action) {
                PlayerKey.Slower, PlayerKey.Faster -> if (!current.isLiveChannel) {
                    c.stepSpeed(if (action == PlayerKey.Slower) -1 else 1)
                    val applied = c.state.value.playback?.extras
                    say(applied?.speedMessage ?: PlaybackSpeeds.label(applied?.speed ?: 1f))
                }
                PlayerKey.Toggle -> { c.playerToggle(); chrome.wake() }
                PlayerKey.Back, PlayerKey.Forward -> {
                    val delta = if (action == PlayerKey.Back) -steps.skipBackMs / 1000.0 else steps.skipForwardMs / 1000.0
                    c.seekBy(delta)
                    val target = (current.positionSeconds + delta).coerceAtLeast(0.0)
                    say(chapterAt(current.extras.chapters, (target * 1000).toLong())?.name?.takeIf(String::isNotBlank))
                    chrome.wake()
                }
                PlayerKey.Fullscreen -> currentFullscreen()
                PlayerKey.Help -> help()
                // Opened from the film, so it closes back to the film; Options never was in between.
                PlayerKey.Info -> if (current.ready) { chrome.wake(); if (menu == null && focused == null) clickedOpen = true; menu = "info" }
                PlayerKey.Mute -> { c.toggleMute(); say(volumeWords(c)) }
                PlayerKey.VolumeUp, PlayerKey.VolumeDown -> { c.changeVolume(if (action == PlayerKey.VolumeUp) 5 else -5); say(volumeWords(c)) }
            }
            true
        }
        if (probed) PlayerKeyboard.handler = handler
        onDispose { if (PlayerKeyboard.handler === handler) PlayerKeyboard.handler = null }
    }

    CompositionLocalProvider(LocalModalOpen provides (LocalModalOpen.current || menu == "subtitle-download"), LocalContentColor provides Color.White) {
        BoxWithConstraints(
            Modifier.fillMaxSize().subtitleDrop(c).background(if (opened && overFilm) TouchableGlass else Color.Black)
                .then(if (chrome.visible || !opened) Modifier else Modifier.pointerHoverIcon(NoCursor, overrideDescendants = true))
                .pointerInput(Unit) {
                    var last: Offset? = null
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val at = event.changes.firstOrNull()?.position ?: continue
                            // Layout under a resting pointer also reports a move; only a real one counts.
                            if ((event.type == PointerEventType.Move || event.type == PointerEventType.Enter) && at != last || event.type == PointerEventType.Press || event.type == PointerEventType.Scroll) { chrome.wake(); pointed = true }
                            if (event.type == PointerEventType.Exit) pointed = false
                            last = at
                        }
                    }
                }
        ) {
            val wide = maxWidth
            val edge = (wide * .024f).coerceIn(16.dp, 32.dp)
            Box(
                Modifier.fillMaxSize().probe("player-surface").focusRequester(surfaceFocus).focusable()
                    .pictureClicks(onPress = { runCatching { surfaceFocus.requestFocus() } }, onClick = { if (currentMenu == "strip") menu = null else if (current.end == null && current.ready) c.playerToggle() }, onHold = { on -> (currentMenu == null && c.holdFast(on)).also { fast = on && it } }, onDoubleClick = { currentFullscreen() })
                    .semantics { contentDescription = tr("Video: {value}", "value" to p.item.name) }
            )
            // The film stands still because more of it has to come. A moment of that is nothing to speak of.
            var stalled by remember { mutableStateOf(false) }
            LaunchedEffect(p.ready && p.buffering && !p.paused) { stalled = false; if (p.ready && p.buffering && !p.paused) { delay(700); stalled = true } }
            if ((!p.ready && opened || stalled) && p.end == null && state.error == null) Column(
                // Over a picture that may be as bright as the words, they bring their own dark ground.
                Modifier.align(Alignment.Center).then(if (p.waiting != null) Modifier.background(Color.Black.copy(alpha = .56f), RoundedCornerShape(20.dp)).padding(horizontal = 28.dp, vertical = 22.dp) else Modifier),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
                CircularProgressIndicator(Modifier.size(56.dp), color = Color.White)
                p.waiting?.let { Text(it, Modifier.widthIn(max = 420.dp).evenLines().semantics { liveRegion = LiveRegionMode.Polite }, textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.bodyLarge.copy(shadow = Shadow(Color.Black, Offset(0f, 1f), 12f))) }
                // It goes on by itself; whoever would rather do something about it can.
                var long by remember { mutableStateOf(false) }
                LaunchedEffect(p.waiting != null) { long = false; if (p.waiting != null) { delay(10_000); long = true } }
                if (long && !mini) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button({ c.retryPlayback(stuck = true) }, Modifier.controlFocus().heightIn(min = 44.dp).probe("wait-retry")) { Text(tr("Try again")) }
                    if (p.offersQuality()) QuietButton(tr("Quality"), "wait-quality") { menu = "quality" }
                    QuietButton(tr("Go back"), "wait-back", c::stopPlayback)
                }
            }
            var barHeight by remember { mutableStateOf(0) }
            var stripHeight by remember { mutableStateOf(0) }
            val beside = c.stripOf(p)
            val stripOpen = menu == "strip" && beside != null && !mini
            // The subtitles and Skip intro stand above whatever lies over the foot of the picture.
            val foot = if (stripOpen) stripHeight else barHeight
            LaunchedEffect(p.decision, p.ready, showControls, stripOpen, foot, constraints.maxHeight) {
                if (p.ready) c.subtitleLift(if ((showControls || stripOpen) && !mini) foot.toDouble() / constraints.maxHeight.coerceAtLeast(1) else 0.0)
            }
            // A message stands in the middle of the picture; the bar under it stays where it is, without play and skip behind it.
            val failed = state.error != null
            if (failed) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .6f)))
            if (beside == null && menu == "strip") SideEffect { menu = null }
            Fade(stripOpen, Modifier.fillMaxSize()) {
                val account = state.account
                if (beside != null && account != null) DesktopPlayerStrip(beside, p, account, c, wide, Modifier.align(Alignment.BottomCenter).onSizeChanged { stripHeight = it.height }) { menu = null; chrome.wake(if (DesktopInputMode.keyboard) "strip-open" else null) }
            }
            Fade(showControls && opened && !(failed && mini) && !stripOpen, Modifier.fillMaxSize()) {
                if (mini) MiniControls(p, c) { onMini?.invoke() } else {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .18f)))
                    if (full && state.settings.look.clock) LocalWindowEdges.current.buttons.let { HomeClock(Modifier.align(Alignment.TopEnd).padding(top = if (it > 0.dp) 8.dp else 20.dp, end = maxOf(it, edge))) }
                    if (p.ready && !failed && !stalled) Transport(p, c, tuning, Modifier.align(Alignment.Center)) { overControls = it }
                    PlayerBar(p, state, c, menu, { if (menu == null) clickedOpen = !DesktopInputMode.keyboard; menu = it }, fullscreen, if (full) null else onMini, full, openHelp, wide, edge,
                        Modifier.align(Alignment.BottomCenter).onSizeChanged { barHeight = it.height }) { overControls = it }
                }
            }
            if (!mini) {
                val clear = if (showControls && opened || stripOpen) with(LocalDensity.current) { foot.toDp() } else edge
                Column(Modifier.align(Alignment.BottomEnd).padding(end = edge, bottom = clear + 8.dp).widthIn(max = 440.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (opened && p.end == null) {
                        p.notice?.takeIf { menu != "info" }?.let { ConversionMessage(it) }
                        CreditsCard(p, c)
                        SkipSegmentButton(p, c, state.settings.preferences().segmentModes)
                    }
                }
                Fade(flash != null || fast, Modifier.align(Alignment.TopCenter).padding(top = 56.dp)) {
                    var words by remember { mutableStateOf("") }
                    val said = if (fast) PlaybackSpeeds.label(HELD_SPEED) else flash
                    SideEffect { said?.let { words = it } }
                    Text(said ?: words, Modifier.widthIn(max = 560.dp).background(Color.Black.copy(alpha = .66f), RoundedCornerShape(24.dp)).padding(horizontal = 20.dp, vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.titleMedium)
                }
            }
            p.end?.let { end ->
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .6f)), contentAlignment = Alignment.Center) { EndCard(p, end, c) }
            }
            Fade(!opened && p.end == null && state.error == null, Modifier.fillMaxSize()) { PlayerOpening(state.account, p.item, p.waiting ?: state.opening, mini, c, state.openingAt, state.openingWaited) }
            state.error?.let { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { PlayerProblem(it, c, if (opened && !mini && p.offersQuality()) ({ menu = "quality" }) else null) } }
            strip(chromeVisible && !full)
            if (menu == "subtitle-download") DesktopSubtitleDownloadDialog(c) { menu = null; chrome.wake() }
            if (state.sleep.asleep) Column(
                // For translators: wakes the player after the sleep timer dimmed the screen.
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = .94f)).clickable(onClickLabel = tr("Wake")) { c.wakePlayer() },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)
            ) {
                Text(tr("Sleep timer"), style = MaterialTheme.typography.headlineSmall)
                Text(tr("Press any key or click to go on watching."), color = Quiet)
            }
        }
    }
}

private fun volumeWords(c: DesktopController) = if (c.state.value.playback?.muted == true) tr("Muted") else tr("Volume {n}%", "n" to c.state.value.settings.volume)

@Composable
private fun Fade(visible: Boolean, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) =
    AnimatedVisibility(visible, modifier, enter = fadeIn(moving(140)), exit = fadeOut(moving(260))) { Box(Modifier.fillMaxSize(), content = content) }

private const val HOLD_MS = 500L

/**
 * A click acts at once and a second one soon after undoes it and fills the screen. Dragging the window by its picture
 * isn't a click. Held where it is for half a second, it is a hold until it's let go, and no click either.
 */
private fun Modifier.pictureClicks(onPress: () -> Unit, onClick: () -> Unit, onHold: (Boolean) -> Boolean, onDoubleClick: () -> Unit): Modifier = pointerInput(Unit) {
    var before = 0L
    fun pointer() = runCatching { java.awt.MouseInfo.getPointerInfo()?.location }.getOrNull()
    awaitEachGesture {
        awaitFirstDown()
        val primary = currentEvent.buttons.isPrimaryPressed
        val from = pointer()
        onPress()
        var over = false
        val soon = withTimeoutOrNull(HOLD_MS) { waitForUpOrCancellation().also { over = true } }
        if (!over && primary && pointer().let { from == null || it == null || from.distance(it) <= 6 } && onHold(true)) {
            try { waitForUpOrCancellation() } finally { onHold(false) }
            return@awaitEachGesture
        }
        val up = (if (over) soon else waitForUpOrCancellation()) ?: return@awaitEachGesture
        val to = pointer()
        if (!primary || from != null && to != null && from.distance(to) > 6) return@awaitEachGesture
        onClick()
        if (up.uptimeMillis - before < viewConfiguration.doubleTapTimeoutMillis) { before = 0; onDoubleClick() } else before = up.uptimeMillis
    }
}

/** Tells the page when the pointer rests on a control, so the controls stay. */
@Composable
private fun Modifier.staysWhileOver(over: (Boolean) -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    LaunchedEffect(hovered) { over(hovered) }
    DisposableEffect(Unit) { onDispose { over(false) } }
    return hoverable(source)
}

/** Back, Play, Forward and Next over the middle of the picture. */
@Composable
private fun Transport(p: DesktopPlaybackState, c: DesktopController, tuning: PlaybackTuning, modifier: Modifier, over: (Boolean) -> Unit) {
    val canSeek = !p.isLiveChannel || p.canTimeShift()
    val canPause = !p.isLiveChannel || p.liveWindow?.canTimeShift == true
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val gap = (maxWidth * .03f).coerceIn(20.dp, 40.dp)
        // Tab comes in at Play, the one most wanted, and then takes the two beside it from the left.
        val play = remember { FocusRequester() }; val back = remember { FocusRequester() }; val forward = remember { FocusRequester() }
        Row(Modifier.staysWhileOver(over), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
            // Next stands to the right of the three; an equal space on the left keeps Play in the middle.
            if (p.nextEpisode != null) Spacer(Modifier.size(56.dp))
            // For translators: a player button that jumps back in the video.
            RoundControl(trn((tuning.skipBackMs / 1000).toInt(), "Back {n} second", "Back {n} seconds"), "seek-back", canSeek, Modifier.focusRequester(back).focusProperties { previous = play; next = forward }, { c.seekBy(-tuning.skipBackMs / 1000.0) }) { LiveSeekMark(false, (tuning.skipBackMs / 1000).toInt(), live = false, scale = 1.06f) }
            val toggle = if (p.paused) {
                // For translators: the button that starts a film or episode.
                tr("Play")
            } else {
                tr("Pause")
            }
            DesktopTooltip(toggle, above = true) {
                FilledIconButton(c::playerToggle, Modifier.focusRequester(play).focusProperties { if (canSeek) next = back }.controlFocus(CircleShape).size(72.dp).probe("pause"), enabled = canPause) {
                    Icon(playerActionIcon(if (p.paused) "play" else "pause"), toggle, Modifier.size(33.dp))
                }
            }
            // For translators: a player button that jumps ahead in the video.
            RoundControl(trn((tuning.skipForwardMs / 1000).toInt(), "Forward {n} second", "Forward {n} seconds"), "seek-forward", canSeek, Modifier.focusRequester(forward).focusProperties { previous = back }, { c.seekBy(tuning.skipForwardMs / 1000.0) }) { LiveSeekMark(true, (tuning.skipForwardMs / 1000).toInt(), live = false, scale = 1.06f) }
            p.nextEpisode?.let { next ->
                val label = listOfNotNull(if (next.type == "Episode") tr("Next episode") else tr("Next title"), episodeCode(next), next.name).joinToString(" · ")
                RoundControl(label, "next-episode", true, Modifier, c::nextEpisode) { Icon(playerActionIcon("next"), null, Modifier.size(25.dp)) }
            }
        }
    }
}

@Composable
private fun RoundControl(label: String, tag: String, enabled: Boolean, focus: Modifier, onClick: () -> Unit, mark: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    DesktopTooltip(label, above = true) {
        IconButton(onClick, focus.controlFocus(CircleShape).size(56.dp).background(Color.Black.copy(alpha = if (hovered && enabled) .72f else .46f), CircleShape).probe(tag).semantics { contentDescription = label },
            enabled = enabled, interactionSource = source, colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White, disabledContentColor = Color.White.copy(alpha = .38f)), content = mark)
    }
}

/** The title, the seek bar and one row of buttons, on a shade that starts just above them. */
@Composable
private fun PlayerBar(
    p: DesktopPlaybackState, state: DesktopState, c: DesktopController, menu: String?, show: (String?) -> Unit, fullscreen: () -> Unit, mini: (() -> Unit)?, full: Boolean,
    openHelp: () -> Unit, wide: Dp, edge: Dp, modifier: Modifier, over: (Boolean) -> Unit
) {
    val shade = with(LocalDensity.current) { 80.dp.toPx() }
    Column(
        modifier.fillMaxWidth().background(Brush.verticalGradient(0f to Color.Transparent, .34f to BarInk.copy(alpha = .64f), 1f to BarInk.copy(alpha = .9f), startY = 0f, endY = shade * 2.6f))
            .padding(top = 28.dp).staysWhileOver(over).padding(start = edge, end = edge, bottom = 10.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            DesktopTooltip(tr("Back"), above = true) {
                IconButton(c::stopPlayback, Modifier.offset(x = (-12).dp).controlFocus(CircleShape).size(48.dp).probe("stop")) { Icon(touchActionIcon("back"), tr("Leave the player"), Modifier.size(24.dp)) }
            }
            val now = System.currentTimeMillis()
            val program = if (p.isLiveChannel) livePlayerProgram(p.liveChannel, now) else null
            val (title, line) = when {
                p.isLiveChannel -> (program?.name ?: p.item.name) to p.liveChannel?.let { channel -> listOfNotNull(channel.number, channel.name, program?.let { liveRange(it.startDate, it.endDate) }).joinToString(" · ") }
                p.item.type == "Episode" && !p.item.seriesName.isNullOrBlank() -> p.item.seriesName!! to listOfNotNull(episodeCode(p.item), p.item.name).joinToString(" · ")
                else -> p.item.name to null
            }
            Column(Modifier.weight(1f).offset(x = (-8).dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                line?.takeIf(String::isNotBlank)?.let { Text(it, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 22.sp), color = Color.White.copy(alpha = .84f), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            DesktopSyncChip(c) // SYN-08, shown only while in a group.
            Column(Modifier.align(Alignment.Bottom).padding(start = 12.dp, bottom = 4.dp), horizontalAlignment = Alignment.End) {
                val small = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum")
                state.sleep.caption(System.nanoTime() / 1_000_000, p.item.type == "Movie")?.let { Text(it, style = small, color = Quiet, maxLines = 1) }
                // For translators: how much of a film or episode is still to play: "1h 53m left".
                if (!p.isLiveChannel) listOfNotNull(runtimeLabel(((p.durationSeconds - p.positionSeconds) * 10_000_000).toLong()).takeIf(String::isNotBlank)?.let { tr("{time} left", "time" to it) },
                    endsAtText((p.positionSeconds * 1000).toLong(), (p.durationSeconds * 1000).toLong(), p.extras.speed.toDouble())).joinToString(" · ").takeIf(String::isNotEmpty)?.let { Text(it, style = small, color = Quiet, maxLines = 1) }
            }
        }
        if (p.isLiveChannel) DesktopLiveTimeline(p, c)
        else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val figures = MaterialTheme.typography.bodyMedium.clock().copy(fontWeight = FontWeight.Medium)
            Text(clock(p.positionSeconds), style = figures)
            SeekBar(p, c, Modifier.weight(1f))
        }
        val words = wide / LocalDensity.current.fontScale >= 460.dp
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (p.audioTracks.isNotEmpty() || p.subtitleTracks.isNotEmpty() || !p.isLiveChannel) Box(Modifier.offset(x = (-12).dp)) {
                val opener = remember { FocusRequester() }
                BarButton(tr("Audio & subtitles"), AudioSubtitlesIcon, "tracks", words, opener) { show("tracks") }
                TracksSheet(menu == "tracks", p, c, opener, wide, { show(null) }) { show("subtitle-download") }
            }
            Box(Modifier.offset(x = (-12).dp)) {
                val opener = remember { FocusRequester() }
                BarButton(tr("Options"), playerActionIcon("options"), "options", words, opener) { show("options") }
                OptionsSheet(menu.takeIf { it in OPTION_PAGES }, p, state, c, opener, show, mini, openHelp)
            }
            c.stripOf(p)?.let { beside ->
                val opener = remember { FocusRequester() }
                Box(Modifier.offset(x = (-12).dp).widthIn(max = 260.dp)) { BarButton(c.stripName(beside), if (beside == app.pictureshow.core.PlayerStrip.Episodes) tvIcon("shows") else touchActionIcon("list"), "strip-open", words && wide / LocalDensity.current.fontScale >= 640.dp, opener) { show("strip") } }
            }
            Spacer(Modifier.weight(1f))
            Box { DesktopFilmPlayOn(c, menu == "play-on") { show(if (it) "play-on" else null) } }
            VolumeControl(p, state.settings.volume, c)
            val screenLabel = if (full) tr("Exit full screen") else tr("Full screen")
            DesktopTooltip(screenLabel, above = true) {
                IconButton(fullscreen, Modifier.offset(x = 12.dp).controlFocus(CircleShape).size(48.dp).probe("player-fullscreen")) {
                    Icon(if (full) DesktopGlyph.ExitFullscreen else DesktopGlyph.EnterFullscreen, screenLabel, Modifier.size(24.dp))
                }
            }
        }
    }
}

@Composable
private fun BarButton(label: String, icon: ImageVector, tag: String, words: Boolean, opener: FocusRequester, onClick: () -> Unit) {
    val button: @Composable () -> Unit = {
        Row(
            Modifier.focusRequester(opener).controlFocus(CircleShape).probe(tag).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 12.dp)
                .semantics { if (!words) contentDescription = label },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(icon, null, Modifier.size(24.dp))
            if (words) Text(label, style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp), maxLines = 1)
        }
    }
    if (words) button() else DesktopTooltip(label, above = true, content = button)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VolumeControl(p: DesktopPlaybackState, volume: Int, c: DesktopController) {
    val shown = if (p.muted) 0 else volume
    Row(verticalAlignment = Alignment.CenterVertically) {
        val muteLabel = if (p.muted) tr("Unmute") else tr("Mute")
        DesktopTooltip(muteLabel, above = true) {
            IconButton(c::toggleMute, Modifier.controlFocus(CircleShape).size(48.dp).probe("mute")) {
                Icon(if (shown == 0) DesktopGlyph.VolumeOff else playerActionIcon("audio"), muteLabel, Modifier.size(24.dp))
            }
        }
        val source = remember { MutableInteractionSource() }
        Slider(shown.toFloat(), { value -> if (p.muted) c.toggleMute(); c.changeVolume(value.toInt() - c.state.value.settings.volume) },
            Modifier.width(104.dp).controlFocus(CircleShape).probe("volume").semantics { contentDescription = tr("Volume") }, valueRange = 0f..100f, interactionSource = source,
            thumb = { VolumeThumb() }, track = { VolumeTrack(shown) })
    }
}

@Composable
internal fun VolumeThumb() = Box(Modifier.size(14.dp).background(Color.White, CircleShape))
@Composable
internal fun VolumeTrack(volume: Int) = Bar(volume / 100f, Color.White, 4.dp)

/** The seek bar's handle: a white dot, ringed when the keyboard is on it. */
@Composable
internal fun SeekThumb(ringed: Boolean, held: Boolean) =
    if (ringed) Box(Modifier.size(24.dp).background(PlayerLook.knob, CircleShape).padding(3.dp).background(BarInk, CircleShape).padding(3.dp).background(PlayerLook.knob, CircleShape))
    else Box(Modifier.size(if (held) WideLook.seekKnob else 12.dp).background(PlayerLook.knob, CircleShape))

/** What was played in amber, what has arrived, and the rest; a chapter begins behind a small gap. */
@Composable
internal fun SeekTrack(fraction: Float, chapters: List<Float> = emptyList(), loaded: Float = 0f, held: Boolean = false) {
    val tall by animateDpAsState(if (held) WideLook.seekBarActive else WideLook.seekBar, moving(Motion.hover))
    Canvas(Modifier.fillMaxWidth().height(WideLook.seekBarActive)) {
        val top = (size.height - tall.toPx()) / 2
        val gap = WideLook.chapterGap.toPx()
        val starts = listOf(0f) + chapters
        // Gaps closer than this would make the line a row of dots.
        val parts = if ((starts + 1f).zipWithNext { a, b -> b - a }.any { it * size.width < WideLook.chapterMinimum.toPx() }) listOf(0f to 1f) else (starts + 1f).zipWithNext()
        parts.forEachIndexed { i, (from, to) ->
            val left = size.width * from + if (i > 0) gap / 2 else 0f
            val right = size.width * to - if (i < parts.lastIndex) gap / 2 else 0f
            fun line(until: Float, color: Color) {
                val end = minOf(right, size.width * until.coerceIn(0f, 1f))
                if (end > left) drawRoundRect(color, Offset(left, top), Size(end - left, tall.toPx()), CornerRadius(minOf(tall.toPx(), end - left) / 2))
            }
            line(1f, PlayerLook.rest); line(loaded, PlayerLook.loaded); line(fraction, PlayerLook.played)
        }
    }
}

/** A plain rounded line with its filled part. */
@Composable
private fun Bar(fraction: Float, fill: Color, height: Dp, modifier: Modifier = Modifier) = Canvas(modifier.fillMaxWidth().height(height)) {
    val round = CornerRadius(size.height / 2)
    drawRoundRect(PlayerLook.rest, cornerRadius = round)
    if (fraction > 0f) drawRoundRect(fill, size = Size(size.width * fraction.coerceIn(0f, 1f), size.height), cornerRadius = round)
}

/** The seek bar with the picture and time of the place under the pointer. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeekBar(p: DesktopPlaybackState, c: DesktopController, modifier: Modifier) {
    val source = remember { MutableInteractionSource() }
    val dragged by source.collectIsDraggedAsState()
    val focused by source.collectIsFocusedAsState()
    var hoverX by remember { mutableStateOf<Float?>(null) }
    var width by remember { mutableStateOf(0) }
    val duration = p.durationSeconds.coerceAtLeast(1.0)
    val focus = LocalFocusManager.current
    val ticks = remember(p.extras.chapters, duration) { p.extras.chapters.map { (it.startMs / 1000.0 / duration).toFloat() }.filter { it > .002f && it < .998f } }
    Box(modifier.onSizeChanged { width = it.width }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                when (event.type) {
                    PointerEventType.Exit -> hoverX = null
                    PointerEventType.Enter, PointerEventType.Move -> hoverX = event.changes.firstOrNull()?.position?.x
                }
            }
        }
    }) {
        val round = focused && DesktopInputMode.keyboard
        Slider(p.positionSeconds.toFloat().coerceIn(0f, duration.toFloat()), { c.seek(it.toDouble()) },
            Modifier.fillMaxWidth().height(44.dp).onPreviewKeyEvent { e ->
                // Up and Down leave the bar; without this they would move the film by minutes.
                val away = when (e.key) { Key.DirectionUp -> FocusDirection.Up; Key.DirectionDown -> FocusDirection.Down; else -> return@onPreviewKeyEvent false }
                if (e.type == KeyEventType.KeyDown) focus.moveFocus(away)
                true
            }.probe("seek").semantics {
                contentDescription = tr("Playback position")
                // For translators: read out for the place in a video, "1:02:03 of 2:10:00".
                stateDescription = tr("{position} of {total}", "position" to clock(p.positionSeconds), "total" to clock(p.durationSeconds))
            },
            valueRange = 0f..duration.toFloat(), interactionSource = source,
            thumb = { SeekThumb(round, hoverX != null || dragged) },
            track = { SeekTrack((p.positionSeconds / duration).toFloat(), ticks, (p.loadedSeconds / duration).toFloat(), round || hoverX != null || dragged) })
        val x = hoverX
        if (x != null && width > 0 && p.durationSeconds > 0) SeekPreview(p, c, (x / width).coerceIn(0f, 1f), x, width)
    }
}

internal const val MINI_MIN = 240

/**
 * The mini player's window, in the picture's own shape so no black shows. A first one covers about the same area whatever
 * the shape. Once the viewer has dragged an edge ([now], from [before]), the side they changed stays.
 */
internal fun miniWindowSize(aspect: Float, now: java.awt.Dimension? = null, before: java.awt.Dimension? = null): java.awt.Dimension {
    val shape = aspect.coerceIn(.4f, 3f)
    val width = when {
        now == null -> kotlin.math.sqrt(153_000f * shape)
        before != null && now.width == before.width && now.height != before.height -> now.height * shape
        else -> now.width.toFloat()
    }.coerceIn(MINI_MIN.toFloat(), 1600f).roundToInt()
    return java.awt.Dimension(width, (width / shape).roundToInt())
}

/** A small player over other windows: the picture, Play, and the way back. */
@Composable
private fun BoxScope.MiniControls(p: DesktopPlaybackState, c: DesktopController, restore: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .3f)))
    FilledIconButton(c::playerToggle, Modifier.align(Alignment.Center).controlFocus(CircleShape).size(56.dp).probe("mini-toggle")) {
        Icon(playerActionIcon(if (p.paused) "play" else "pause"), if (p.paused) tr("Play") else tr("Pause"), Modifier.size(26.dp))
    }
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, BarInk.copy(alpha = .85f)))).padding(start = 16.dp, end = 8.dp, top = 20.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(p.item.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val restoreLabel = tr("Back to the full window")
            DesktopTooltip(restoreLabel, above = true) {
                IconButton(restore, Modifier.controlFocus(CircleShape).probe("mini-restore")) { Icon(DesktopGlyph.EnterFullscreen, restoreLabel, Modifier.size(20.dp)) }
            }
        }
        if (p.durationSeconds > 0) Bar((p.positionSeconds / p.durationSeconds).toFloat(), PlayerLook.played, 3.dp, modifier = Modifier.padding(end = 8.dp, bottom = 8.dp))
    }
}

/** What a panel over the picture looks like: messages, Up next, and the end of a title. */
@Composable
internal fun PlayerPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Surface(
    modifier, shape = RoundedCornerShape(20.dp), color = SheetColor.copy(alpha = .94f), contentColor = Color.White
) { Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content) }

@Composable
private fun ConversionMessage(notice: ConversionNotice) = PlayerPanel(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
    Text(notice.title, style = MaterialTheme.typography.titleMedium)
    Text(sentences(listOf(notice.reason, notice.fix)), style = MaterialTheme.typography.bodyMedium, color = Quiet)
}

/** Something stopped the film: why, and the way back. */
/** PLAY-66: a stream from the server can be asked for smaller; a channel and a download can't. */
private fun DesktopPlaybackState.offersQuality() = !isLiveChannel && decision.localFile() == null

@Composable
private fun PlayerProblem(message: String, c: DesktopController, onQuality: (() -> Unit)? = null) {
    LaunchedEffect(message) { withFrameNanos { }; withFrameNanos { }; runCatching { DesktopUiProbe.requestFocus["player-problem-retry"]?.requestFocus() } }
    PlayerPanel(Modifier.width(440.dp)) {
        Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, style = MaterialTheme.typography.bodyLarge)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(c::retryPlayback, Modifier.controlFocus().heightIn(min = 44.dp).probe("player-problem-retry")) { Text(tr("Try again")) }
            onQuality?.let { QuietButton(tr("Quality"), "player-problem-quality", it) }
            QuietButton(tr("Back to title"), "player-problem-back", c::stopPlayback)
        }
    }
}

/** PLAY-17 after a genuine end: Up next with Play now and a countdown, or Finished with Back to title and Replay. */
@Composable
internal fun EndCard(p: DesktopPlaybackState, end: DesktopEndCard, c: DesktopController) {
    if (end.stillWatching) { StillWatchingCard(end, c); return }
    val next = end.next
    val primary = if (next != null) "end-play-now" else "end-back"
    LaunchedEffect(next?.id) { withFrameNanos { }; DesktopUiProbe.requestFocus[primary]?.let { runCatching { it.requestFocus() } } }
    PlayerPanel(Modifier.width(440.dp).probe("end-card")) {
        if (next != null) {
            if (end.secondsLeft != null) {
                // For translators: seconds until the next episode starts automatically.
                val countdown = tr("Playing in {n} s", "n" to end.secondsLeft)
                Text((if (next.type == "Episode") tr("Next episode") else tr("Next title")) + " · $countdown", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.labelLarge, color = Quiet)
                Text(nextLine(next), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            } else {
                Text(tr("{title} finished", "title" to p.item.name), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(tr("Next: {title}", "title" to nextLine(next)), style = MaterialTheme.typography.bodyLarge, color = Quiet)
            }
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(c::nextEpisode, Modifier.controlFocus().heightIn(min = 44.dp).probe("end-play-now")) { Icon(playerActionIcon("play"), null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(if (end.secondsLeft != null) tr("Play now") else trIn("the next episode", "Play next")) }
                if (end.secondsLeft != null) QuietButton(tr("Cancel"), "end-cancel", c::cancelEndCountdown) else QuietButton(tr("Back to title"), "end-back", c::stopPlayback)
            }
        } else {
            // For translators: heading on the card shown after a video ends.
            Text(tr("Finished"), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.labelLarge, color = Quiet)
            Text(p.item.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(c::stopPlayback, Modifier.controlFocus().heightIn(min = 44.dp).probe("end-back")) { Text(tr("Back to title")) }
                QuietButton(tr("Watch again"), "end-replay", c::replay)
            }
        }
    }
}

internal fun nextLine(next: MediaItem): String = listOfNotNull(episodeLabel(next).takeIf { next.type == "Episode" }, next.name).joinToString(" · ")

/** The second choice beside a filled button. */
@Composable
internal fun QuietButton(label: String, tag: String, onClick: () -> Unit) = Button(
    onClick, Modifier.controlFocus().heightIn(min = 44.dp).probe(tag),
    colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = .12f), contentColor = MaterialTheme.colorScheme.onSurface)
) { Text(label) }

internal fun clock(seconds:Double):String { val s=seconds.toLong().coerceAtLeast(0); return if(s>=3600) "%d:%02d:%02d".format(s/3600,s/60%60,s%60) else "%d:%02d".format(s/60,s%60) }
