/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.ui.WideLook
import app.pictureshow.ui.look.Switch
import app.pictureshow.ui.look.Slider
import app.pictureshow.ui.look.OutlinedTextField
import app.pictureshow.ui.look.FilterChip
import app.pictureshow.ui.look.AssistChip
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pictureshow.core.MediaItem
import app.pictureshow.core.commas
import app.pictureshow.core.counted
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.core.trn
import app.pictureshow.core.control.RemoteTarget
import app.pictureshow.core.control.RemoteControllerState
import app.pictureshow.core.control.remoteTrackSelected
import app.pictureshow.core.sync.SyncDepartureCause
import app.pictureshow.core.sync.SyncQuality
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// Navigation. Host calls hop to the host thread; the page itself opens through the controller as any other.

internal fun DesktopController.watchTogether() {
    val t = together ?: return
    openPage(DesktopRoute.WatchTogether) { withContext(t.hostDispatcher) { t.sync.show() } }
}

internal fun DesktopController.remoteControl() {
    val t = together ?: return
    // What a Cast device plays is steered from here too, unless a device is being controlled already.
    val controls = t.controller.state.value.controller?.takeIf { it.phase !in setOf("detached", "signed-out") }?.target != null
    if (!controls && casting?.host?.state?.value?.cast != null) return castControls()
    openPage(DesktopRoute.Remote)
}

/** The words for a group notice, as Android's panel says them. */
internal fun syncNoticeText(notice: SyncNotice): String = when (notice.kind) {
    SyncNoticeKind.ACCESS_FAILED -> tr("Could not check access. Refresh to try again.")
    SyncNoticeKind.GROUPS_FAILED -> tr("Could not load groups. Refresh to try again.")
    SyncNoticeKind.REJOIN, SyncNoticeKind.CLOCK -> if (notice.tone == SyncNoticeTone.WARNING) {
        tr("This device is out of sync with the group. Rejoin to catch up.")
    } else {
        tr("Lost sync with the group. Rejoin to catch up.")
    }
    SyncNoticeKind.PREPARING -> tr("Preparing playback…")
    SyncNoticeKind.LIBRARY_DENIED -> tr("This title is unavailable to your account. Leave the group to keep watching on your own.")
    SyncNoticeKind.CONNECTION -> tr("Waiting for a server connection. Try again when connected.")
    SyncNoticeKind.SOURCE_UNAVAILABLE -> tr("Watch together needs an online movie or episode. Leave the group to play this source separately.")
    SyncNoticeKind.CHECK_ACCESS -> tr("Refresh to check whether your account can join groups.")
    SyncNoticeKind.ACCESS_DENIED -> tr("Your account cannot join groups. Ask your server admin to turn on SyncPlay for your account.")
    SyncNoticeKind.REQUEST_FAILED -> tr("The server didn't answer the group. Try again.")
    SyncNoticeKind.REQUEST_DENIED -> tr("The server denied this group request.")
    SyncNoticeKind.SNAPSHOT -> tr("The group has not finished loading. Rejoin to try again.")
    SyncNoticeKind.LEFT, SyncNoticeKind.DEPARTURE -> tr("You left the group. This device is paused.")
    SyncNoticeKind.LEAVE_UNCONFIRMED -> tr("This device is paused. Leaving was not confirmed. Connect again and choose Leave group.")
    SyncNoticeKind.SPEED -> tr("Speed is fixed at 1× while watching together.")
    SyncNoticeKind.QUEUE_PENDING -> tr("Waiting for the group queue to update…")
    SyncNoticeKind.GROUP_UNAVAILABLE -> tr("This group is no longer available. Leave it, then choose another group.")
    SyncNoticeKind.PLAYBACK_FAILED -> tr("Playback couldn't start on this device. Leave the group and join again to retry.")
}

