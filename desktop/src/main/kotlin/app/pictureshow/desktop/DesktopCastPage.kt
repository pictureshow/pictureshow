/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.ClientResult
import app.pictureshow.core.MediaItem
import app.pictureshow.core.cast.CastSenderHost
import app.pictureshow.core.cast.CastUi
import app.pictureshow.core.cast.castNoticeMessage
import app.pictureshow.core.episodeCode
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.core.trn
import app.pictureshow.playerActionIcon
import app.pictureshow.touchActionIcon
import app.pictureshow.tvIcon
import app.pictureshow.ui.Shade
import app.pictureshow.ui.WideLook
import app.pictureshow.ui.look.Slider

/** CAST-07/08: the controls for what the device plays. Every value is what the device last said. */
@Composable
internal fun DesktopCastPage(c: DesktopController) {
    val host = c.casting?.host ?: return
    val ui by host.state.collectAsState()
    val on by host.castEnabled.collectAsState()
    val cast = ui.cast
    if (cast == null) {
        // It ended, or was brought back here: the page has nothing left to say.
        LaunchedEffect(Unit) { if (c.state.value.route == DesktopRoute.Cast) c.back() }
        return
    }
    val device = ui.deviceName ?: tr("Cast device")
    val observed = cast.observed
    val controls = ui.controls
    val active = cast.owner.owner.kind == "cast" && cast.owner.phase == "active"
    val ready = active && cast.commands?.fresh == true
    val paused = observed?.playerState == "paused"
    val account = c.state.collectAsState().value.account ?: return
    val starting = cast.owner.candidate != null
    val now = ui.queue.firstOrNull { it.entry == observed?.entry } ?: ui.queue.firstOrNull()
    val item = castItem(c, account, now?.itemId, starting)
    val music = now?.music == true
    val inset = LocalPageInset.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val across = maxWidth
        if (music) Box(Modifier.fillMaxSize().underMenu(LocalMenuWidth.current)) { ArtistBackground(c, account, now?.itemId.orEmpty(), emptyList(), now?.imageUrl) }
        else if (item != null && shownBackdrop(item) != null) {
            val words = with(LocalDensity.current) { val from = LocalMenuWidth.current + inset; Rect(from.toPx(), (maxHeight * .45f).toPx(), (from + WideLook.textWidth).toPx(), (maxHeight * .7f).toPx()) }
            DesktopPagePicture(account, item, Shade.bottomHome, words) { 0f }
        }
        Column(Modifier.fillMaxSize()) {
            PageHeader(device)
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val room = maxHeight
                val controlled: @Composable ColumnScope.() -> Unit = {
                    if (cast.owner.phase == "disconnected") Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (on) Button(host::reconnect, Modifier.controlFocus().heightIn(min = 48.dp).probe("cast:reconnect")) { Text(tr("Reconnect")) }
                        QuietButton(host::dismiss, Modifier.controlFocus().heightIn(min = 48.dp).probe("cast:forget")) { Text(tr("Forget it")) }
                    }
                    if (starting) QuietButton(host::cancel, Modifier.controlFocus().heightIn(min = 48.dp).probe("cast:starting:no")) { Text(tr("Cancel")) }
                    else if (active) {
                        CastTimeline(ui, host, ready)
                        if (across >= 900.dp) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) { CastTracks(ui, host, ready) }
                            CastTransport(ui, host, ready, paused, Modifier.padding(horizontal = 16.dp))
                            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { CastSound(ui, host, device, ready) }
                        } else {
                            CastTransport(ui, host, ready, paused, Modifier.fillMaxWidth())
                            CastTracks(ui, host, ready)
                            CastSound(ui, host, device, ready)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            QuietButton(host::playHere, Modifier.controlFocus().heightIn(min = 48.dp).probe("cast:play-here")) { Text(tr("Play on this computer")) }
                            QuietButton(host::stop, Modifier.controlFocus().heightIn(min = 48.dp).probe("cast:stop")) { Text(tr("Stop casting")) }
                            DesktopTooltip(tr("It plays on without this computer.")) {
                                TextButton(host::disconnect, Modifier.controlFocus().heightIn(min = 48.dp).probe("cast:disconnect")) { Text(tr("Leave {device} playing", "device" to device)) }
                            }
                        }
                    }
                }
                val queued = active && !starting && ui.queue.indexOfFirst { it.entry == observed?.entry } < ui.queue.lastIndex
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = inset, end = maxOf(inset, 24.dp)).probe("cast-page")) {
                    // At the foot of the window, where the player has them; what follows is a scroll away, its heading in sight.
                    Column(Modifier.fillMaxWidth().heightIn(min = if (queued) room - 44.dp else room).padding(top = 8.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.Bottom)) {
                        if (music) Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            MusicArt(now?.imageUrl, Modifier.size(if (across < 760.dp) 96.dp else 156.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(now?.title ?: ui.title.orEmpty(), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                now?.artist?.let { Text(it, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                CastWords(ui, device, active, ready)
                            }
                        } else Column(Modifier.widthIn(max = WideLook.textWidth), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            val name = item?.let { if (it.type == "Episode") it.seriesName else null } ?: item?.name ?: ui.title.orEmpty()
                            if (item != null) DesktopTitleArt(account, item, name)
                            else Text(name, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            item?.takeIf { it.type == "Episode" }?.let { Text(listOfNotNull(episodeCode(it), it.name).joinToString(" · "), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            CastWords(ui, device, active, ready)
                        }
                        controlled()
                    }
                    if (queued) Box(Modifier.padding(bottom = 32.dp)) { CastQueue(ui, host, ready) }
                }
            }
        }
    }
}

/** The title on the device with its pictures: the one that was sent from here, or asked for when this computer finds the device playing. */
@Composable
private fun castItem(c: DesktopController, account: Account, id: String?, starting: Boolean): MediaItem? {
    val sent = c.casting?.sent
    val item by produceState(sent?.takeIf { it.id == id || id == null && starting }, account.key, id, starting) {
        if (id != null && value?.id != id) value = sent?.takeIf { it.id == id } ?: (c.client.item(account, id) as? ClientResult.Success)?.value
    }
    return item
}

@Composable
private fun CastWords(ui: CastUi, device: String, active: Boolean, ready: Boolean) {
    val cast = ui.cast ?: return
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    // The question over the page says it.
    if (cast.owner.phase in setOf("failed", "return-uncertain", "return-ready")) return
    val state = when {
        cast.owner.candidate != null -> tr("Starting on {device}…", "device" to device)
        cast.owner.phase == "returning" -> tr("Stopping on {device}…", "device" to device)
        cast.owner.phase == "disconnected" -> castNoticeMessage(cast.notice, device) ?: tr("This computer isn't connected to {device}.", "device" to device)
        cast.observed == null -> tr("Checking what {device} is doing…", "device" to device)
        active && !ready -> tr("Waiting for {device} to respond…", "device" to device)
        cast.observed?.playerState in setOf("buffering", "loading") -> tr("Loading…")
        cast.observed?.playerState == "paused" -> tr("Paused")
        else -> tr("Playing")
    }
    Text(state, Modifier.semantics { liveRegion = LiveRegionMode.Polite }.probe("cast:state"), color = quiet)
    listOfNotNull(
        tr("Couldn’t change the device’s queue. Try again.").takeIf { ui.queueError },
        tr("{device} didn't accept that.", "device" to device).takeIf { cast.commands?.pending?.result == "rejected" },
        tr("Couldn't confirm that on {device}.", "device" to device).takeIf { cast.commands?.pending?.result == "unknown" },
        tr("Changing audio…").takeIf { ui.changingTrack },
        tr("Couldn’t confirm the audio change. Check the device or try again.").takeIf { ui.trackError != null }
    ).forEach { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CastTimeline(ui: CastUi, host: CastSenderHost, ready: Boolean) {
    val seen = ui.cast?.observed ?: return
    if (ui.controls?.timeline == "live") { Text(tr("Live"), style = MaterialTheme.typography.titleSmall); return }
    val length = seen.durationTicks?.takeIf { it > 0 } ?: return
    var held by remember(seen.entry) { mutableStateOf<Float?>(null) }
    // Where the viewer let go stands until the device says where it is.
    var sent by remember(seen.entry) { mutableStateOf<Float?>(null) }
    LaunchedEffect(seen.ticks) { sent = null }
    val at = held ?: sent ?: (seen.ticks.toFloat() / length).coerceIn(0f, 1f)
    val grip = remember { MutableInteractionSource() }
    val drawn by grip.collectIsDraggedAsState()
    val over by grip.collectIsHoveredAsState()
    val ringed by grip.collectIsFocusedAsState()
    val keyed = ringed && DesktopInputMode.keyboard
    val figures = MaterialTheme.typography.bodyMedium.clock().copy(fontWeight = FontWeight.Medium)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(clock(at.toDouble() * length / 1e7), Modifier.probe("cast:position"), style = figures)
        Slider(at, { held = it }, onValueChangeFinished = { held?.let { host.seekTo((it.toDouble() * length).toLong()); sent = it }; held = null }, enabled = ready && ui.controls?.seek == true,
            interactionSource = grip, thumb = { SeekThumb(keyed, drawn || over) }, track = { SeekTrack(at, held = drawn || over || keyed) },
            modifier = Modifier.weight(1f).height(44.dp).hoverable(grip).probe("cast:seek").semantics { contentDescription = tr("Position") })
        Text(clock(length / 1e7), style = figures, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CastTransport(ui: CastUi, host: CastSenderHost, ready: Boolean, paused: Boolean, modifier: Modifier = Modifier) {
    val at = ui.queue.indexOfFirst { it.entry == ui.cast?.observed?.entry }
    val music = ui.queue.getOrNull(at)?.music == true
    val seek = ready && ui.controls?.seek == true
    val free = ready && !ui.changingTrack
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
        if (music) MusicIcon(tvIcon("shuffle"), if (ui.shuffled) tr("Shuffle on") else tr("Shuffle off"), "cast:shuffle", free, ui.shuffled) { host.setShuffle(!ui.shuffled) }
        if (ui.queue.size > 1) MusicIcon(touchActionIcon("previous"), tr("Previous"), "cast:previous", free && at > 0, onClick = host::previous)
        if (!music) MusicSeek(false, 10, seek, "cast:back") { host.seekBy(-TEN_SECONDS) }
        DesktopTooltip(if (paused) tr("Play") else tr("Pause")) {
            FilledIconButton({ if (paused) host.play() else host.pause() }, Modifier.size(60.dp).controlFocus(CircleShape).probe("cast:toggle"), enabled = ready && ui.controls?.pause == true) {
                Icon(if (paused) DesktopGlyph.Play else DesktopGlyph.Pause, if (paused) tr("Play") else tr("Pause"), Modifier.size(30.dp))
            }
        }
        if (!music) MusicSeek(true, 30, seek, "cast:forward") { host.seekBy(THIRTY_SECONDS) }
        if (ui.queue.size > 1) MusicIcon(touchActionIcon("next"), tr("Next"), "cast:next", free && at in 0 until ui.queue.lastIndex, onClick = host::next)
        if (music) MusicIcon(tvIcon(if (ui.repeat == "one") "repeat-one" else "repeat"), desktopMusicRepeatLabel(ui.repeat), "cast:repeat", free, ui.repeat != "off") {
            host.setRepeat(when (ui.repeat) { "off" -> "all"; "all" -> "one"; else -> "off" })
        }
    }
}

@Composable
private fun MusicSeek(forward: Boolean, seconds: Int, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val label = if (forward) {
        // For translators: a player button that jumps ahead in the video.
        trn(seconds, "Forward {n} second", "Forward {n} seconds")
    } else {
        // For translators: a player button that jumps back in the video.
        trn(seconds, "Back {n} second", "Back {n} seconds")
    }
    DesktopTooltip(label) { IconButton(onClick, Modifier.controlFocus(CircleShape).size(48.dp).probe(tag).semantics { contentDescription = label }, enabled = enabled) { app.pictureshow.LiveSeekMark(forward, seconds) } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CastSound(ui: CastUi, host: CastSenderHost, device: String, ready: Boolean) {
    val volume = ui.volume ?: return
    if (ui.controls?.volume == false) {
        Text(tr("This device has fixed volume. Use its own volume control."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    var held by remember { mutableStateOf<Float?>(null) }
    val shown = held ?: if (ui.muted) 0f else volume.toFloat() * 100
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MusicIcon(if (ui.muted || volume <= 0) DesktopGlyph.VolumeOff else playerActionIcon("audio"), if (ui.muted) tr("Unmute") else tr("Mute"), "cast:mute", ready) { host.setMuted(!ui.muted) }
        Slider(shown, { held = it }, onValueChangeFinished = { held?.let { if (ui.muted) host.setMuted(false); host.setVolume(it / 100.0) }; held = null }, enabled = ready, valueRange = 0f..100f,
            thumb = { VolumeThumb() }, track = { VolumeTrack(shown.toInt()) },
            modifier = Modifier.width(200.dp).controlFocus(CircleShape).probe("cast:volume").semantics { contentDescription = tr("Volume on {device}", "device" to device) })
        Text(tr("{n}%", "n" to shown.toInt()), style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CastTracks(ui: CastUi, host: CastSenderHost, ready: Boolean) {
    val tracks = ui.controls?.tracks.orEmpty()
    val free = ready && !ui.changingTrack
    var open by remember { mutableStateOf<String?>(null) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("audio" to tr("Audio"), "subtitle" to tr("Subtitles")).forEach { (type, name) ->
            val offered = tracks.filter { it.type == type }
            // One sound and nothing else is no choice.
            if (offered.isEmpty() || type == "audio" && offered.size < 2) return@forEach
            val opener = remember { FocusRequester() }
            val chosen = offered.firstOrNull { it.selected }
            Box {
                val chosenLabel = chosen?.label ?: if (type == "subtitle") trIn("subtitles", "Off") else tr("Off")
                QuietButton({ open = type }, Modifier.focusRequester(opener).controlFocus().heightIn(min = 48.dp).probe("cast:$type"), enabled = free) {
                    Text("$name · $chosenLabel", Modifier.widthIn(max = 320.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DesktopSheet(open == type, name, opener, { open = null }, tag = "cast:$type-sheet") {
                    if (type == "subtitle") SheetChoice(trIn("subtitles", "Off"), chosen == null, "cast:track:off", enabled = free && ui.cast?.observed?.commands?.contains("tracks") == true) { host.setSubtitle(null); open = null }
                    offered.forEach { track ->
                        SheetChoice(track.label, track.selected, "cast:track:${track.id}", enabled = free && track.selectable) { if (type == "audio") host.setAudio(track.id) else host.setSubtitle(track.id); open = null }
                    }
                }
            }
        }
    }
}

/** What follows. A click plays it now. */
@Composable
private fun CastQueue(ui: CastUi, host: CastSenderHost, ready: Boolean) {
    val whole = host.wholeQueue(ui)
    val there = ui.queue.map { it.entry }.toSet()
    val next = whole.drop(whole.indexOfFirst { it.entry == ui.cast?.observed?.entry } + 1).take(50)
    if (next.isEmpty()) return
    Column(Modifier.widthIn(max = 640.dp)) {
        Text(if (next.any { it.music == true }) tr("Up next") else tr("Next up"), Modifier.padding(start = 12.dp, bottom = 4.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        next.forEach { SheetRow(it.title.orEmpty(), it.artist, "cast:queue:${it.entry}", icon = DesktopGlyph.Play, opens = false, enabled = ready && !ui.changingTrack && it.entry in there) { host.jump(it.entry) } }
    }
}

private const val TEN_SECONDS = 100_000_000L
private const val THIRTY_SECONDS = 300_000_000L
