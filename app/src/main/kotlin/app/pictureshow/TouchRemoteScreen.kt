/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.pictureshow.core.control.REMOTE_TEXT_LIMIT
import app.pictureshow.core.control.RemoteNowPlaying
import app.pictureshow.core.control.RemoteTarget
import app.pictureshow.core.control.RemoteTrack
import app.pictureshow.core.control.remoteTrackSelected
import app.pictureshow.core.counted
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.core.trn
import app.pictureshow.ui.look.OutlinedButton
import app.pictureshow.ui.look.OutlinedTextField
import app.pictureshow.ui.look.Slider

internal fun remoteTargetLabel(target: RemoteTarget): String = buildString {
    append(target.name)
    if (target.duplicateName) append(" (").append(target.device.takeLast(4)).append(')')
}

/** The signed-in account is supporting context, never part of the device's name. */
internal fun remoteTargetViewerName(target: RemoteTarget): String? = target.viewerName?.takeIf { !target.sameViewer && it.isNotBlank() }

@Composable
internal fun RemoteTargetViewer(target: RemoteTarget) {
    remoteTargetViewerName(target)?.let {
        Text(
            tr("Signed in as {user}", "user" to it),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Which app is open there, where it isn't Pictureshow and the device's name doesn't already say. */
internal fun remoteTargetApp(target: RemoteTarget): String? =
    target.client.takeIf { it.isNotBlank() && !it.startsWith("Pictureshow") && !target.name.contains(it, ignoreCase = true) }

internal fun remoteTargetDetail(target: RemoteTarget): String = when {
    target.now?.title != null && target.now?.paused == true -> tr("{title}, paused", "title" to target.now?.title)
    target.now?.title != null -> tr("Playing {title}", "title" to target.now?.title)
    target.now != null -> tr("In use")
    else -> tr("Ready")
}

internal fun remoteClock(ticks: Long): String {
    val total = ticks / 10_000_000
    val hours = total / 3_600
    val minutes = (total % 3_600) / 60
    val seconds = total % 60
    fun two(value: Long) = value.toString().padStart(2, '0')
    return if (hours > 0) "$hours:${two(minutes)}:${two(seconds)}" else "$minutes:${two(seconds)}"
}

/** Stays in reach while browsing. It shows what the TV reports and opens the remote; it sends nothing itself. */
@Composable
internal fun TouchRemoteBar(state: RemoteControllerUi, nowMs: Long, onOpen: () -> Unit) {
    val target = state.controller?.target ?: return
    val line = remoteProblem(state.controller.phase)?.let { tr("Needs attention") }
        ?: remoteCommandStatus(state.controller, nowMs, state.capped)
        ?: target.now?.let { now ->
            val title = now.title ?: tr("Playing")
            if (now.paused) tr("{title}, paused", "title" to title) else title
        }
        ?: tr("Nothing playing")
    Surface(
        onClick = onOpen,
        tonalElevation = 3.dp,
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).testTag("remote:bar").semantics {
            liveRegion = LiveRegionMode.Polite
        }
    ) {
        Box {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = touchMargin(), vertical = 8.dp).heightIn(min = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(touchActionIcon("cast"), null, Modifier.size(24.dp).testTag("remote:bar-icon"))
                Column(Modifier.weight(1f)) {
                    // Status owns its line. Device/account length cannot consume its room.
                    Text(
                        line,
                        Modifier.testTag("remote:bar-status"),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        remoteTargetLabel(target),
                        Modifier.testTag("remote:bar-target"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(touchActionIcon("chevron-right"), null, Modifier.size(24.dp).testTag("remote:bar-chevron"))
            }
            HorizontalDivider(Modifier.testTag("remote:bar-divider"), color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TouchRemoteScreen(state: RemoteControllerUi, host: RemoteControllerHost, onChoose: () -> Unit, onBack: () -> Unit) {
    val controller = state.controller
    val target = controller?.target
    val attached = controller?.phase == "attached"
    val ready = attached && controller?.command?.fresh == true
    val now = target?.now?.takeIf { attached }
    val problem = remoteProblem(controller?.phase)
    val status = remoteCommandStatus(controller, host.now(), state.capped)
    TouchPage(target?.let(::remoteTargetLabel) ?: tr("Remote"), onBack) {
        Column(
            modifier = Modifier.fillMaxWidth().testTag("touch:remote"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (problem != null) {
                Text(problem, modifier = Modifier.testTag("remote:problem").semantics { liveRegion = LiveRegionMode.Polite })
                val replacement = state.targets.firstOrNull { it.session == controller?.replacement && it.device == target?.device }
                if (controller?.phase == "target-restarted" && replacement != null) {
                    Button(onClick = { host.attach(replacement) }, modifier = Modifier.heightIn(min = 48.dp).testTag("remote:reconnect")) {
                        Text(tr("Reconnect"))
                    }
                }
            }
            if (target == null) {
                // P-16: say what this screen is for before asking for a TV.
                Text(
                    tr("Control Pictureshow on a TV from this device. The TV needs to be on and signed in to this server."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("remote:intro")
                )
                Button(onClick = onChoose, modifier = Modifier.heightIn(min = 48.dp).testTag("remote:choose")) { Text(tr("Choose a TV")) }
                return@Column
            }
            RemoteTargetViewer(target)
            RemoteStatusSlot(status, attached, ready, now == null)
            now?.let { RemoteTransport(it, ready, host) }
            if ("MoveUp" in target.commands) RemoteDpad(ready, host)
            if ("SendString" in target.commands) RemoteText(ready, host)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { host.detach() },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("remote:disconnect").semantics {
                        contentDescription = tr("Disconnect this phone. Playback on the TV continues.")
                    }
                ) { Text(tr("Disconnect")) }
                OutlinedButton(onClick = onChoose, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("Choose another TV")) }
            }
        }
    }
}

/** One line of state in room reserved for the longest wording, so no control moves when it comes or goes (REM-04). */
@Composable
private fun RemoteStatusSlot(status: String?, attached: Boolean, ready: Boolean, idle: Boolean) {
    Box(Modifier.fillMaxWidth()) {
        remoteStatusWordings().forEach { RemoteReservedText(it) }
        when {
            status != null -> Text(status, modifier = Modifier.testTag("remote:status").semantics { liveRegion = LiveRegionMode.Polite })
            attached && !ready -> Text(REMOTE_CHECKING, modifier = Modifier.testTag("remote:checking"))
            attached && idle -> Text(REMOTE_IDLE, modifier = Modifier.testTag("remote:idle"))
        }
    }
}

@Composable
private fun RemoteReservedText(wording: String) {
    Text(wording, Modifier.alpha(0f).clearAndSetSemantics {})
}

@OptIn(ExperimentalLayoutApi::class)
private val REMOTE_SEEK_HEIGHT = 48.dp

@Composable
private fun RemoteTransport(now: RemoteNowPlaying, ready: Boolean, host: RemoteControllerHost) {
    Text(now.title ?: tr("Playing"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("remote:title"))
    Box(Modifier.fillMaxWidth()) {
        val position = remoteClock(now.positionTicks)
        val length = remoteClock(now.durationTicks)
        val paused = tr("{position} of {total}, paused", "position" to position, "total" to length)
        RemoteReservedText(paused)
        Text(
            if (now.paused) paused else tr("{position} of {total}", "position" to position, "total" to length),
            modifier = Modifier.testTag("remote:position")
        )
    }
    var drag by remember(now.item) { mutableStateOf<Float?>(null) }
    if (now.canSeek && now.durationTicks > 0) {
        Slider(
            value = drag ?: (now.positionTicks.toFloat() / now.durationTicks).coerceIn(0f, 1f),
            onValueChange = { drag = it },
            onValueChangeFinished = {
                drag?.let { host.seekTo((it * now.durationTicks).toLong()) }
                drag = null
            },
            enabled = ready,
            modifier = Modifier.fillMaxWidth().height(REMOTE_SEEK_HEIGHT).testTag("remote:seek").semantics {
                contentDescription = tr("Position on the TV")
                stateDescription = remoteClock(now.positionTicks)
            }
        )
    } else {
        // REM-04: a second quick tap lands on the control the first one hit, so the row stays put when seeking comes and goes.
        Spacer(Modifier.height(REMOTE_SEEK_HEIGHT))
    }
    // Fixed places, learned by position: Pause never trades lines with its neighbours at any font, and a title that can't
    // seek keeps the gaps. Marks and short numbers don't grow past their cells the way words do.
    Row(Modifier.fillMaxWidth().testTag("remote:transport"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val cell = Modifier.weight(1f)
        RemoteMarkButton("previous", tr("Previous"), ready, "remote:previous", cell) { host.previous() }
        if (now.canSeek) {
            RemoteSeekButton("\u221210", tr("Back 10 seconds"), ready, "remote:back", cell) { host.seekBy(-100_000_000) }
        } else {
            Spacer(cell)
        }
        Button(
            onClick = { if (now.paused) host.play() else host.pause() },
            enabled = ready,
            contentPadding = PaddingValues(0.dp),
            modifier = cell.heightIn(min = 48.dp).testTag("remote:playpause").semantics {
                contentDescription = if (now.paused) tr("Play") else tr("Pause")
                stateDescription = if (now.paused) tr("Paused") else tr("Playing")
            }
        ) { Icon(touchActionIcon(if (now.paused) "play" else "pause"), contentDescription = null) }
        if (now.canSeek) {
            RemoteSeekButton("+30", tr("Forward 30 seconds"), ready, "remote:forward", cell) { host.seekBy(300_000_000) }
        } else {
            Spacer(cell)
        }
        RemoteMarkButton("next", trIn("the next title", "Next"), ready, "remote:next", cell) { host.next() }
    }
    // Apart, at the far end as in the player: it ends the viewing, so a slip on the row above can't reach it.
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        RemoteButton(tr("Stop"), ready, "remote:stop") { host.stop() }
    }
    val audio = now.tracks.filter { it.type == "Audio" }
    val subtitles = now.tracks.filter { it.type == "Subtitle" }
    if (audio.size > 1) {
        RemoteTrackHeading(tr("Audio"), reported = now.audio != null)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            audio.zip(remoteTrackLabels(audio)).forEach { (track, label) ->
                RemoteTrackButton(label, remoteTrackSelected(now.audio, track.index), ready) { host.audio(track.index) }
            }
        }
    }
    if (subtitles.isNotEmpty()) {
        RemoteTrackHeading(tr("Subtitles"), reported = now.subtitle != null)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RemoteTrackButton(trIn("subtitles", "Off"), remoteTrackSelected(now.subtitle, -1), ready) { host.subtitle(-1) }
            subtitles.zip(remoteTrackLabels(subtitles)).forEach { (track, label) ->
                RemoteTrackButton(label, remoteTrackSelected(now.subtitle, track.index), ready) { host.subtitle(track.index) }
            }
        }
    }
}

/** The same names as the player's own track lists; the server's wording only for a stream it didn't describe. */
internal fun remoteTrackLabels(tracks: List<RemoteTrack>): List<String> {
    val streams = tracks.mapNotNull(RemoteTrack::stream)
    return if (streams.size == tracks.size) trackLabels(streams) else tracks.map(RemoteTrack::label)
}

/**
 * Nothing shows as selected until the TV reports a track, and null isn't Off: the TV may well be showing subtitles it chose
 * by itself. The note takes its room either way, on the heading's own line, so a first pick moves nothing (REM-04).
 */
@Composable
private fun RemoteTrackHeading(title: String, reported: Boolean) {
    val note = "$title \u00b7 $REMOTE_TRACK_UNREPORTED"
    Box(Modifier.fillMaxWidth()) {
        RemoteReservedText(note)
        Text(if (reported) title else note, modifier = Modifier.semantics { heading() })
    }
}

/**
 * The current choice is a filled state rather than a disabled one, whether or not commands can go yet: it is the answer to
 * "what is on", not an option that's unavailable. Both states keep one width, so a change of track moves nothing (REM-04).
 * The border carries the state against the page, where the fill alone is 2:1. There's nothing to do on the current choice,
 * so a screen reader isn't offered an action.
 */
@Composable
private fun RemoteTrackButton(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    if (selected) {
        FilledTonalButton(
            onClick = {},
            modifier = Modifier.heightIn(min = 48.dp).clearAndSetSemantics {
                this.selected = true
                text = AnnotatedString(label)
            },
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary)
        ) { Text(label) }
    } else {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.heightIn(min = 48.dp).semantics {
                this.selected = false
                stateDescription = tr("Not selected")
            }
        ) { Text(label) }
    }
}

@Composable
private fun RemoteButton(label: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = 48.dp).testTag(tag)
    ) { Text(label) }
}

/** A transport cell: its size comes from the grid, so it drops the button's own padding and minimum. Its name is its label. */
@Composable
private fun RemoteCell(
    name: String,
    enabled: Boolean,
    tag: String,
    modifier: Modifier,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(0.dp),
        modifier = modifier.heightIn(min = 48.dp).testTag(tag).semantics { contentDescription = name }
    ) { content() }
}

@Composable
private fun RemoteMarkButton(mark: String, name: String, enabled: Boolean, tag: String, modifier: Modifier, onClick: () -> Unit) {
    RemoteCell(name, enabled, tag, modifier, onClick) { Icon(touchActionIcon(mark), contentDescription = null) }
}

@Composable
private fun RemoteSeekButton(amount: String, name: String, enabled: Boolean, tag: String, modifier: Modifier, onClick: () -> Unit) {
    RemoteCell(name, enabled, tag, modifier, onClick) {
        Text(amount, Modifier.clearAndSetSemantics {}, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun RemoteDpad(ready: Boolean, host: RemoteControllerHost) {
    var open by rememberSaveable { mutableStateOf(false) }
    OutlinedButton(onClick = { open = !open }, modifier = Modifier.heightIn(min = 48.dp).testTag("remote:dpad-toggle")) {
        Text(if (open) tr("Hide TV navigation") else tr("Navigate the TV"))
    }
    if (!open) return
    Text(tr("Moves around Pictureshow on the TV. It doesn't control the TV's own menus."))
    // A cross, found by the thumb without reading. Left stays left in a language read from the right.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("remote:cross"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // For translators: a direction on the remote, beside Up, Down, Left and Right.
            RemoteArrow(-90f, tr("Up"), ready, "remote:up") { host.navigate("MoveUp") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // For translators: a direction on the remote, beside Up, Down, Left and Right.
                RemoteArrow(180f, tr("Left"), ready, "remote:left") { host.navigate("MoveLeft") }
                Button(
                    onClick = { host.navigate("Select") },
                    enabled = ready,
                    shape = CircleShape,
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.size(REMOTE_CROSS_CELL).testTag("remote:select")
                ) { Text(tr("OK"), maxLines = 1, softWrap = false) }
                // For translators: a direction on the remote, beside Up, Down, Left and Right.
                RemoteArrow(0f, tr("Right"), ready, "remote:right") { host.navigate("MoveRight") }
            }
            // For translators: a direction on the remote, beside Up, Down, Left and Right.
            RemoteArrow(90f, tr("Down"), ready, "remote:down") { host.navigate("MoveDown") }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        RemoteButton(tr("Go back"), ready, "remote:tv-back") { host.navigate("Back") }
        // For translators: opens the Home page of Pictureshow on the TV.
        RemoteButton(tr("Home"), ready, "remote:home") { host.navigate("GoHome") }
    }
}

private val REMOTE_CROSS_CELL = 72.dp

@Composable
private fun RemoteArrow(turn: Float, name: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier.size(REMOTE_CROSS_CELL).testTag(tag).semantics { contentDescription = name }
    ) { Icon(touchActionIcon("chevron-right"), contentDescription = null, Modifier.rotate(turn)) }
}

@Composable
private fun RemoteText(ready: Boolean, host: RemoteControllerHost) {
    var value by rememberSaveable { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    val helper = tr("Works when the TV has its search screen open. Passwords can't be typed from here.")
    val error = trn(
        REMOTE_TEXT_LIMIT,
        "That can't be sent. Use up to {n} character on one line.",
        "That can't be sent. Use up to {n} characters on one line.",
        "n" to counted(REMOTE_TEXT_LIMIT)
    )
    val submit: () -> Unit = {
        if (ready && value.isNotBlank()) {
            if (host.text(value)) value = "" else failed = true
        }
    }
    OutlinedTextField(
        value,
        {
            value = it
            failed = false
        },
        label = { Text(tr("Search on the TV")) },
        singleLine = true,
        enabled = ready,
        isError = failed,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { submit() }),
        trailingIcon = {
            IconButton(
                onClick = submit,
                enabled = ready && value.isNotBlank(),
                modifier = Modifier.size(48.dp).testTag("remote:send")
            ) {
                Icon(touchActionIcon("send"), tr("Send to TV"), Modifier.size(24.dp))
            }
        },
        supportingText = {
            // Reserve both localized wraps in the native supporting slot; only the current line is spoken.
            Box(Modifier.fillMaxWidth()) {
                RemoteReservedText(helper)
                RemoteReservedText(error)
                Text(if (failed) error else helper, Modifier.semantics { if (failed) liveRegion = LiveRegionMode.Polite })
            }
        },
        modifier = Modifier.fillMaxWidth().testTag("remote:text")
    )
}
