/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.control.CastCapability
import app.pictureshow.core.control.CastTrackControl
import app.pictureshow.core.control.RemoteTarget
import app.pictureshow.core.imageUrl
import app.pictureshow.core.sentences
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.core.trn
import app.pictureshow.ui.look.FilterChip
import app.pictureshow.ui.look.OutlinedButton
import app.pictureshow.ui.look.Slider
import app.pictureshow.ui.look.Switch

private const val TEN_SECONDS_TICKS = 100_000_000L
private const val THIRTY_SECONDS_TICKS = 300_000_000L

internal fun castPlayItem(server: Server, item: MediaItem) = CastPlayItem(
    id = item.id,
    title = item.name,
    imageUrl = imageUrl(server, item, width = 960, wide = true),
    durationMs = item.runTimeTicks?.takeIf { it > 0 }?.let { it / 10_000 }
)

/** Same-named devices stay tellable apart by a fragment of their opaque id, never by an address. */
internal fun castRouteLabel(route: CastRoute, all: List<CastRoute>): String =
    if (all.count { it.name == route.name } > 1) "${route.name} (${route.id.takeLast(4)})" else route.name

/** Why the Cast section can't list devices, and what fixes it. Null when it can. */
internal fun castCapabilityMessage(state: String): String? = when (state) {
    "os-too-old" -> tr("Google Cast needs a newer version of Android on this device.")
    "browser-unsupported" -> tr("Google Cast doesn't work in this browser.")
    "services-missing" ->
        tr("Google Cast needs Google Play services, which this device doesn't have. TVs signed in to this server still work.")
    "services-update-required" -> tr("Google Cast needs a newer version of Google Play services.")
    "viewer-disabled" -> tr("Google Cast is turned off.")
    "permission-denied" -> tr("Pictureshow needs permission to find devices on your local network.")
    "searching" -> tr("Looking for Cast devices…")
    "no-targets" -> tr("No Cast devices found. Check that this device and the TV are on the same Wi-Fi.")
    else -> null
}

/** Why the receiver can't reach this server. It fetches the video itself, from its own place on the network. */
internal fun castReachMessage(category: String): String = when (category) {
    "loopback" -> tr("This server's address only works on this device, so the TV can't reach it. Use an address the TV can reach.")
    "link-local" -> tr("This server's address only works directly between two devices, so the TV can't reach it. Use its network address.")
    "sender-vpn" -> tr("This server is reached through this device's VPN, and the TV isn't on that VPN. Use an address the TV can reach.")
    else -> tr("The TV can't reach this server's address. Use an address the TV can reach.")
}

/**
 * The likely reason a receiver never got going, and what to try. It's a guess and reads as one: this app can't see the
 * receiver's side of the network, and a working address on this device says nothing about that device.
 */
private fun castUnreachableHint(device: String) = tr(
    "It may not be able to reach your server at the address this device uses. Try adding your server by an address {device} can reach.",
    "device" to device
)

/** What happened to a handoff, in the viewer's terms. */
internal fun castRecoveryMessage(recovery: String?, device: String): String = when (recovery) {
    "unsupported-media" -> tr("{device} can't play this.", "device" to device)
    "receiver-load-failed" -> sentences(listOf(tr("{device} couldn't load this.", "device" to device), castUnreachableHint(device)))
    "receiver-timeout" -> sentences(listOf(tr("{device} didn't start in time.", "device" to device), castUnreachableHint(device)))
    "receiver-interrupted" -> tr("Something else started on {device}.", "device" to device)
    "server-unreachable" -> tr("Couldn't reach your server.")
    "quick-connect-off" ->
        tr("Casting needs Quick Connect, and it's off on this server. Its admin can turn it on in the server's settings.")
    "link-lost" -> tr("Lost the connection to {device}.", "device" to device)
    "connect-failed" -> tr("Couldn't connect to {device}. Make sure it's on and on this Wi-Fi.", "device" to device)
    "route-gone" -> tr("{device} isn't available any more. Make sure it's on and on this Wi-Fi.", "device" to device)
    "cancelled" -> tr("Cancelled.")
    else -> tr("Couldn't play on {device}.", "device" to device)
}