/** Why this device is no longer in a group (SYN departure), in Android's words. */
internal fun syncDepartureText(departure: app.pictureshow.core.sync.SyncDeparture): String {
    val group = departure.groupName?.takeUnless { it.isBlank() }
    return when (departure.cause) {
        SyncDepartureCause.MANUAL_LEAVE -> tr("You left the group. This device is paused.")
        SyncDepartureCause.PLAYBACK_STOPPED -> if (group == null) {
            tr("You left the group when you stopped playback.")
        } else {
            tr("You left {group} when you stopped playback.", "group" to group)
        }
        SyncDepartureCause.PLAYBACK_ENDED -> if (group == null) {
            tr("You left the group when playback ended.")
        } else {
            tr("You left {group} when playback ended.", "group" to group)
        }
        SyncDepartureCause.PLAYBACK_CLOSED -> if (group == null) {
            tr("You left the group when you closed playback.")
        } else {
            tr("You left {group} when you closed playback.", "group" to group)
        }
        SyncDepartureCause.EXTERNAL_ROUTE -> if (group == null) {
            tr("You left the group to cast.")
        } else {
            tr("You left {group} to cast.", "group" to group)
        }
        SyncDepartureCause.MEMBERSHIP_LOST -> if (group == null) {
            tr("You’re no longer in the group.")
        } else {
            tr("You’re no longer in {group}.", "group" to group)
        }
    }
}

internal fun syncPhaseText(state: SyncPlayPresentation): String = when {
    state.busy && state.groupId == null -> tr("Joining the group…")
    state.phase == "Reconnecting" -> tr("Reconnecting…")
    state.phase == "Waiting" -> when (state.waitReason) {
        "Buffer" -> tr("Waiting for everyone to be ready")
        "Seek" -> tr("Waiting after a group seek.")
        else -> tr("Waiting for the group…")
    }
    state.phase == "Playing" -> tr("Playing with the group")
    state.phase == "Paused" -> tr("Paused by the group")
    state.queue.isEmpty() -> tr("Nothing playing yet")
    else -> state.phase
}

internal fun syncQualityText(quality: SyncQuality): String = when (quality) {
    SyncQuality.UNKNOWN -> tr("Sync estimate unavailable")
    SyncQuality.IN_SYNC -> tr("Looks in sync")
    SyncQuality.CATCHING_UP -> tr("Catching up")
    SyncQuality.OUT_OF_SYNC -> tr("Out of sync · Rejoin")
}

private fun SyncPlayPresentation.syncQualityLabel(): String? =
    syncQualityText(quality).takeUnless { phase == "Paused" && quality == SyncQuality.UNKNOWN }

private fun Modifier.onEnter(action: () -> Unit): Modifier = onPreviewKeyEvent { event ->
    if (event.key != Key.Enter && event.key != Key.NumPadEnter) {
        false
    } else {
        if (event.type == KeyEventType.KeyUp) action()
        true
    }
}

/** SYN-01..07: groups on this server, creating and joining one, and the group itself with its shared controls. */
@Composable
internal fun DesktopWatchTogetherPage(c: DesktopController) {
    val t = c.together ?: return
    val state by t.sync.state.collectAsState()
    val viewer = c.state.collectAsState().value.account?.user?.name.orEmpty()
    val inset = LocalPageInset.current
    val nothingYet = state.groupId == null && state.groups.isEmpty() && !state.groupsFailed && state.accessAllowed
    Column(Modifier.fillMaxSize()) {
        PageHeader(tr("Watch together"))
        if (nothingYet) Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = inset, vertical = 24.dp).probe("together-page"),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
            if (effectiveSyncNotice(state) != null) Box(Modifier.widthIn(max = 560.dp)) { DesktopTogetherNotice(t, state) }
            val may = state.policy == "CreateAndJoinGroups"
            EmptyPage(app.pictureshow.playerActionIcon("syncplay"), if (may) tr("Watch with someone else") else tr("No groups yet"),
                if (may) tr("Start a group. Whoever joins it sees the same picture at the same moment.") else tr("A group shows here when someone on this server starts one."), Modifier.probe("together-empty"))
            if (may) DesktopTogetherStart(t, state, viewer)
            TextButton(onClick = { t.sync.action("refresh", null) }, enabled = state.canRefresh, modifier = Modifier.controlFocus().probe("together-refresh")) { Text(tr("Look for groups again")) }
        }
        else LazyColumn(Modifier.weight(1f).widthIn(max = 860.dp).fillMaxWidth().probe("together-page"), contentPadding = PaddingValues(start = inset, end = 24.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (effectiveSyncNotice(state) != null) item { DesktopTogetherNotice(t, state) }
            if (state.groupId != null) item { DesktopTogetherGroup(t, state) }
            else {
                item { DesktopTogetherHeading(t, state) }
                items(state.groups, key = { it.id }) { group -> DesktopTogetherJoin(t, state, group) }
                item { DesktopTogetherStart(t, state, viewer) }
            }
        }
    }
}

