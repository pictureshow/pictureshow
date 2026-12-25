/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pictureshow.core.MediaItem
import app.pictureshow.core.cast.CastPlayRequest
import app.pictureshow.core.cast.CastSenderHost
import app.pictureshow.core.cast.CastUi
import app.pictureshow.core.cast.castCapabilityMessage
import app.pictureshow.core.cast.castIsCasting
import app.pictureshow.core.cast.castNotAddedMessage
import app.pictureshow.core.cast.castNoticeMessage
import app.pictureshow.core.cast.castPickRefusalMessage
import app.pictureshow.core.cast.castReachMessage
import app.pictureshow.core.cast.castRecoveryMessage
import app.pictureshow.core.cast.castRouteDetail
import app.pictureshow.core.cast.castRouteLabel
import app.pictureshow.core.cast.castStatusLine
import app.pictureshow.core.cast.castSwitchState
import app.pictureshow.core.control.RemoteTarget
import app.pictureshow.core.resumeLabel
import app.pictureshow.core.tr
import app.pictureshow.touchActionIcon
import app.pictureshow.ui.WideLook

internal fun DesktopController.castControls() { if (casting != null) openPage(DesktopRoute.Cast) }

/** REM-01/03, CAST-01: a title from its page, on another device. */
@Composable
internal fun DesktopPlayOnSheet(c: DesktopController, item: MediaItem, open: Boolean, opener: FocusRequester, close: () -> Unit) {
    var fromStart by remember(open, item.id) { mutableStateOf(false) }
    val place = item.userData.playbackPositionTicks.takeIf { it > 0 }
    PlayOn(c, open, opener, close, fromStart, { c.casting?.title(item, fromStart) }, { target ->
        c.together?.controller?.playNow(listOf(item.id), place.takeUnless { fromStart })
        target
    }) {
        if (place != null) {
            SheetChoice(resumeLabel(place), !fromStart, "play-on:resume") { fromStart = false }
            SheetChoice(tr("From the start"), fromStart, "play-on:from-start") { fromStart = true }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

/** The film on the screen, from where it is. This computer's player closes when the other device has it. */
@Composable
internal fun DesktopFilmPlayOnSheet(c: DesktopController, open: Boolean, opener: FocusRequester, close: () -> Unit) =
    PlayOn(c, open, opener, close, Unit, { c.casting?.filmRequest() }, { target ->
        c.state.value.playback?.let { p ->
            c.together?.controller?.playNow(listOf(p.item.id), (p.positionSeconds * 1e7).toLong())
            c.stopPlayback()
        }
        target
    })

/** The music queue, from the song and place it is at. */
@Composable
internal fun DesktopMusicPlayOnSheet(c: DesktopController, open: Boolean, opener: FocusRequester, close: () -> Unit) =
    PlayOn(c, open, opener, close, Unit, { c.casting?.songs() }, { target ->
        val ui = c.music.state.value
        val queue = ui.queue
        val rest = queue?.order.orEmpty().dropWhile { it != queue?.current }.mapNotNull { ui.row(it)?.track?.id }
        c.together?.controller?.playNow(rest, ui.positionMs * 10_000)
        c.music.pause()
        target
    })

/** One list of everywhere this can play: Pictureshow and Jellyfin on other devices, and Google Cast. Picking starts it there. */
@Composable
private fun PlayOn(
    c: DesktopController, open: Boolean, opener: FocusRequester, close: () -> Unit, way: Any,
    request: () -> CastPlayRequest?, send: (RemoteTarget) -> Unit, top: @Composable ColumnScope.() -> Unit = {}
) {
    val t = c.together ?: return
    val host = c.casting?.host ?: return
    val devices by t.controller.state.collectAsState()
    val cast by host.state.collectAsState()
    DisposableEffect(open) {
        if (open) t.controller.setPicker(true)
        onDispose { if (open) { t.controller.setPicker(false); host.closeChooser() } }
    }
    var asked by remember(open) { mutableStateOf(false) }
    LaunchedEffect(open, way) { if (open) { host.openChooser(request()); asked = true } }
    // The sender closes the list when a device was picked, or when the film it was opened for is over.
    LaunchedEffect(asked, cast.chooserOpen) { if (asked && !cast.chooserOpen) close() }
    Box {
        DesktopSheet(open, tr("Play on"), opener, close, width = WideLook.sheetWidth, side = true, tag = "play-on-sheet", page = "devices") {
            top()
            when {
                devices.targets.isNotEmpty() -> devices.targets.forEachIndexed { i, target ->
                    SheetRow(desktopRemoteName(target), note = target.viewerName?.takeIf { !target.sameViewer }?.let { tr("Signed in as {name}", "name" to it) },
                        icon = if ("tv" in "${target.name} ${target.client}".lowercase()) touchActionIcon("tv") else touchActionIcon("computer"), opens = false, entry = i == 0, tag = "play-on:${target.session}") {
                        host.pickJellyfin(host.chooserRequest) { t.controller.attach(target); send(target) }
                        close()
                        c.remoteControl()
                    }
                }
                devices.listing -> SheetNote(tr("Looking for devices…"))
                devices.listFailed -> SheetNote(tr("Couldn't list devices. Close this and try again."))
                else -> SheetNote(tr("No other devices. Open Pictureshow or another Jellyfin app on one, signed in to this server."), Modifier.probe("play-on-none"))
            }
            if (cast.capability.visible) CastDevices(c, host, cast)
        }
    }
}

@Composable
private fun CastDevices(c: DesktopController, host: CastSenderHost, ui: CastUi) {
    val polite = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    SheetHeading(tr("Google Cast"))
    ui.blockedReach?.let { SheetNote(castReachMessage(it.category), polite.probe("cast:reach")) }
    ui.pickRefusal?.let { SheetNote(castPickRefusalMessage(it, ui.deviceName ?: tr("the Cast device")), polite.probe("cast:pick-refused")) }
    ui.routes.forEach { route ->
        SheetRow(castRouteLabel(route, ui.routes), note = castRouteDetail(route), icon = touchActionIcon("cast"), opens = false, tag = "cast:route:${route.id.takeLast(4)}") {
            val playsHere = host.chooserRequest?.local != null && host.chooserRequest?.items?.firstOrNull()?.music != true
            host.pick(route)
            // Over a film the player stays until the device has it; from a page its controls open at once.
            if (!playsHere && host.state.value.run { !chooserOpen && cast != null }) c.castControls()
        }
    }
    castCapabilityMessage(ui.capability.state)?.let { SheetNote(it, polite.probe("cast:capability")) }
    if (ui.capability.state == "no-targets" && System.getProperty("os.name").startsWith("Mac")) {
        SheetNote(tr("On a Mac, Pictureshow also needs to be allowed under System Settings, Privacy & Security, Local Network."))
    }
    if (ui.capability.state == "viewer-disabled") SheetRow(tr("Turn on Google Cast"), icon = touchActionIcon("cast"), opens = false, tag = "cast:enable") { host.setEnabled(true) }
}

/** The mark in the film's bar. It fills while a device plays. */
@Composable
internal fun DesktopFilmPlayOn(c: DesktopController, open: Boolean, show: (Boolean) -> Unit) {
    if (c.casting == null) return
    val opener = remember { FocusRequester() }
    val ui by c.casting!!.host.state.collectAsState()
    DesktopTooltip(tr("Play on another device"), above = true) {
        IconButton({ show(true) }, Modifier.focusRequester(opener).controlFocus(CircleShape).size(48.dp).probe("player-play-on"), enabled = c.state.collectAsState().value.playback?.end == null) {
            Icon(touchActionIcon(if (castIsCasting(ui)) "casting" else "cast"), tr("Play on another device"), Modifier.size(24.dp))
        }
    }
    DesktopFilmPlayOnSheet(c, open, opener) { show(false) }
}

/** CAST-08: what the device plays, under every page but its own. */
@Composable
internal fun DesktopCastBar(c: DesktopController) {
    val host = c.casting?.host ?: return
    val ui by host.state.collectAsState()
    val said by c.casting?.said?.collectAsState() ?: return
    val line = castStatusLine(ui) ?: return said?.let { words ->
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(touchActionIcon("cast"), null, Modifier.size(24.dp))
                Text(words, Modifier.semantics { liveRegion = LiveRegionMode.Polite }.probe("cast:bar:said"), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    } ?: Unit
    val observed = ui.cast?.observed
    val ready = ui.cast?.owner?.phase == "active" && ui.cast?.commands?.fresh == true
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Column {
            observed?.durationTicks?.takeIf { it > 0 }?.let { length ->
                LinearProgressIndicator({ (observed.ticks.toFloat() / length).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().height(3.dp), drawStopIndicator = {}, gapSize = 0.dp)
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(onClick = c::castControls, shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.weight(1f).pressed().controlFocus(RoundedCornerShape(8.dp), insetRing = true).probe("cast:bar")) {
                    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Icon(touchActionIcon(if (castIsCasting(ui)) "casting" else "cast"), null, Modifier.size(24.dp))
                        Column {
                            Text(line, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            said?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }.probe("cast:bar:said"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
                if (ready && ui.controls?.pause == true) {
                    val paused = observed?.playerState == "paused"
                    MusicIcon(if (paused) DesktopGlyph.Play else DesktopGlyph.Pause, if (paused) tr("Play") else tr("Pause"), "cast:bar:toggle") { if (paused) host.play() else host.pause() }
                }
                TextButton(c::castControls, Modifier.controlFocus().probe("cast:bar:open")) { Text(tr("Controls")) }
            }
        }
    }
}

/** Playback on the device is over and the viewer hasn't said yet how to go on. */
internal fun castEnded(ui: CastUi) = ui.cast?.let { it.owner.phase == "return-ready" && it.stopPurpose == "ended" } == true

/** A device has the music: this computer's own bar would only show the song it was taken from. */
@Composable
internal fun castsMusic(c: DesktopController): Boolean {
    val ui by (c.casting ?: return false).host.state.collectAsState()
    return castIsCasting(ui) && ui.queue.any { it.music }
}

/** What waits for the viewer's word while a device starts or after it ended. It stands over every page, the player too: the film here waits for the answer. */
@Composable
internal fun DesktopCastQuestions(c: DesktopController) {
    val casting = c.casting ?: return
    val host = casting.host
    val ui by host.state.collectAsState()
    val route = c.state.collectAsState().value.route
    c.together?.let { t ->
        t.sync.externalRouteConsent?.let { asked ->
            Question("cast:leave-group", tr("Leave the group to cast?"), tr("You’ll leave the group to watch on the other device. The others keep watching."),
                tr("Leave group and cast") to { t.sync.leaveForExternalRoute(asked.scope, asked.id) }, tr("Cancel") to { t.sync.cancelExternalRoute(asked.scope, asked.id) })
        }
    }
    val cast = ui.cast ?: return
    val device = ui.deviceName ?: tr("the Cast device")
    when {
        cast.owner.candidate != null -> if (route != DesktopRoute.Cast) Question("cast:starting", null, tr("Starting on {device}…", "device" to device), null, tr("Cancel") to host::cancel)
        cast.owner.phase == "failed" ->
            Question("cast:failed", null, castRecoveryMessage(cast.recovery, device), tr("Resume here") to { host.resumeHere() }, tr("Close") to host::dismiss)
        // Asked to stop, and nothing was to play here: whoever has had enough of it can go.
        cast.owner.phase == "return-uncertain" && cast.stopPurpose == "end" ->
            Question("cast:stop-unknown", null, tr("{device} hasn't confirmed it stopped, so it may still be playing.", "device" to device), tr("Try again") to host::retryStop, tr("Close") to host::dismiss, closes = false)
        cast.owner.phase == "return-uncertain" ->
            // Closing it isn't "play here": the TV may still be playing. Only a button answers.
            Question("cast:stop-unknown", null, tr("{device} hasn't confirmed it stopped, so it may still be playing.", "device" to device),
                tr("Try again") to host::retryStop, tr("Play here anyway") to { host.resumeHere(confirmed = true) }, closes = false)
        castEnded(ui) ->
            Question("cast:ended", null, listOfNotNull(castNoticeMessage(cast.notice, device) ?: tr("Playback ended on {device}.", "device" to device), ui.notAddedOn?.let(::castNotAddedMessage)).joinToString("\n\n"),
                tr("Resume here") to { host.notAddedHandled(); host.resumeHere() }, tr("Close") to { host.notAddedHandled(); host.dismiss() })
    }
}

@Composable
private fun Question(tag: String, title: String?, words: String, yes: Pair<String, () -> Unit>?, no: Pair<String, () -> Unit>, closes: Boolean = true) {
    val first = remember(tag) { FocusRequester() }
    DesktopDialog(onDismissRequest = { if (closes) no.second() }, modifier = Modifier.widthIn(max = 460.dp).probe(tag), title = title?.let { { Text(it) } },
        text = { Text(words, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) },
        dismissButton = { TextButton(no.second, Modifier.then(if (yes == null) Modifier.focusRequester(first) else Modifier).controlFocus(allowInModal = true).probe("$tag:no")) { Text(no.first) } },
        confirmButton = { yes?.let { (label, act) -> TextButton(act, Modifier.focusRequester(first).controlFocus(allowInModal = true).probe("$tag:yes")) { Text(label) } } })
    LaunchedEffect(tag) { withFrameNanos { }; runCatching { first.requestFocus() } }
}

/** SET: the switch. Off, this computer looks for no Cast devices and speaks to none. */
@Composable
internal fun DesktopCastSetting(c: DesktopController) {
    val host = c.casting?.host ?: return
    val ui by host.state.collectAsState()
    val stored by host.castEnabled.collectAsState()
    castSwitchState(ui.capability, stored)?.let { on ->
        SettingSwitch(tr("Google Cast"), tr("Play films and music on TVs and speakers with Google Cast. Off, this computer doesn't look for them."), on, "settings:cast") { host.setEnabled(it) }
    }
}
