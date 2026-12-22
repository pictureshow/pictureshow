/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)


package app.pictureshow.desktop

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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlin.math.roundToInt
import java.util.concurrent.ConcurrentHashMap
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween

/** PLAY-29 on desktop: what a key press in the player means. Pure, so the rules are unit-tested. */
internal enum class PlayerKey { Toggle, Back, Forward, Fullscreen, Mute, VolumeUp, VolumeDown, Help, Info, Slower, Faster }

/**
 * Space/K play or pause, Left/Right and J/L seek 10 s, Up/Down change volume, F full screen, M mute, ? the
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
internal val PLAYER_SHORTCUT_ROWS: List<Pair<String, String>> = listOf(
    "Space / K" to "Play or pause",
    "← → / J L" to "Back or forward 10 seconds",
    "↑ ↓" to "Volume up or down",
    "M" to "Mute or unmute",
    "[ / ]" to "Slower or faster",
    "I" to "Playback info",
    "F" to "Fullscreen",
    "Esc" to "Close a menu, leave full screen, then leave the player",
    "?" to "Keyboard shortcuts"
)

/**
 * The window's key handler calls [handle] on the Player route before its own Escape rules. While a player page is
 * composed it owns the player keys; otherwise nothing is consumed.
 */
internal object PlayerKeyboard {
    @Volatile internal var handler: ((KeyEvent, () -> Unit) -> Boolean)? = null
    fun handle(e: KeyEvent, openHelp: () -> Unit): Boolean = e.type == KeyEventType.KeyDown && (handler?.invoke(e, openHelp) ?: false)
}