@Composable
private fun DesktopTogetherNotice(t: DesktopTogether, state: SyncPlayPresentation) {
    val notice = effectiveSyncNotice(state) ?: return
    Card(colors = CardDefaults.cardColors(containerColor = if (notice.tone == SyncNoticeTone.INFO) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.errorContainer)) {
        Row(Modifier.fillMaxWidth().padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val text = if (notice.kind == SyncNoticeKind.DEPARTURE) state.departure?.let(::syncDepartureText) ?: syncNoticeText(notice) else syncNoticeText(notice)
            Text(text, Modifier.weight(1f).probe("together-notice"))
            when (notice.action) {
                SyncNoticeAction.REJOIN -> TextButton(onClick = t.sync::rejoinPlayback, modifier = Modifier.controlFocus().probe("together-rejoin")) { Text(tr("Rejoin")) }
                SyncNoticeAction.LEAVE -> TextButton(onClick = { t.sync.action("leave", null) }, modifier = Modifier.controlFocus().probe("together-notice-leave")) { Text(tr("Leave group")) }
                SyncNoticeAction.REFRESH -> TextButton(onClick = { t.sync.action("refresh", null) }, modifier = Modifier.controlFocus().probe("together-notice-refresh")) { Text(tr("Refresh")) }
                null -> Unit
            }
        }
    }
}

@Composable
private fun DesktopTogetherJoin(t: DesktopTogether, state: SyncPlayPresentation, group: SyncPlayGroupRow) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(group.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(trn(group.members, "{n} person", "{n} people", "n" to counted(group.members)), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Button(onClick = { t.sync.action("join", group.id) }, enabled = state.accessAllowed && !state.busy,
            modifier = Modifier.controlFocus().heightIn(min = 48.dp).probe("together-join:${group.id}").semantics { contentDescription = tr("Join {group}", "group" to group.name) }) { Text(tr("Join")) }
    }
}

/** SYN-01..07 beside the film: the same groups and controls, without leaving what plays. */
@Composable
internal fun DesktopTogetherInPlayer(c: DesktopController) {
    val t = c.together ?: return
    val state by t.sync.state.collectAsState()
    LaunchedEffect(t) { withContext(t.hostDispatcher) { t.sync.show() } }
    CompositionLocalProvider(LocalModalOpen provides false) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).probe("together-player"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            DesktopTogetherNotice(t, state)
            if (state.groupId != null) DesktopTogetherGroup(t, state)
            else {
                DesktopTogetherHeading(t, state)
                state.groups.forEach { group -> DesktopTogetherJoin(t, state, group) }
                DesktopTogetherStart(t, state, c.state.value.account?.user?.name.orEmpty())
            }
        }
    }
}