internal fun castNoticeMessage(notice: String?, device: String): String? = when (notice) {
    "receiver-finished" -> tr("Finished playing on {device}.", "device" to device)
    "receiver-stopped" -> tr("Playback stopped on {device}.", "device" to device)
    "receiver-error" -> tr("{device} stopped because of a playback error.", "device" to device)
    "receiver-taken" -> tr("Something else is now playing on {device}.", "device" to device)
    "receiver-continues" -> tr("Still playing on {device}. This device isn't connected to it.", "device" to device)
    "link-lost" -> tr("Lost the connection to {device}. It may still be playing.", "device" to device)
    "connect-failed" -> tr("Couldn't connect to {device}. Make sure it's on and on this Wi-Fi.", "device" to device)
    else -> null
}

/** Why picking a device started nothing, and what to do first. */
internal fun castPickRefusalMessage(reason: String, device: String): String = when (reason) {
    "detached-elsewhere" -> tr(
        "Still playing on {device}. Open it from the Cast bar and reconnect or forget it before casting somewhere else.",
        "device" to device
    )
    "link-not-ready" -> tr("Reconnecting to {device}. Try again in a moment.", "device" to device)
    "handoff-busy" -> tr("{device} is still starting or stopping. Try again in a moment.", "device" to device)
    else -> tr("Couldn't start casting. Try again in a moment.")
}

/** One line for the bar, read only from what the receiver last said. */
internal fun castStatusLine(ui: CastUi): String? {
    val cast = ui.cast ?: return null
    val device = ui.deviceName ?: tr("Cast device")
    val observed = cast.observed
    return when {
        cast.owner.candidate != null -> tr("Starting on {device}…", "device" to device)

        cast.owner.owner.kind != "cast" -> null

        cast.owner.phase == "returning" -> tr("Stopping on {device}…", "device" to device)

        cast.owner.phase == "disconnected" -> tr("{device}: not connected", "device" to device)

        cast.link == "suspended" -> tr("{device}: reconnecting…", "device" to device)

        observed == null -> tr("{device}: checking…", "device" to device)

        else -> {
            // For translators: what the Cast device is playing, where it doesn't say what.
            val title = ui.title ?: tr("Playing")
            when (observed.playerState) {
                "paused" -> tr("{device}: {title}, paused", "device" to device, "title" to title)
                "buffering", "loading" -> tr("{device}: {title}, loading", "device" to device, "title" to title)
                else -> tr("{device}: {title}", "device" to device, "title" to title)
            }
        }
    }
}

/** The mark fills only for this: a viewing on the Cast device, connected and answering, with nothing starting or stopping it. */
internal fun castIsCasting(ui: CastUi): Boolean {
    val cast = ui.cast ?: return false
    return cast.owner.candidate == null &&
        cast.owner.owner.kind == "cast" &&
        cast.owner.phase == "active" &&
        cast.observed != null &&
        cast.link != "suspended" &&
        cast.link != "lost"
}