@Composable
fun PlayerPage(state: DesktopState, c: DesktopController, fullscreen: () -> Unit, mini: Boolean = false, onMini: () -> Unit = {}, full: Boolean = false) {
    val p = state.playback ?: return
    var playerBottom by remember(p.decision) { mutableStateOf(0.0) }
    var videoTop by remember(p.decision) { mutableStateOf(0.0) }
    var videoBottom by remember(p.decision) { mutableStateOf(0.0) }
    LaunchedEffect(p.decision, playerBottom, videoTop, videoBottom) {
        if (playerBottom > 0.0 && videoBottom > videoTop) c.videoViewport(videoTop / playerBottom, (playerBottom - videoBottom) / playerBottom)
    }
    // PLAY-63: the picture moves between the whole frame and the band in 450 ms; mpv is told each step.
    val zoomProgress by animateFloatAsState(if (p.zoom.zoomed) 1f else 0f, tween(PICTURE_ZOOM_MILLIS, easing = FastOutSlowInEasing), label = "picture-zoom")
    LaunchedEffect(p.decision, p.ready, p.zoom.band, p.zoom.zoomed, zoomProgress) { if (p.ready) c.pictureZoom(p.zoom.band, zoomProgress, p.zoom.zoomed) }
    val surfaceFocus = remember { FocusRequester() }
    var menu by remember { mutableStateOf<String?>(null) }
    var infoOpener by remember { mutableStateOf("playback-info") }
    var restoreInfoFocus by remember { mutableStateOf(false) }
    fun closeInfo() { menu = null; restoreInfoFocus = true }
    LaunchedEffect(menu, restoreInfoFocus) {
        if (menu == null && restoreInfoFocus) {
            withFrameNanos { }
            runCatching { if (infoOpener == "surface") surfaceFocus.requestFocus() else DesktopUiProbe.requestFocus[infoOpener]?.requestFocus() }
            restoreInfoFocus = false
        }
    }

    var flash by remember { mutableStateOf<String?>(null) }
    var flashSerial by remember { mutableStateOf(0) }
    LaunchedEffect(flashSerial) { if (flash != null) { delay(1500); flash = null } }
    // PLAY-29: the playback surface holds focus when a viewing opens, so every key works before anything is clicked.
    LaunchedEffect(p.decision) { withFrameNanos { }; runCatching { surfaceFocus.requestFocus() } }
    LaunchedEffect(p.end != null) { if (p.end != null && menu != "info") menu = null }
    LaunchedEffect(menu == "info") { c.playbackInformationOpen(menu == "info") }
    DisposableEffect(c) { onDispose { c.playbackInformationOpen(false) } }
    val current by rememberUpdatedState(p)
    val currentMenu by rememberUpdatedState(menu)
    val currentFullscreen by rememberUpdatedState(fullscreen)
    DisposableEffect(c) {
        PlayerKeyboard.handler = handler@{ e, openHelp ->
            val open = currentMenu
            if (e.key == Key.Escape) {
                if (open == null) return@handler false
                closeInfo()
                return@handler true
            }
            if (open != null) return@handler false
            val controlFocused = DesktopUiProbe.focus.values.any { it }
            val action = playerKeyAction(e.key, e.utf16CodePoint, e.isShiftPressed, e.isCtrlPressed, e.isAltPressed, e.isMetaPressed, controlFocused)
                ?: return@handler false
            // After the end only the window-level keys apply; the card's buttons own the rest.
            if (current.end != null && action != PlayerKey.Fullscreen && action != PlayerKey.Help) return@handler false
            when (action) {
                PlayerKey.Slower, PlayerKey.Faster -> {
                    if (!current.isLiveChannel) {
                        c.stepSpeed(if (action == PlayerKey.Slower) -1 else 1)
                        val applied = c.state.value.playback?.extras
                        flash = applied?.speedMessage ?: PlaybackSpeeds.label(applied?.speed ?: 1f)
                        flashSerial++
                    }
                }
                PlayerKey.Toggle -> c.playerToggle()
                PlayerKey.Back, PlayerKey.Forward -> {
                    val delta = if (action == PlayerKey.Back) -10.0 else 10.0
                    c.seekBy(delta)
                    val target = (current.positionSeconds + delta).coerceAtLeast(0.0)
                    flash = chapterAt(current.extras.chapters, (target * 1000).toLong())?.name?.takeIf(String::isNotBlank)
                    flashSerial++
                }
                PlayerKey.Fullscreen -> currentFullscreen()
                PlayerKey.Help -> openHelp()
                PlayerKey.Info -> {
                    if (!current.ready) return@handler true
                    infoOpener = DesktopUiProbe.focus.entries.firstOrNull { it.value }?.key ?: "surface"
                    menu = "info"
                }
                PlayerKey.Mute -> { c.toggleMute(); flash = if (c.state.value.playback?.muted == true) "Muted" else "Volume ${c.state.value.settings.volume}%"; flashSerial++ }
                PlayerKey.VolumeUp, PlayerKey.VolumeDown -> {
                    c.changeVolume(if (action == PlayerKey.VolumeUp) 5 else -5)
                    flash = if (c.state.value.playback?.muted == true) "Muted" else "Volume ${c.state.value.settings.volume}%"; flashSerial++
                }
            }
            true
        }
        onDispose { PlayerKeyboard.handler = null }
    }
    LaunchedEffect(state.sleep.asleep) { if (state.sleep.asleep) menu = null }
    if (state.sleep.asleep) androidx.compose.ui.window.Dialog(onDismissRequest = c::wakePlayer) {
        Surface(shape = RoundedCornerShape(20.dp), modifier = Modifier.onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown) c.wakePlayer()
            true
        }.clickable { c.wakePlayer() }) { Text("Sleep timer · Wake", Modifier.padding(28.dp)) }
    }
    if (menu == "tracks" || menu == "options") PlayerOptions(menu == "tracks", p, c, state.sleep, ::closeInfo,
        { menu = it }, if (full) null else onMini)
    if (menu == "info") DesktopPlaybackInfoDialog(playbackInfoSections(p, p.extras.qualityMbps ?: state.settings.bitrateMbps), ::closeInfo)
    if (menu == "subtitle-download") DesktopSubtitleDownloadDialog(c, ::closeInfo)
    CompositionLocalProvider(LocalModalOpen provides (LocalModalOpen.current || menu == "info" || menu == "subtitle-download")) {
    Column(Modifier.fillMaxSize().onGloballyPositioned { playerBottom = (it.positionInWindow().y + it.size.height).toDouble() }) {
        Box(Modifier.weight(1f).fillMaxWidth()
            .onGloballyPositioned { videoTop = it.positionInWindow().y.toDouble(); videoBottom = videoTop + it.size.height }
            .focusRequester(surfaceFocus).focusable()
            .pointerInput(Unit) { awaitPointerEventScope { while (true) { if (awaitPointerEvent().type == PointerEventType.Press) runCatching { surfaceFocus.requestFocus() } } } }
            .semantics { contentDescription = "Video: ${p.item.name}" })
        Surface(color=MaterialTheme.colorScheme.surface.copy(alpha=.96f)) {
            val end = p.end
            if (end != null) EndCard(p, end, c) else if (mini) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = c::playerToggle) { Icon(if (p.paused) DesktopGlyph.Play else DesktopGlyph.Pause, "Play or pause") }
                    Text(p.item.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = onMini) { Text("Restore") }
                }
            } else Column(Modifier.fillMaxWidth().padding(20.dp),verticalArrangement=Arrangement.spacedBy(if (p.notice != null) 12.dp else 10.dp)) {
                CreditsCard(p, c)
                p.notice?.takeIf { menu != "info" }?.let { notice ->
                    Column(
                        Modifier.widthIn(max = 720.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(notice.title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                        Text("${notice.reason} ${notice.fix}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (p.isLiveChannel) livePlayerProgram(p.liveChannel, System.currentTimeMillis())?.name ?: p.item.name else p.item.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!p.isLiveChannel) endsAtText((p.positionSeconds * 1000).toLong(), (p.durationSeconds * 1000).toLong(),
                        p.extras.speed.toDouble())?.let { Text(it, Modifier.padding(start = 14.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    state.sleep.caption(System.nanoTime() / 1_000_000, p.item.type == "Movie")?.let { Text(" · $it") }
                    DesktopSyncChip(c) // Stream E: SYN-08, shown only while in a group.
                    val video = p.decision.mediaSource.mediaStreams.firstOrNull { it.type == MediaStreamType.Video }
                    val sourceRange = PlaybackFormatInformation.range(video?.videoRangeType, video?.dvProfile)
                    DesktopTooltip("$sourceRange source · ${PlaybackFormatInformation.display(p.received.transfer, p.received.output)} · Playback info", above = true) {
                    AssistChip(onClick = { infoOpener = "format-badge"; menu = "info" }, border = null,
                        colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        label = { Text(if (sourceRange == "Not reported") PlaybackInformation.codec(video?.codec) else sourceRange, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.padding(horizontal = 8.dp).widthIn(max = 240.dp).controlFocus().probe("format-badge").semantics { contentDescription = "Source format: $sourceRange. Open Playback info" })
                    }
                    SkipSegmentButton(p, c, state.settings.preferences().segmentModes)
                    flash?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
                }
                if (p.isLiveChannel) {
                    p.liveChannel?.let { channel -> Text(listOfNotNull(channel.number, channel.name, livePlayerProgram(channel, System.currentTimeMillis())?.let { liveRange(it.startDate, it.endDate) }).joinToString(" · "), style = MaterialTheme.typography.bodySmall) }
                    DesktopLiveTimeline(p, c)
                } else Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text(clock(p.positionSeconds),Modifier.widthIn(min = 60.dp),textAlign=TextAlign.End,style=MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings="tnum"))
                    SeekBar(p, c, Modifier.weight(1f))
                    Text(clock(p.durationSeconds),Modifier.widthIn(min = 60.dp),textAlign=TextAlign.Start,style=MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings="tnum"))
                }

                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        DesktopTooltip("Back 10 seconds", above = true) { IconButton(onClick={c.seekBy(-10.0)},enabled = !p.isLiveChannel || p.canTimeShift(),modifier = Modifier.controlFocus().probe("seek-back")) { Icon(DesktopGlyph.TransportBack,contentDescription="Back 10 seconds") } }
                        DesktopTooltip(if (p.paused) "Play" else "Pause", above = true) { FilledIconButton(onClick=c::playerToggle,enabled = !p.isLiveChannel || p.liveWindow?.canTimeShift == true,modifier = Modifier.controlFocus().probe("pause")) { Icon(if (p.paused) DesktopGlyph.Play else DesktopGlyph.Pause, contentDescription = if (p.paused) "Play" else "Pause") } }
                        DesktopTooltip("Forward 10 seconds", above = true) { IconButton(onClick={c.seekBy(10.0)},enabled = !p.isLiveChannel || p.canTimeShift(),modifier = Modifier.controlFocus().probe("seek-forward")) { Icon(DesktopGlyph.TransportForward,contentDescription="Forward 10 seconds") } }
                    }
                    // The track and action controls wrap one by one, so a narrow window (800 x 600 at the smallest) keeps
                    // every control whole when chapters, the picture zoom and a next episode all show.
                    FlowRow(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), itemVerticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { infoOpener = "tracks"; menu = "tracks" },
                            modifier = Modifier.controlFocus().probe("tracks")) { Text("Audio & subtitles") }
                        OutlinedButton(onClick = { infoOpener = "options"; menu = "options" },
                            modifier = Modifier.controlFocus().probe("options")) { Text("Options") }
                        DesktopTooltip("Fullscreen", above = true) { IconButton(onClick=fullscreen,modifier = Modifier.controlFocus().probe("player-fullscreen")) { Icon(DesktopGlyph.Fullscreen,contentDescription="Fullscreen") } }
                        if(p.nextEpisode!=null) OutlinedButton(onClick=c::nextEpisode,modifier = Modifier.controlFocus().heightIn(min=40.dp).probe("next-episode")) { Text(if (c.catalogSession.queue.isNotEmpty()) "Next title" else "Next episode") }
                        DesktopTooltip("Stop playback", above = true) { IconButton(onClick=c::stopPlayback,modifier = Modifier.controlFocus().probe("stop")) { Icon(DesktopGlyph.Stop,contentDescription="Stop playback") } }
                    }

                }
                if(!p.ready) Text("Opening video…",modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
            }
        }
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
    Column(Modifier.fillMaxWidth().padding(20.dp).probe("end-card"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (next != null) {
            val nextLabel = listOfNotNull(episodeLabel(next).takeIf { next.type == "Episode" }, next.name).joinToString(" · ")
            if (end.secondsLeft != null) {
                Text("Up next · Playing in ${end.secondsLeft} s", Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(nextLabel, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            } else {
                Text("${p.item.name} finished", Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("Next: $nextLabel", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = c::nextEpisode, modifier = Modifier.controlFocus().heightIn(min = 44.dp).probe("end-play-now")) { Icon(DesktopGlyph.Play, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(if (end.secondsLeft != null) "Play now" else "Play next") }
                if (end.secondsLeft != null) OutlinedButton(onClick = c::cancelEndCountdown, modifier = Modifier.controlFocus().heightIn(min = 44.dp).probe("end-cancel")) { Text("Cancel") }
                else OutlinedButton(onClick = c::stopPlayback, modifier = Modifier.controlFocus().heightIn(min = 44.dp).probe("end-back")) { Text("Back to title") }
            }
        } else {
            Text("Finished", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(p.item.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = c::stopPlayback, modifier = Modifier.controlFocus().heightIn(min = 44.dp).probe("end-back")) { Text("Back to title") }
                OutlinedButton(onClick = c::replay, modifier = Modifier.controlFocus().heightIn(min = 44.dp).probe("end-replay")) { Icon(DesktopGlyph.TransportBack, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Replay") }
            }
        }
    }
}

/** The seek bar: a thin thumb that grows on hover or drag, with the time under the pointer shown above the track. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeekBar(p: DesktopPlaybackState, c: DesktopController, modifier: Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val dragged by interaction.collectIsDraggedAsState()
    val pressed by interaction.collectIsPressedAsState()
    var hoverX by remember { mutableStateOf<Float?>(null) }
    var width by remember { mutableStateOf(0) }
    var labelWidth by remember { mutableStateOf(0) }
    val large = hoverX != null || dragged || pressed
    val thumb = if (large) DpSize(12.dp, 28.dp) else DpSize(4.dp, 20.dp)
    val duration = p.durationSeconds.coerceAtLeast(1.0)
    val density = LocalDensity.current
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
        Slider(value = p.positionSeconds.toFloat().coerceIn(0f, duration.toFloat()), onValueChange = { c.seek(it.toDouble()) },
            valueRange = 0f..duration.toFloat(), interactionSource = interaction,
            thumb = { SliderDefaults.Thumb(interaction, thumbSize = thumb) },
            modifier = Modifier.fillMaxWidth().controlFocus(RoundedCornerShape(12.dp)).probe("seek").semantics { contentDescription = "Playback position" })
        val x = hoverX
        if (x != null && width > 0 && p.durationSeconds > 0) {
            val inset = with(density) { (thumb.width / 2).toPx() }
            val fraction = ((x - inset) / (width - 2 * inset).coerceAtLeast(1f)).coerceIn(0f, 1f)
            TrickplayPreview(p, c, fraction, x, width)
            Surface(color = MaterialTheme.colorScheme.inverseSurface, shape = RoundedCornerShape(4.dp),
                modifier = Modifier.onSizeChanged { labelWidth = it.width }
                    .offset { IntOffset((x - labelWidth / 2f).roundToInt().coerceIn(0, (width - labelWidth).coerceAtLeast(0)), -with(density) { 22.dp.roundToPx() }) }) {
                val time = clock(fraction * p.durationSeconds)
                val chapter = chapterAt(p.extras.chapters, (fraction * p.durationSeconds * 1000).toLong())
                Text(listOfNotNull(time, chapter?.name?.takeIf(String::isNotBlank)).joinToString(" · "), Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.inverseOnSurface)
            }
        }
    }
}

/**
 * Audio and Subtitles: the menu opens upward from its chip and stops above the seek row ([ceiling], window px),
 * so the timeline and times stay visible (D-15). Escape closes it back to the chip (PLAY-05).
 */
@Composable
internal fun TrackMenu(label: String, tag: String, icon: androidx.compose.ui.graphics.vector.ImageVector, items: List<Pair<Int, String>>, selected: Int,
                      chipValue: String, note: String?, open: Boolean, onOpen: () -> Unit, onDismiss: () -> Unit, ceiling: Int, chipWidth: Dp = 156.dp,
                      refocusOnChoose: Boolean = false, footer: (@Composable ColumnScope.() -> Unit)? = null, onChoose: (Int) -> Unit) {
    val density = LocalDensity.current
    val opener = remember { FocusRequester() }
    val menuKeys = DesktopMenuRegistration(open, opener, onDismiss)
    val initialFocus = remember { FocusRequester() }
    val initialKey = items.firstOrNull { it.first == selected }?.first ?: items.firstOrNull()?.first
    var refocus by remember { mutableStateOf(false) }
    LaunchedEffect(open, refocus) { if (!open && refocus) { withFrameNanos { }; runCatching { opener.requestFocus() }; refocus = false } }
    Box {
        OutlinedButton(onClick = { if (open) onDismiss() else onOpen() }, enabled = items.isNotEmpty(), contentPadding = PaddingValues(horizontal = 12.dp),
            modifier = Modifier.focusRequester(opener).controlFocus(enabled = !open).width(chipWidth).probe(tag).semantics { contentDescription = trackMenuDescription(label, chipValue, note) }) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                Text(chipValue, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = MaterialTheme.typography.labelLarge.fontWeight)
                Spacer(Modifier.width(8.dp)); Icon(DesktopGlyph.ChevronDown, contentDescription = null, modifier = Modifier.size(16.dp))
            }
        }
        if (open) {
            val gap = with(density) { 8.dp.roundToPx() }
            val position = remember(ceiling, gap) { AboveSeekRow(ceiling, gap) }
            Popup(popupPositionProvider = position, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
                LaunchedEffect(Unit) { if (items.isNotEmpty()) { withFrameNanos { }; initialFocus.requestFocus() } }
                val maxHeight = with(density) { (ceiling - 2 * gap).coerceAtLeast(160).toDp() }
                val popupFocus = LocalFocusManager.current
                Surface(shape = RoundedCornerShape(8.dp), tonalElevation = 3.dp, shadowElevation = 8.dp,
                    modifier = Modifier.onPreviewKeyEvent { event ->
                        if (menuKeys(event)) true
                        else if (event.key == Key.DirectionDown || event.key == Key.DirectionUp) {
                            if (event.type == KeyEventType.KeyDown) popupFocus.moveFocus(
                                if (event.key == Key.DirectionDown) FocusDirection.Next else FocusDirection.Previous)
                            true
                        } else false
                    }.widthIn(min = 240.dp, max = 440.dp).heightIn(max = maxHeight)) {
                    Column(Modifier.width(IntrinsicSize.Max).verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                        Text(label, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        items.forEach { (key, text) ->
                            DropdownMenuItem(text = { Text(text) }, onClick = { onDismiss(); if (refocusOnChoose) refocus = true; onChoose(key) }, leadingIcon = { RadioButton(selected == key, null) },
                                modifier = Modifier.fillMaxWidth().then(if (key == initialKey) Modifier.focusRequester(initialFocus) else Modifier).menuItemFocus().probe("$tag:$key"))
                        }
                        note?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        footer?.invoke(this)
                    }
                }
            }
        }
    }
}

/** Right-aligns the menu with its chip and puts its bottom [gap] above the seek row, inside the window. */
private class AboveSeekRow(private val ceiling: Int, private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = (anchorBounds.right - popupContentSize.width).coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
        val bottom = (if (ceiling in 1 until anchorBounds.top) ceiling else anchorBounds.top) - gap
        return IntOffset(x, (bottom - popupContentSize.height).coerceAtLeast(0))
    }
}
internal fun clock(seconds:Double):String { val s=seconds.toLong().coerceAtLeast(0); return if(s>=3600) "%d:%02d:%02d".format(s/3600,s/60%60,s%60) else "%d:%02d".format(s/60,s%60) }

@Composable
private fun PlayerOptions(tracks: Boolean, p: DesktopPlaybackState, c: DesktopController, sleep: SleepTimer,
    close: () -> Unit, show: (String) -> Unit, mini: (() -> Unit)?) {
    val movie = p.item.type == "Movie"
    AlertDialog(onDismissRequest = close,
        title = { Text(if (tracks) "Audio & subtitles" else "Options") },
        confirmButton = { TextButton(onClick = close) { Text("Done") } },
        text = {
            val scroll = rememberScrollState()
            Box {
                Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (tracks) {
                        Text("Audio", style = MaterialTheme.typography.titleMedium)
                        desktopAudioChoices(p.audioTracks).forEach { (index, label) ->
                            DropdownMenuItem(text = { Text(label) }, leadingIcon = { RadioButton(index == p.audioIndex, null) },
                                modifier = Modifier.probe("audio:$index"), onClick = { close(); c.selectAudio(index) })
                        }
                        if (p.audioTracks.isNotEmpty()) {
                            val delay = p.extras.audioDelayMs
                            Text("Audio delay · ${SubtitleTiming.label(delay).substringAfter(": ")}")
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("Earlier", "Reset", "Later").forEachIndexed { i, label ->
                                    OutlinedButton({ c.stepAudioDelay(i - 1) }, enabled = if (i == 1) delay != 0 else SubtitleTiming.canStep(delay, i - 1)) { Text(label) }
                                }
                            }
                        }
                        HorizontalDivider()
                        Text("Subtitles", style = MaterialTheme.typography.titleMedium)
                        SubtitleMenuFooter(p, c) { show("subtitle-download") }
                        val subtitles = listOf(-1 to "Off") + p.subtitleTracks.zip(trackLabels(p.subtitleTracks)).map { (t, label) -> t.index to label }
                        subtitles.forEach { (index, label) ->
                            DropdownMenuItem(text = { Text(label) }, leadingIcon = { RadioButton(index == p.subtitleIndex, null) },
                                modifier = Modifier.probe("subtitles:$index"), onClick = { close(); c.selectSubtitle(index) })
                        }
                    } else {
                        if (!p.isLiveChannel) {
                            val speeds = PlaybackSpeeds.choices
                            ChoiceButton("Speed", speeds.map(PlaybackSpeeds::label), speeds.indexOf(p.extras.speed)) { c.setSpeed(speeds[it]) }
                            p.extras.speedMessage?.let { Text(it) }
                            if (!p.decision.url.startsWith("file:")) {
                                val rates = PlaybackPreferences.BITRATES
                                ChoiceButton("Quality", rates.map { it?.let { rate -> "$rate Mbps" } ?: "Use settings" },
                                    rates.indexOf(p.extras.qualityMbps)) { close(); c.quality(rates[it]) }
                            }
                            val timers = SleepTimerChoice.entries
                            ChoiceButton("Sleep timer", timers.map { sleepTimerLabel(it, movie) }, timers.indexOf(sleep.choice)) { c.sleepAfter(timers[it]) }
                        }
                        if (p.zoom.offered) OutlinedButton({ close(); c.togglePictureZoom() }, Modifier.probe("picture-zoom")) { Text(p.zoom.label) }
                        if (mini != null) OutlinedButton({ close(); mini() }, Modifier.probe("mini")) { Text("Mini player") }
                        OutlinedButton({ show("info") }, Modifier.probe("playback-info")) { Text("Playback info") }
                        if (p.extras.chapters.isNotEmpty()) {
                            HorizontalDivider()
                            Text("Chapters", style = MaterialTheme.typography.titleMedium)
                            p.extras.chapters.forEachIndexed { i, chapter ->
                                DropdownMenuItem(text = { Text(desktopChapterLabel(chapter, i)) },
                                    onClick = { close(); c.seekChapter(i) }, modifier = Modifier.probe("chapters:$i"))
                            }
                        }
                    }
                }
                VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        })
}