/** The groups there are, or why none can be shown. */
@Composable
private fun DesktopTogetherHeading(t: DesktopTogether, state: SyncPlayPresentation) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    state.accessNotice?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.probe("together-access")) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(tr("Groups"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
        QuietButton(onClick = { t.sync.action("refresh", null) }, enabled = state.canRefresh, modifier = Modifier.controlFocus().heightIn(min = 48.dp).probe("together-refresh")) { Text(tr("Refresh")) }
    }
    when {
        state.groupsFailed -> Text(tr("Couldn't reach the server, so groups can't be shown. Refresh to try again."), modifier = Modifier.probe("together-groups-failed"))
        state.groups.isEmpty() && state.accessAllowed && !state.busy -> Text(tr("No groups yet."), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A group needs no name from the viewer: it has one to start with, and one press makes it. */
@Composable
private fun DesktopTogetherStart(t: DesktopTogether, state: SyncPlayPresentation, viewer: String) {
    if (!state.accessAllowed) return
    if (state.policy != "CreateAndJoinGroups") return
    var name by remember(viewer) { mutableStateOf(if (viewer.isBlank()) "" else tr("{user}’s group", "user" to viewer).take(64)) }
    val canCreate = name.isNotBlank() && !state.busy
    fun create() { if (canCreate) t.sync.action("create", name.trim()) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(name, { name = it.take(64) }, label = { Text(tr("Group name")) }, singleLine = true,
            modifier = Modifier.width(280.dp).weight(1f, fill = false).onEnter(::create).probe("together-name"))
        Button(onClick = ::create, enabled = canCreate,
            modifier = Modifier.controlFocus().heightIn(min = 48.dp).probe("together-create")) { Text(tr("Start a group")) }
    }
}

@Composable
private fun DesktopTogetherGroup(t: DesktopTogether, state: SyncPlayPresentation) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(state.groupName ?: tr("Your group"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() }.probe("together-group-name"))
        Text(syncPhaseText(state), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.probe("together-phase"))
        state.syncQualityLabel()?.let { label ->
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        if (state.participants.isNotEmpty()) {
            Text(tr("People watching: {names}", "names" to commas(state.participants)), modifier = Modifier.probe("together-people"))
        }
        val local = when (state.localPlayback) {
            SyncLocalPlayback.UNAVAILABLE -> tr("Playback status unavailable")
            SyncLocalPlayback.PREPARING -> tr("Preparing playback…")
            SyncLocalPlayback.BUFFERING -> tr("Buffering")
            SyncLocalPlayback.READY -> tr("Ready")
        }
        // For translators: "This device: Ready".
        Text(tr("{device}: {status}", "device" to tr("This device"), "status" to local), modifier = Modifier.probe("together-local"))
        Text(tr("Group playback"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        // Not shown: server phase names.
        val usable = state.queue.isNotEmpty() && state.phase !in setOf("Error", "Reconnecting")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietButton(onClick = { t.sync.action("previous", null) }, enabled = usable, modifier = Modifier.controlFocus().heightIn(min = 48.dp).probe("together-previous")) { Text(tr("Previous")) }
            val playing = state.phase == "Playing"
            Button(onClick = { t.sync.action(if (playing) "pause" else "play", null) }, enabled = usable, modifier = Modifier.widthIn(min = 104.dp).controlFocus().heightIn(min = 48.dp).probe("together-toggle")) { Text(if (playing) tr("Pause") else tr("Play")) }
            QuietButton(onClick = { t.sync.action("next", null) }, enabled = usable, modifier = Modifier.controlFocus().heightIn(min = 48.dp).probe("together-next")) { Text(trIn("the next title", "Next")) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("Repeat"))
            listOf(
                "RepeatNone" to trIn("repeat", "Off"),
                // For translators: repeats the title that is playing.
                "RepeatOne" to trIn("repeat", "One"),
                // For translators: repeats everything in the queue.
                "RepeatAll" to trIn("repeat", "All")
            ).forEach { (value, label) ->
                FilterChip(state.repeat == value, { t.sync.action("repeat", value) }, { Text(label) }, modifier = Modifier.controlFocus().probe("together-repeat:$value"))
            }
            Spacer(Modifier.width(16.dp))
            // Not shown: server shuffle mode names.
            FilterChip(state.shuffle == "Shuffle", { t.sync.action("shuffle", if (state.shuffle == "Shuffle") "Sorted" else "Shuffle") }, { Text(tr("Shuffle")) },
                modifier = Modifier.controlFocus().probe("together-shuffle"))
        }
        Text(tr("Group queue"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        if (state.queue.isEmpty()) Text(tr("Play a movie or episode while you're in this group, and it starts for everyone."), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.probe("together-queue-empty"))
        state.queue.forEach { row ->
            val title = row.title ?: if (row.titleUnavailable) tr("Title unavailable") else tr("Loading…")
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (row.current) tr("Now playing") + " · " + title else title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!row.current) TextButton(onClick = { t.sync.action("select-entry", row.id) }, modifier = Modifier.controlFocus().probe("together-select:${row.id}")) { Text(tr("Play")) }
                TextButton(onClick = { t.sync.action("remove-entry", row.id) }, modifier = Modifier.controlFocus().probe("together-remove:${row.id}").semantics { contentDescription = tr("Remove {title} from the group queue", "title" to title) }) { Text(tr("Remove")) }
            }
        }
        Text(tr("Your settings"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        val waits = tr("The group waits for this device")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(waits, Modifier.weight(1f))
            Switch(!state.ignoreWait, { wait -> t.sync.action("ignore-wait", (!wait).toString()) },
                modifier = Modifier.controlFocus().probe("together-wait").semantics { contentDescription = waits })
        }
        QuietButton(onClick = { t.sync.action("leave", null) }, modifier = Modifier.controlFocus().heightIn(min = 48.dp).probe("together-leave")) { Text(tr("Leave group")) }
    }
}

/** SYN-08's player chip: in a group, the player says so, and Leave is one menu away. */
@Composable
internal fun DesktopSyncChip(c: DesktopController) {
    val t = c.together ?: return
    val state by t.sync.state.collectAsState()
    if (state.groupId == null) return
    var open by remember { mutableStateOf(false) }
    val opener = remember { FocusRequester() }
    val first = remember { FocusRequester() }
    Box {
        // For translators: fallback name for a Watch together group when the server didn't send one.
        val groupFallback = tr("Group")
        val label = listOfNotNull(tr("Watching together"), state.groupName ?: groupFallback, state.syncQualityLabel() ?: tr("Paused")).joinToString(" · ")
        AssistChip(onClick = { open = true }, label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            modifier = Modifier.focusRequester(opener).controlFocus().onEnter { open = true }.probe("together-chip"))
        DesktopDropdownMenu(open, { open = false }, opener, first) {
            DropdownMenuItem({ Text(if (state.ignoreWait) tr("Wait for this device") else tr("Don't wait for this device")) }, { open = false; t.sync.action("ignore-wait", (!state.ignoreWait).toString()) },
                modifier = Modifier.focusRequester(first).menuItemFocus().probe("together-chip-wait"))
            DropdownMenuItem({ Text(tr("Leave group")) }, { open = false; t.sync.action("leave", null) }, modifier = Modifier.menuItemFocus().probe("together-chip-leave"))
        }
    }
}

/** CTRL-08 and SYN's stay reminder: shown under every page but the player while something needs the viewer. */
@Composable
internal fun DesktopTogetherBar(c: DesktopController) {
    val t = c.together ?: return
    val ui by t.controller.state.collectAsState()
    val reminder = t.sync.stayReminder
    val attached = ui.controller?.takeIf { it.phase !in setOf("detached", "signed-out") }?.target
    if (reminder == null && attached == null) return
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            reminder?.let { r ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val line = when {
                        r.leaveUnconfirmed -> r.groupName?.let { tr("Leaving {group} wasn’t confirmed", "group" to it) } ?: tr("Leaving the group wasn’t confirmed")
                        else -> r.groupName?.let { tr("Still in {group}", "group" to it) } ?: tr("Still in your Watch together group")
                    }
                    Text(line, Modifier.weight(1f).probe("together-stay"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!r.leaveUnconfirmed) TextButton(onClick = t.sync::rejoinPlayback, modifier = Modifier.controlFocus().probe("together-stay-watch")) {
                        // For translators: a button: go back to watching with the group.
                        Text(tr("Watch"))
                    }
                    TextButton(onClick = { t.sync.action("leave", null) }, modifier = Modifier.controlFocus().probe("together-stay-leave")) { Text(tr("Leave")) }
                }
            }
            attached?.let { target ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(remoteProblem(ui.controller?.phase) ?: remoteNowLine(target), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.probe("remote-bar-status"))
                        Text(desktopRemoteName(target), maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = c::remoteControl, modifier = Modifier.controlFocus().probe("remote-bar-open")) { Text(tr("Remote")) }
                }
            }
        }
    }
}

internal fun remoteNowLine(target: RemoteTarget): String {
    val now = target.now ?: return REMOTE_IDLE
    val title = now.title ?: tr("Playing")
    return if (now.paused) tr("{title}, paused", "title" to title) else title
}

/** REM-04/06: the remote for the attached device. Controls keep fixed places; status has its own line. */
@Composable
internal fun DesktopRemotePage(c: DesktopController) {
    val t = c.together ?: return
    val ui by t.controller.state.collectAsState()
    val state = ui.controller
    val target = state?.target?.takeIf { state.phase !in setOf("detached", "signed-out") }
    var now by remember { mutableStateOf(t.controller.now()) }
    LaunchedEffect(Unit) { while (true) { delay(500); now = t.controller.now() } }
    DisposableEffect(target == null) {
        // Nothing attached: the page offers the list, so keep it fresh while it shows.
        t.controller.setPicker(target == null)
        onDispose { t.controller.setPicker(false) }
    }
    val inset = LocalPageInset.current
    Column(Modifier.fillMaxSize()) {
    PageHeader(tr("Remote"))
    if (target == null && ui.targets.isEmpty() && !ui.listing && remoteProblem(state?.phase) == null) {
        EmptyPage(app.pictureshow.touchActionIcon("cast"), tr("No other device is on"), tr("Open Pictureshow or another Jellyfin app on your TV or phone, on the same server. It shows here by itself."), Modifier.weight(1f).fillMaxWidth().probe("remote-none"))
        return@Column
    }
    Column(Modifier.weight(1f).widthIn(max = 860.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = inset, end = 24.dp, bottom = 32.dp).probe("remote-page"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (target == null) {
            remoteProblem(state?.phase)?.let { Text(it) }
            ui.targets.forEach { candidate ->
                val shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
                Row(Modifier.widthIn(max = 560.dp).fillMaxWidth().heightIn(min = 60.dp).controlFocus(shape, insetRing = true).probe("remote-choose:${candidate.session}").clip(shape).background(veil(.05f))
                    .clickable(role = Role.Button) { t.controller.attach(candidate) }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Icon(app.pictureshow.touchActionIcon("cast"), null, Modifier.size(22.dp))
                    Column(Modifier.weight(1f)) {
                        Text(desktopRemoteName(candidate), style = MaterialTheme.typography.bodyLarge)
                        candidate.viewerName?.takeIf { !candidate.sameViewer }?.let {
                            Text(tr("Signed in as {user}", "user" to it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Icon(app.pictureshow.touchActionIcon("chevron-right"), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            return@Column
        }
        Text(desktopRemoteName(target), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.probe("remote-target"))
        target.viewerName?.takeIf { !target.sameViewer }?.let { Text(tr("Signed in as {user}", "user" to it), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        // The status line keeps its height whatever it says, so no control moves when it changes (REM-04).
        val status = remoteProblem(state.phase) ?: remoteCommandStatus(state, now, ui.capped) ?: if (state.phase == "attached") remoteNowLine(target) else REMOTE_CHECKING
        Text(status, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.probe("remote-status"))
        val playing = target.now
        val usable = state.phase == "attached" && state.command?.fresh == true
        playing?.takeIf { it.durationTicks > 0 }?.let { n ->
            Text("${formatTicks(n.positionTicks)} / ${formatTicks(n.durationTicks)}", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.probe("remote-position"))
        }
        val canSeek = usable && playing?.canSeek == true
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietButton(onClick = t.controller::previous, enabled = usable && playing != null, modifier = Modifier.width(112.dp).controlFocus().heightIn(min = 48.dp).probe("remote-previous")) { Text(tr("Previous")) }
            QuietButton(onClick = { t.controller.seekBy(-REMOTE_STEP_TICKS) }, enabled = canSeek, modifier = Modifier.width(96.dp).controlFocus().heightIn(min = 48.dp).probe("remote-back")) { Text(tr("{n} s", "n" to "−30")) }
            val paused = playing?.paused == true
            Button(onClick = { if (paused) t.controller.play() else t.controller.pause() }, enabled = usable && playing != null,
                modifier = Modifier.width(104.dp).controlFocus().heightIn(min = 48.dp).probe("remote-toggle").semantics { stateDescription = if (paused) tr("Paused") else tr("Playing") }) { Text(if (paused) tr("Play") else tr("Pause")) }
            QuietButton(onClick = { t.controller.seekBy(REMOTE_STEP_TICKS) }, enabled = canSeek, modifier = Modifier.width(96.dp).controlFocus().heightIn(min = 48.dp).probe("remote-forward")) { Text(tr("{n} s", "n" to "+30")) }
            QuietButton(onClick = t.controller::next, enabled = usable && playing != null, modifier = Modifier.width(112.dp).controlFocus().heightIn(min = 48.dp).probe("remote-next")) { Text(trIn("the next title", "Next")) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietButton(onClick = t.controller::stop, enabled = usable && playing != null, modifier = Modifier.controlFocus().heightIn(min = 48.dp).probe("remote-stop")) { Text(tr("Stop")) }
            TextButton(onClick = t.controller::detach, modifier = Modifier.controlFocus().heightIn(min = 48.dp).probe("remote-disconnect")) { Text(tr("Disconnect")) }
        }
        Text(tr("Disconnect leaves playback running. Stop ends it."), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        DesktopRemoteVolume(t.controller, state, target, usable)
        playing?.let { n ->
            listOf("Audio" to tr("Audio"), "Subtitle" to tr("Subtitles")).forEach { (type, label) ->
                val tracks = n.tracks.filter { it.type == type }
                if (tracks.isEmpty()) return@forEach
                val reported = if (type == "Audio") n.audio else n.subtitle
                Text(label + if (reported == null) " · $REMOTE_TRACK_UNREPORTED" else "", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Not shown: server track type.
                    val offered = if (type == "Subtitle") listOf(app.pictureshow.core.control.RemoteTrack("Subtitle", -1, trIn("subtitles", "Off"))) + tracks else tracks
                    offered.forEach { track ->
                        FilterChip(remoteTrackSelected(reported, track.index), {
                            if (type == "Audio") t.controller.audio(track.index) else t.controller.subtitle(track.index)
                        }, { Text(track.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }, enabled = usable, modifier = Modifier.controlFocus().probe("remote-$type:${track.index}"))
                    }
                }
            }
        }
    }
    }
}

/** A device's report owns the value. A local draft is used only until the viewer releases the slider. */
@Composable
private fun DesktopRemoteVolume(host: RemoteControllerHost, state: RemoteControllerState, target: RemoteTarget, enabled: Boolean) {
    Text(tr("Volume"), style = MaterialTheme.typography.titleSmall)
    val reported = target.now?.volume?.takeIf { it in 0..100 }
    when {
        "SetVolume" !in target.commands ->
            Text(tr("Adjust volume on the device."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        reported == null ->
            Text(tr("This device hasn't reported a volume level."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else -> {
            var draft by remember(target.session, state.generation) { mutableStateOf<Float?>(null) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Slider(draft ?: reported.toFloat(), { draft = it }, enabled = enabled,
                    onValueChangeFinished = {
                        draft?.roundToInt()?.takeIf { it != reported }?.let(host::volume)
                        draft = null
                    },
                    valueRange = 0f..100f, modifier = Modifier.width(220.dp).controlFocus(RoundedCornerShape(8.dp), enabled = enabled)
                        .probe("remote-volume").semantics { contentDescription = tr("Device volume") })
                Text(tr("{n}%", "n" to (draft?.roundToInt() ?: reported)))
            }
        }
    }
}

internal fun desktopRemoteName(target: RemoteTarget): String = buildString {
    append(target.name)
    if (target.duplicateName) append(" (").append(target.device.takeLast(4)).append(')')
    if (target.client.isNotBlank() && !target.client.equals(target.name, ignoreCase = true)) append(" · ").append(target.client)
}

private const val REMOTE_STEP_TICKS = 300_000_000L

private fun formatTicks(ticks: Long): String {
    val total = ticks / 10_000_000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** The sidebar's Watch together and Remote entries. */
@Composable
internal fun DesktopTogetherNav(root: String?, watchTogether: () -> Unit, remoteControl: () -> Unit) {
    SidebarItem(tr("Watch together"), root == DESKTOP_ROOT_TOGETHER, "nav:together", app.pictureshow.playerActionIcon("syncplay"), watchTogether)
    SidebarItem(tr("Remote"), root == DESKTOP_ROOT_REMOTE, "nav:remote", app.pictureshow.touchActionIcon("cast"), remoteControl)
}