internal fun Context.openAppSettings() {
    runCatching {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

internal fun Context.openPlayServicesListing() {
    runCatching {
        startActivity(
            Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=com.google.android.gms".toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

/**
 * The chooser as the app shows it: what each answer does to the sender, the Remote host and navigation. The dialog keeps
 * the request it composed with, which is what [CastSenderHost.pickJellyfin] checks a late tap against.
 */
@Composable
internal fun TouchPlayOnDialog(
    remoteState: RemoteControllerUi,
    castState: CastUi,
    cast: CastSenderHost,
    attachRemote: (RemoteTarget) -> Unit,
    pendingRemote: () -> (() -> Unit)?,
    forgetPending: () -> Unit,
    openRemote: () -> Unit,
    openCast: () -> Unit,
    /** Set for a title waiting to play: how it should start there. */
    ways: ChooserWays? = null,
    /** Set where the list is the whole answer to "where am I watching": the header's button. */
    everywhere: Boolean = false,
    onDetachRemote: () -> Unit = {},
    watchTogether: ChooserWatchTogether? = null
) {
    val castRequest = cast.chooserRequest
    val attached = remoteState.controller?.target != null
    fun close() {
        forgetPending()
        cast.closeChooser()
    }
    TouchCastChooser(
        remoteState,
        castState,
        showCast = castRequest != null,
        onThisDevice = castRequest?.let { request ->
            {
                cast.chooseThisDevice(request)
                close()
            }
        } ?: if (everywhere && (attached || !castIsCasting(castState))) {
            {
                onDetachRemote()
                close()
            }
        } else {
            null
        },
        onPickRemote = { target ->
            val picked = cast.pickJellyfin(castRequest) {
                attachRemote(target)
                pendingRemote()?.invoke()
            }
            if (picked) {
                close()
                openRemote()
            }
        },
        onPickCast = { target ->
            cast.pick(target)
            if (cast.state.value.blockedReach == null && cast.state.value.pickRefusal == null) {
                forgetPending()
                if (castRequest?.local == null) openCast()
            }
        },
        onSetCastEnabled = cast::setEnabled,
        onDismiss = ::close,
        title = when {
            everywhere -> tr("Devices")
            castRequest == null -> tr("Choose a TV")
            // For translators: heads a list of devices to play on.
            else -> tr("Play on")
        },
        extras = ChooserExtras(
            onRemote = if (everywhere && attached) {
                {
                    close()
                    openRemote()
                }
            } else {
                null
            },
            onCast = if (everywhere && castStatusLine(castState) != null) {
                {
                    close()
                    openCast()
                }
            } else {
                null
            },
            here = if (!everywhere) {
                null
            } else if (attached) {
                tr("Stop controlling the other device")
            } else {
                tr("Titles play here")
            },
            overVideo = castRequest?.local != null,
            ways = ways?.let {
                ChooserWays(it.resume, it.fromStart, it.onFromStart) { target, next ->
                    it.onQueue(target, next)
                    close()
                    openRemote()
                }
            },
            castHint = everywhere && castState.capability.canDiscover,
            watchTogether = watchTogether?.let {
                it.copy(onOpen = {
                    close()
                    it.onOpen()
                })
            }
        )
    )
}

/** Watching with other people, at the foot of the device list; [group] is the one this phone is in. */
internal data class ChooserWatchTogether(val group: String?, val onOpen: () -> Unit)

/** How a title waiting to play starts where it's sent: from its place or its beginning, or after what a TV is already playing. */
internal class ChooserWays(
    /** "Resume from 10:00"; null for a title with no place to resume, which has nothing to choose. */
    val resume: String?,
    val fromStart: Boolean,
    val onFromStart: (Boolean) -> Unit,
    val onQueue: (RemoteTarget, next: Boolean) -> Unit
)

/** What the header's list adds to the places a title can play: what is already going on, and watching together. */
internal class ChooserExtras(
    val onRemote: (() -> Unit)? = null,
    val onCast: (() -> Unit)? = null,
    val castHint: Boolean = false,
    /** What This device means here, where nothing is waiting to play. */
    val here: String? = null,
    val overVideo: Boolean = false,
    val ways: ChooserWays? = null,
    val watchTogether: ChooserWatchTogether? = null
)

/** One list of everywhere this can play: this device, TVs and other devices, and Cast. Picking is the only way to start. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TouchCastChooser(
    remote: RemoteControllerUi,
    ui: CastUi,
    showCast: Boolean,
    onThisDevice: (() -> Unit)?,
    onPickRemote: (RemoteTarget) -> Unit,
    onPickCast: (CastRoute) -> Unit,
    onSetCastEnabled: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    TouchCastChooser(
        remote,
        ui,
        showCast,
        onThisDevice,
        onPickRemote,
        onPickCast,
        onSetCastEnabled,
        onDismiss,
        title = tr("Play on")
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TouchCastChooser(
    remote: RemoteControllerUi,
    ui: CastUi,
    showCast: Boolean,
    onThisDevice: (() -> Unit)?,
    onPickRemote: (RemoteTarget) -> Unit,
    onPickCast: (CastRoute) -> Unit,
    onSetCastEnabled: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    title: String,
    extras: ChooserExtras = ChooserExtras()
) {
    val castSection = showCast && ui.capability.visible
    // A short window can't stack the sections: the TVs and devices fall below the fold, where nothing says they are (CAST-01).
    val wide = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() >= 600.dp }
    val columns = castSection && isShortTouchWindow() && wide
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        // Opened from the player, whose status and navigation bars stay hidden.
        if (extras.overVideo) SheetKeepsSystemBarsHidden()
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp).testTag("cast:chooser")) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                TextButton(onDismiss, Modifier.heightIn(min = 48.dp).offset(x = 12.dp)) {
                    Text(if (extras.here == null) tr("Cancel") else tr("Done"))
                }
            }
            // Devices come and go while this is open. A sheet stands on the bottom edge, so one that grew with its list moved every
            // row up from under a finger: "From the start" became "This device".
            val body = (if (extras.ways != null) 400.dp else 340.dp) * LocalDensity.current.fontScale.coerceAtLeast(1f)
            Column(Modifier.height(body).verticalScroll(rememberScrollState())) {
                extras.ways?.let { ways ->
                    if (ways.resume != null) {
                        FlowRow(
                            Modifier.selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(ways.resume to false, tr("From the start") to true).forEach { (name, start) ->
                                FilterChip(
                                    selected = ways.fromStart == start,
                                    onClick = { ways.onFromStart(start) },
                                    label = { Text(name) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag(if (start) "cast:from-start" else "cast:resume")
                                )
                            }
                        }
                    }
                }
                if (onThisDevice != null) {
                    ChooserRow(chooserDeviceIcon(null), tr("This device"), listOfNotNull(extras.here), "cast:this-device", onThisDevice)
                }
                extras.onRemote?.let { open ->
                    val target = remote.controller?.target
                    val name = target?.let(::remoteTargetLabel).orEmpty()
                    ChooserRow(chooserDeviceIcon(target), name, listOf(tr("Open the remote")), "devices:remote", open)
                }
                extras.onCast?.let {
                    ChooserRow(touchActionIcon("casting"), castStatusLine(ui).orEmpty(), listOf(tr("Open its controls")), "cast:open", it)
                }
                if (columns) {
                    Row(horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) { ChooserTvs(remote, extras.onRemote != null, extras.ways, onPickRemote) }
                        Column(Modifier.weight(1f)) { ChooserCast(ui, onPickCast, onSetCastEnabled) }
                    }
                } else {
                    ChooserTvs(remote, extras.onRemote != null, extras.ways, onPickRemote)
                    if (castSection) ChooserCast(ui, onPickCast, onSetCastEnabled)
                }
                if (extras.castHint && extras.onCast == null) {
                    // For translators: Play on TV is the button of that name.
                    ChooserNote(tr("To use a Cast device, choose Play on TV on a title."), Modifier.testTag("cast:hint"))
                }
                extras.watchTogether?.let {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    ChooserRow(
                        playerActionIcon("syncplay"),
                        tr("Watch together"),
                        listOf(it.group?.let { name -> tr("In {group}", "group" to name) } ?: tr("Play in step with people elsewhere")),
                        "devices:watch-together",
                        it.onOpen
                    )
                }
            }
        }
    }
}

/** A place, the way More and What to play show a row: its picture, its name, and what is going on there in quieter words. */
@Composable
private fun ChooserRow(icon: ImageVector, label: String, details: List<String>, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag(tag)
            .clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            details.forEach {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ChooserNote(text: String, modifier: Modifier = Modifier) = Text(
    text,
    modifier.padding(vertical = 8.dp),
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant
)

/** The server doesn't say what a device is, so its own name and its app's do; null is the one in the viewer's hand. */
@Composable
private fun chooserDeviceIcon(target: RemoteTarget?): ImageVector {
    val words = target?.let { "${it.name} ${it.client}".lowercase() }
    return touchActionIcon(
        when {
            words == null -> "phone"
            "tv" in words -> "tv"
            listOf("web", "browser", "desktop", "mac", "windows", "linux").any(words::contains) -> "computer"
            listOf("phone", "ipad", "tablet", "pixel", "galaxy").any(words::contains) -> "phone"
            else -> "tv"
        }
    )
}

@Composable
private fun ChooserTvs(remote: RemoteControllerUi, attachedAbove: Boolean, ways: ChooserWays?, onPickRemote: (RemoteTarget) -> Unit) {
    ChooserHeading(tr("TVs and other devices"))
    // The one being controlled has its own row above.
    val attached = remote.controller?.target?.takeIf { attachedAbove }
    val targets = remote.targets.filter { it.session != attached?.session }
    when {
        remote.listing -> ChooserNote(tr("Looking for TVs…"))

        // The list asks again by itself while this is open, so there's nothing to press.
        remote.listFailed && targets.isEmpty() -> ChooserNote(tr("Couldn't reach the server. Check your connection."))

        targets.isEmpty() -> ChooserNote(
            if (attached == null) tr("None found. Open Pictureshow on your TV and sign in.") else tr("No others found.")
        )
    }
    targets.forEach { target ->
        val viewer = remoteTargetViewerName(target)?.let { tr("Signed in as {user}", "user" to it) }
        ChooserRow(
            chooserDeviceIcon(target),
            remoteTargetLabel(target),
            listOfNotNull(viewer, remoteTargetApp(target), remoteTargetDetail(target)),
            "remote:target:${target.session}"
        ) { onPickRemote(target) }
        // Only a TV that is playing something has a next and a queue; its row itself plays the title there now.
        if (ways != null && target.now != null) {
            FlowRow(Modifier.padding(start = 28.dp)) {
                TextButton({ ways.onQueue(target, true) }, Modifier.heightIn(min = 48.dp).testTag("remote:next:${target.session}")) {
                    Text(trIn("a title on a TV", "Play next"))
                }
                TextButton({ ways.onQueue(target, false) }, Modifier.heightIn(min = 48.dp).testTag("remote:queue:${target.session}")) {
                    Text(tr("Add to queue"))
                }
            }
        }
    }
}

@Composable
private fun ChooserCast(ui: CastUi, onPickCast: (CastRoute) -> Unit, onSetCastEnabled: (Boolean) -> Unit) {
    val context = LocalContext.current
    ChooserHeading("Google Cast")
    castCapabilityMessage(ui.capability.state)?.let {
        Text(it, modifier = Modifier.testTag("cast:capability").semantics { liveRegion = LiveRegionMode.Polite })
    }
    ui.blockedReach?.let {
        Text(
            castReachMessage(it.category),
            modifier = Modifier.testTag("cast:reach").semantics {
                liveRegion =
                    LiveRegionMode.Polite
            }
        )
    }
    ui.pickRefusal?.let {
        Text(
            castPickRefusalMessage(it, ui.deviceName ?: theCastDevice()),
            modifier = Modifier.testTag("cast:pick-refused").semantics { liveRegion = LiveRegionMode.Polite }
        )
    }
    ui.routes.forEach { route ->
        ChooserRow(
            touchActionIcon("cast"),
            castRouteLabel(route, ui.routes),
            listOfNotNull(castRouteDetail(route)),
            "cast:route:${route.id.takeLast(4)}"
        ) { onPickCast(route) }
    }
    when (ui.capability.state) {
        "services-update-required" -> ChooserRecovery(tr("Update Google Play services"), context::openPlayServicesListing)

        "permission-denied" -> ChooserRecovery(tr("Open app settings"), context::openAppSettings)

        "viewer-disabled" -> ChooserRecovery(tr("Turn on Google Cast"), { onSetCastEnabled(true) }, Modifier.testTag("cast:enable"))
    }
}

@Composable
private fun ChooserHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() }
    )
}

/** The way back to being able to cast, so it reads as an action too: on the body's left edge, with its text where the rest of the body's is. */
@Composable
private fun ChooserRecovery(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(
        onClick,
        modifier.heightIn(min = 48.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
        contentPadding = PaddingValues(start = 0.dp, end = 12.dp)
    ) { Text(label) }
}

/** Some routes describe themselves with their own name, which says nothing twice. */
internal fun castRouteDetail(route: CastRoute): String? = route.detail?.takeIf { it.isNotBlank() && it != route.name }

/** What the Settings switch shows: the stored choice, or null where Cast can't be used here, so there is nothing to switch. */
internal fun castSwitchState(capability: CastCapability, stored: Boolean): Boolean? = when {
    !capability.visible -> null
    capability.state in listOf("os-too-old", "browser-unsupported", "services-missing") -> null
    else -> stored
}

/** Stays in reach while browsing. It shows what the receiver reports and opens the controls. */
@Composable
internal fun TouchCastBar(ui: CastUi, onOpen: () -> Unit) {
    val line = castStatusLine(ui) ?: return
    TextButton(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("cast:bar").semantics { liveRegion = LiveRegionMode.Polite }
    ) { Text(line) }
}

/** The next episode is already starting, so a dialog would be in the way. */
@Composable
internal fun TouchCastDroppedNotice(ui: CastUi, host: CastSenderHost) {
    val context = LocalContext.current
    LaunchedEffect(ui.droppedFrom) {
        val device = ui.droppedFrom ?: return@LaunchedEffect
        val text = tr("Didn't start on {device}, because this title finished first.", "device" to device)
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        host.droppedHandled()
    }
}

/**
 * What needs the viewer while a handoff runs or after it ends. It shows over every screen, the player included, because
 * local playback is waiting on this answer.
 */
@Composable
internal fun TouchCastAttention(ui: CastUi, host: CastSenderHost) {
    val cast = ui.cast ?: return
    val device = ui.deviceName ?: theCastDevice()
    fun dialog(
        tag: String,
        message: String,
        confirm: Pair<String, () -> Unit>?,
        dismiss: Pair<String, () -> Unit>?,
        back: (() -> Unit)? = dismiss?.second
    ): @Composable () -> Unit = {
        AlertDialog(
            onDismissRequest = { back?.invoke() },
            modifier = Modifier.testTag(tag),
            // These wait on, or ask about, a TV the viewer may not be looking at here. Only Back or a button answers.
            properties = DialogProperties(dismissOnClickOutside = false),
            text = { Text(message, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) },
            confirmButton = { confirm?.let { (label, action) -> TextButton(onClick = action) { Text(label) } } },
            dismissButton = dismiss?.let { (label, action) -> { TextButton(onClick = action) { Text(label) } } }
        )
    }
    when {
        cast.owner.candidate != null -> dialog(
            "cast:starting",
            tr("Starting on {device}…", "device" to device),
            null,
            tr("Cancel") to host::cancel
        )()

        cast.owner.phase == "failed" -> dialog(
            "cast:failed",
            castRecoveryMessage(cast.recovery, device),
            tr("Resume here") to { host.resumeHere() },
            tr("Close") to host::dismiss
        )()

        cast.owner.phase == "return-uncertain" -> dialog(
            "cast:stop-unknown",
            tr("{device} hasn't confirmed it stopped, so it may still be playing.", "device" to device),
            tr("Try again") to host::retryStop,
            // After "Stop casting" the viewer is done; playing here is offered only to who asked for that.
            if (cast.stopPurpose == "end") {
                tr("Close") to host::dismiss
            } else {
                tr("Play here anyway") to { host.resumeHere(confirmed = true) }
            },
            // Backing out isn't an answer: either one ends the session while the TV may still be playing (CAST-04b).
            back = null
        )()

        cast.owner.phase == "return-ready" && cast.stopPurpose == "ended" -> dialog(
            "cast:ended",
            castNoticeMessage(cast.notice, device) ?: tr("Playback ended on {device}.", "device" to device),
            tr("Resume here") to { host.resumeHere() },
            tr("Close") to host::dismiss
        )()
    }
}

// For translators: stands in sentences such as "Lost the connection to {device}." when the device hasn't told its name.
private fun theCastDevice(): String = tr("the Cast device")

/** A track the server doesn't describe keeps a numbered English name in the saved viewing; it is said here. */
private fun castTrackLabel(track: CastTrackControl): String {
    val audio = -track.id - 1
    val subtitle = track.id - 1
    return when (track.label) {
        "Audio $audio" -> tr("Audio {number}", "number" to audio)
        "Subtitle $subtitle" -> tr("Subtitle {number}", "number" to subtitle)
        else -> track.label
    }
}

/** The controls for what the receiver is playing. Every value comes from its last accepted status. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TouchCastScreen(ui: CastUi, host: CastSenderHost, onBack: () -> Unit) {
    val castOn by host.castEnabled.collectAsState()
    val cast = ui.cast
    val observed = cast?.observed
    val controls = ui.controls
    val device = ui.deviceName ?: tr("Cast device")
    val active = cast?.owner?.owner?.kind == "cast" && cast.owner.phase == "active"
    val ready = active && cast?.commands?.fresh == true
    val paused = observed?.playerState == "paused"
    val returning = cast?.owner?.phase == "returning"
    LaunchedEffect(cast == null) { if (cast == null) onBack() }
    Column(
        modifier = Modifier.fillMaxSize().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 560.dp)
            .verticalScroll(rememberScrollState()).padding(16.dp).testTag("touch:cast"),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TouchBack(onBack)
            Text(device, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            ui.title?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
            when {
                cast == null -> Text(tr("Nothing is casting."))
                cast.owner.phase == "disconnected" -> {
                    Text(castNoticeMessage(cast.notice, device) ?: tr("This device isn't connected to {device}.", "device" to device))
                    if (castOn) {
                        Button(onClick = host::reconnect, modifier = Modifier.heightIn(min = 48.dp).testTag("cast:reconnect")) {
                            Text(tr("Reconnect"))
                        }
                    } else {
                        Text(tr("Turn Google Cast on in Settings to reconnect."))
                    }
                    TextButton(onClick = host::dismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("Forget it")) }
                }
                observed == null -> Text(tr("Checking what {device} is doing…", "device" to device))
                else -> {
                    val position = remoteClock(observed.ticks)
                    val line = when {
                        controls?.timeline == "live" -> tr("Live")
                        observed.durationTicks != null -> tr(
                            "{position} of {total}",
                            "position" to position,
                            "total" to remoteClock(observed.durationTicks ?: 0)
                        )
                        else -> position
                    }
                    Text(line, modifier = Modifier.testTag("cast:position"))
                    when (observed.playerState) {
                        "buffering", "loading" -> Text(tr("Loading…"))
                        "paused" -> Text(tr("Paused"))
                    }
                }
            }
            if (active &&
                !ready
            ) {
                Text(
                    tr("Waiting for {device} to respond…", "device" to device),
                    modifier = Modifier.testTag("cast:waiting").semantics {
                        liveRegion =
                            LiveRegionMode.Polite
                    }
                )
            }
            if (ui.queueError) Text(tr("Couldn’t change the device’s queue. Try again."))
            if (cast?.commands?.pending?.result == "rejected") {
                Text(
                    tr("{device} didn't accept that.", "device" to device),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
            if (cast?.commands?.pending?.result == "unknown") {
                Text(
                    tr("Couldn't confirm that on {device}.", "device" to device),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
        }
        if (active) {
            if (LocalDensity.current.fontScale > 1.2f) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CastTransportButtons(
                        host,
                        paused,
                        ready && controls?.pause == true,
                        ready && controls?.seek == true,
                        Modifier.fillMaxWidth()
                    )
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CastTransportButtons(
                        host,
                        paused,
                        ready && controls?.pause == true,
                        ready && controls?.seek == true,
                        Modifier.weight(1f)
                    )
                }
            }
            val volumeLabel = tr("Volume on {device}", "device" to device)
            val muteLabel = tr("Mute")
            val volumePercent = ((ui.volume ?: 0.0) * 100).toInt()
            val percentage = trn(volumePercent, "{n} percent", "{n} percent")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("cast:volume")) {
                Text(volumeLabel, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                if (controls?.volume == false) {
                    Text(
                        tr("This device has fixed volume. Use its own volume control."),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("cast:volume-reason")
                    )
                }
                Slider(
                    value = (ui.volume ?: 0.0).toFloat(),
                    onValueChange = { host.setVolume(it.toDouble()) },
                    enabled = ready && controls?.volume == true && ui.volume != null,
                    modifier = Modifier.fillMaxWidth().testTag("cast:volume-slider").semantics {
                        contentDescription = volumeLabel
                        stateDescription = percentage
                    }
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(muteLabel, style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = ui.muted,
                        onCheckedChange = host::setMuted,
                        enabled = ready && controls?.volume == true,
                        modifier = Modifier.testTag("cast:mute").semantics { contentDescription = muteLabel }
                    )
                }
            }
            if (ui.changingTrack) Text(tr("Changing audio…"))
            ui.trackError?.let {
                Text(
                    tr("Couldn’t confirm the audio change. Check the receiver or try again."),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
            listOf("audio", "subtitle").forEach { type ->
                val tracks = controls?.tracks.orEmpty().filter { it.type == type }
                if (tracks.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (type == "audio") tr("Audio") else tr("Subtitles"),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { heading() }
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (type == "subtitle") {
                                FilterChip(
                                    selected = tracks.none { it.selected },
                                    onClick = { host.setSubtitle(null) },
                                    enabled = ready && !ui.changingTrack && observed?.commands?.contains("tracks") == true,
                                    label = {
                                        Text(trIn("subtitles", "Off"))
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                            tracks.forEach { track ->
                                FilterChip(
                                    selected = track.selected && !ui.changingTrack,
                                    onClick = { if (type == "audio") host.setAudio(track.id) else host.setSubtitle(track.id) },
                                    enabled = ready && !ui.changingTrack && track.selectable,
                                    label = { Text(castTrackLabel(track)) },
                                    leadingIcon = if (track.selected && !ui.changingTrack) ({ Text("✓") }) else null,
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("cast:track:${track.id}")
                                )
                            }
                        }
                    }
                }
            }
            val queue = host.wholeQueue(ui)
            if (queue.size > 1) {
                val there = ui.queue.map { it.entry }.toSet()
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        tr("Queue"),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() }
                    )
                    queue.forEach { item ->
                        // One that is still on its way to the device stands here already, and can be chosen once it's there.
                        val enabled = ready && !ui.changingTrack && item.entry in there
                        val alpha = if (enabled) 1f else 0.38f
                        Column(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .selectable(
                                    selected = item.entry == observed?.entry,
                                    enabled = enabled,
                                    role = Role.Button,
                                    onClick = { host.jump(item.entry) }
                                )
                                .padding(vertical = 8.dp).testTag("cast:queue:${item.entry}"),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(item.title.orEmpty(), color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
                            if (item.entry == observed?.entry) {
                                Text(
                                    tr("Now playing"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha)
                                )
                            }
                        }
                    }
                }
            }
            HorizontalDivider()
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = host::stop, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("cast:stop")) {
                    Text(tr("Stop casting"))
                }
                OutlinedButton(
                    onClick = host::playHere,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("cast:play-here")
                ) {
                    Text(tr("Play on this device"))
                }
                TextButton(
                    onClick = host::disconnect,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("cast:disconnect")
                ) {
                    Text(tr("Leave {device} playing", "device" to device))
                }
            }
        }
        if (returning) Text(tr("Stopping on {device}…", "device" to device))
    }
}

@Composable
private fun CastTransportButtons(host: CastSenderHost, paused: Boolean, canPause: Boolean, canSeek: Boolean, modifier: Modifier) {
    val back = tr("Rewind 10 seconds")
    val forward = tr("Forward 30 seconds")
    val padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
    Button(
        onClick = { if (paused) host.play() else host.pause() },
        enabled = canPause,
        contentPadding = padding,
        modifier = modifier.heightIn(min = 48.dp).testTag("cast:toggle")
    ) { Text(if (paused) tr("Play") else tr("Pause")) }
    OutlinedButton(
        onClick = { host.seekBy(-TEN_SECONDS_TICKS) },
        enabled = canSeek,
        contentPadding = padding,
        modifier = modifier.heightIn(min = 48.dp).testTag("cast:back10").semantics { contentDescription = back }
    ) {
        Text(tr("Rewind 10 s"))
    }
    OutlinedButton(
        onClick = { host.seekBy(THIRTY_SECONDS_TICKS) },
        enabled = canSeek,
        contentPadding = padding,
        modifier = modifier.heightIn(min = 48.dp).testTag("cast:forward30").semantics { contentDescription = forward }
    ) {
        Text(tr("Forward 30 s"))
    }
}
