/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.Context
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import app.pictureshow.core.Account
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.ClientResult
import app.pictureshow.core.DevicesClient
import app.pictureshow.core.JellyfinService
import app.pictureshow.core.ProfileLockStore
import app.pictureshow.core.SignedInDevice
import app.pictureshow.core.tr
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TvLook
import app.pictureshow.ui.TvType
import app.pictureshow.ui.look.OutlinedButton
import io.ktor.client.HttpClient
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

internal const val DEVICES_ROUTE = "devices"
internal const val ADD_DEVICE_ROUTE = "add-device"

internal enum class DeviceKind { TV, IPhone, Phone, Tablet, Computer, Browser }

/** A device as Settings lists it. [lastHere] is already worded: "Today", "December 19". */
internal data class JoinedDevice(
    val id: String,
    val name: String,
    val kind: DeviceKind,
    val lastHere: String,
    val current: Boolean = false,
    /** Whose it is, on the owner's list alone: there it holds everybody's. */
    val user: String? = null
)

internal fun signedInDevices(context: Context, http: HttpClient): (Account) -> DevicesClient = { account ->
    DevicesClient(http, ClientIdentity(deviceDisplayName(context), account.deviceId.orEmpty(), BuildConfig.VERSION_NAME))
}

/** What the page knows: null while the server is asked. */
internal class DeviceList(val owner: Boolean, val devices: List<JoinedDevice>, val failed: Boolean = false)

private suspend fun DevicesClient.read(account: Account, service: JellyfinService, here: String): DeviceList {
    // Shows less, not more, when the server won't say.
    val owner = service.ownsServer(account) == true
    return when (val answer = list(account, owner)) {
        is ClientResult.Failure -> DeviceList(owner, emptyList(), failed = true)
        is ClientResult.Success -> DeviceList(owner, answer.value.map { it.shown(here, owner) }.sortedBy { !it.current })
    }
}

private fun SignedInDevice.shown(here: String, owner: Boolean) = JoinedDevice(
    id,
    name.ifBlank { tr("Unnamed device") },
    deviceKind(name, app),
    lastHereDay(lastHere, LocalDate.now(), ZoneId.systemDefault(), Locale.getDefault()),
    current = id == here,
    user = user.takeIf { owner && it.isNotBlank() }
)

/** What names give a kind away, the narrower first. */
private val kindWords = listOf(
    DeviceKind.Browser to Regex("""browser|firefox|chrome\b|safari|\bedge\b|opera|jellyfin\sweb"""),
    DeviceKind.Tablet to Regex("""ipad|tablet|galaxy\stab"""),
    DeviceKind.IPhone to Regex("iphone"),
    DeviceKind.TV to Regex("""\btv\b|bravia|projector|roku|webos|tizen|shield|chromecast|fire\s?stick|androidtv|appletv"""),
    DeviceKind.Computer to Regex("""\bmac|windows|linux|desktop|server|(?<![a-z])pc(?![a-z])|media\splayer|kodi""")
)

/** Jellyfin keeps no kind, only names, so this is a guess that picks an icon and nothing else. */
internal fun deviceKind(name: String, app: String): DeviceKind {
    val both = "$name $app".lowercase(Locale.ROOT)
    return kindWords.firstOrNull { (_, words) -> words.containsMatchIn(both) }?.first ?: DeviceKind.Phone
}

/** "Today", "Yesterday", or the day; with the year once it isn't this one. Nothing when the server gave no time. */
internal fun lastHereDay(written: String?, today: LocalDate, zone: ZoneId, locale: Locale): String {
    val at = written?.let(::instantOf) ?: return ""
    val day = at.atZone(zone).toLocalDate()
    return when {
        // A server's clock may run ahead.
        !day.isBefore(today) -> tr("Today")
        day == today.minusDays(1) -> tr("Yesterday")
        else -> {
            val pattern = DateFormat.getBestDateTimePattern(locale, if (day.year == today.year) "MMMMd" else "yMMMMd")
            DateTimeFormatter.ofPattern(pattern, locale).format(day)
        }
    }
}

private fun instantOf(written: String): Instant? = try {
    OffsetDateTime.parse(written).toInstant()
} catch (_: DateTimeParseException) {
    null
}

private fun whenHere(device: JoinedDevice) =
    listOfNotNull(device.user, if (device.current) tr("This device") else device.lastHere).filter(String::isNotBlank).joinToString(" · ")

/** The devices of [account], read again after each change. */
@Composable
private fun devicesOf(client: DevicesClient, account: Account, again: Int): DeviceList? {
    val service: JellyfinService = koinInject()
    val identities: DeviceIdentityStore = koinInject()
    return produceState<DeviceList?>(null, account.key, again) {
        // A sign-in from before each kept its own id used this device's.
        val here = account.deviceId?.takeIf(String::isNotBlank) ?: identities.getOrCreate()
        value = client.read(account, service, here)
    }.value
}

private fun removeQuestion(device: JoinedDevice) = tr("Remove {device}?", "device" to device.name)

private fun removeConsequence() = tr("It's signed out right away. To get back in it needs a code or the password.")

private fun removeFailed() = tr("The server didn't remove it. Try again.")

@Composable
internal fun TouchDevicesScreen(devices: (Account) -> DevicesClient, account: Account, onAdd: (() -> Unit)?, onBack: () -> Unit) {
    val client = remember(account.key) { devices(account) }
    val scope = rememberCoroutineScope()
    var again by remember { mutableStateOf(0) }
    var removing by remember { mutableStateOf<JoinedDevice?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val list = devicesOf(client, account, again)
    TouchDevices(list, problem, onAdd, { removing = it }, { again++ }, onBack)
    removing?.let { device ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(removeQuestion(device)) },
            text = { Text(removeConsequence()) },
            confirmButton = {
                TextButton(
                    onClick = {
                        removing = null
                        scope.launch {
                            problem = removeFailed().takeIf { client.remove(account, device.id) is ClientResult.Failure }
                            again++
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("devices:confirm")
                ) { Text(tr("Remove"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { removing = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("Cancel")) }
            }
        )
    }
}

/** The server's owner gets every device with Remove; everybody else their own signed-in ones and who can remove one. */
@Composable
internal fun TouchDevices(
    list: DeviceList?,
    problem: String?,
    onAdd: (() -> Unit)?,
    onRemove: (JoinedDevice) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit
) = TouchPage(tr("Devices"), onBack) {
    if (onAdd != null) TouchAction(tr("Add a device"), onClick = onAdd)
    TouchMessage(problem)
    when {
        list == null -> Unit

        list.failed -> {
            TouchMessage(tr("The server didn't answer. Try again."))
            TouchSecondaryAction(tr("Try again"), onClick = onRetry)
        }

        else -> Column { list.devices.forEach { DeviceLine(it, removable = list.owner && !it.current) { onRemove(it) } } }
    }
    if (list != null && !list.failed) {
        Text(notYours(), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!list.owner) Text(tr("Whoever runs the server can remove a device."), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DeviceLine(device: JoinedDevice, removable: Boolean, onRemove: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    Icon(joinIcon(device.kind), contentDescription = null, Modifier.size(24.dp))
    Column(Modifier.weight(1f)) {
        Text(device.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(whenHere(device), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
    if (removable) {
        val removes = tr("Remove {device}", "device" to device.name)
        OutlinedButton(onRemove, Modifier.semantics { contentDescription = removes }) {
            Text(tr("Remove"), Modifier.clearAndSetSemantics {})
        }
    }
}

/** A settings page of its own on a TV. [ready] changes when rows come or go. */
@Composable
internal fun TvSettingsPage(title: String, onBack: () -> Unit, ready: Any?, content: @Composable ColumnScope.() -> Unit) {
    val focus = LocalFocusManager.current
    var held by remember { mutableStateOf(false) }
    var stood by remember { mutableStateOf(false) }
    val inFront = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value == Lifecycle.State.RESUMED
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(AppBackground).semantics { testTagsAsResourceId = true }) {
        androidx.tv.material3.Text(
            title,
            Modifier.padding(start = TvLook.marginBesideMenu, top = TvLook.marginTop).semantics { heading() },
            style = TvPageName
        )
        Box(Modifier.padding(start = TvLook.marginBesideMenu - 12.dp).widthIn(max = 480.dp).onFocusChanged { held = it.hasFocus }) {
            TvSettingsList(minimalFocusScroll = true, fill = AppBackground, content = content)
        }
    }
    // Again when the row that had the remote goes, or the first one only comes with the server's answer; not while the page
    // leaves, when the remote is already on the next one.
    LaunchedEffect(ready, held, inFront) {
        // The rows attach during layout, so a request before the first frame finds nothing.
        withFrameNanos { }
        if (!held && (inFront || !stood)) focus.moveFocus(FocusDirection.Down)
        stood = true
    }
}

@Composable
internal fun TvDevicesScreen(
    devices: (Account) -> DevicesClient,
    joining: TvJoining,
    account: Account,
    onAdd: () -> Unit,
    onBack: () -> Unit
) {
    val client = remember(account.key) { devices(account) }
    val scope = rememberCoroutineScope()
    var again by remember { mutableStateOf(0) }
    var chosen by remember { mutableStateOf<JoinedDevice?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val list = devicesOf(client, account, again)
    val findable by joining.findable.collectAsStateWithLifecycle()
    TvSettingsPage(tr("Devices"), onBack, ready = list) {
        if (joinWorks) {
            SettingsNav(tr("Add a device"), touch = false, "devices:add", onClick = onAdd)
            SettingsToggle(tr("Let new devices find this TV"), findable, touch = false, "devices:findable", change = joining::letFind)
        }
        problem?.let { SettingsNote(it, touch = false) }
        if (list?.failed == true) {
            SettingsNote(tr("The server didn't answer. Try again."), touch = false)
            SettingsNav(tr("Try again"), touch = false, "devices:retry", leaves = false) { again++ }
        }
        list?.devices?.forEach { device ->
            SettingsNav(device.name, touch = false, "devices:${device.id}", value = whenHere(device), leaves = false) { chosen = device }
        }
    }
    chosen?.let { device ->
        TvDevice(device, removable = list?.owner == true && !device.current, { chosen = null }) {
            chosen = null
            scope.launch {
                problem = removeFailed().takeIf { client.remove(account, device.id) is ClientResult.Failure }
                again++
            }
        }
    }
}

@Composable
private fun TvDevice(device: JoinedDevice, removable: Boolean, onClose: () -> Unit, onRemove: () -> Unit) {
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier.width(480.dp).background(DarkLook.panel, RoundedCornerShape(TvLook.panelRadius)).padding(24.dp).testTag("devices:one"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            androidx.tv.material3.Text(
                if (removable) removeQuestion(device) else device.name,
                Modifier.semantics { heading() },
                color = DarkLook.text,
                style = androidx.tv.material3.MaterialTheme.typography.headlineSmall
            )
            val line: @Composable (String) -> Unit = { androidx.tv.material3.Text(it, color = DarkLook.second, style = TvType.body) }
            line(if (removable) removeConsequence() else whenHere(device))
            if (!removable && !device.current) {
                line(notYours())
                line(tr("Whoever runs the server can remove a device."))
            }
            Action(
                if (removable) tr("Cancel") else tr("Close"),
                Modifier.fillMaxWidth().focusRequester(first),
                onClick = onClose
            )
            if (removable) Action(tr("Remove"), Modifier.fillMaxWidth().testTag("devices:confirm"), onClick = onRemove)
        }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            first.requestFocus()
        }
    }
}

/**
 * "Add a device" on a TV: the code comes up here once somebody picks this TV on the new device. With a PIN it is asked first,
 * and again after a while without a key (JOIN-09).
 */
@Composable
internal fun TvAddDevice(joining: TvJoining, locks: ProfileLockStore, account: Account, onBack: () -> Unit) {
    val locked = remember(account.key) { locks.lock(account.key) != null }
    // Process memory only: a restored page asks again.
    var proven by remember(account.key) { mutableStateOf(!locked) }
    // Closed here and not by the page going: nothing is composed while the app is away, and its code would stay good until then.
    val end = {
        if (locked && proven) {
            proven = false
            joining.closed()
        }
    }
    WhenAppLeaves(end)
    if (!proven) {
        ProfilePinDialog(locks, account.key, account.user.name, tv = true, { proven = true }, onPassword = null, onCancel = onBack)
        return
    }
    DisposableEffect(joining, account.key) {
        joining.opened(account, proven = locked)
        onDispose { joining.closed() }
    }
    val asked by joining.asked.collectAsStateWithLifecycle()
    val step by joining.step.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val shield by produceState(false, account.key) { value = joining.wantsAccess(account) }
    val name = remember { DeviceChoices(context).name ?: android.os.Build.MODEL }
    UntilLeftAlone(end) {
        TvSettingsPage(tr("Add a device"), onBack, ready = shield) {
            Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val line: @Composable (String) -> Unit = { androidx.tv.material3.Text(it, color = DarkLook.text, style = TvType.body) }
                line(tr("Open Pictureshow on the new phone, tablet or computer."))
                line(tr("Choose {tv} on it.", "tv" to name))
                line(tr("Then type the code that comes up here."))
            }
            JoinOnPage(step)
            if (shield) {
                SettingsToggle(
                    tr("Also hand over the access key for {server}", "server" to hostOf(account.server.url)),
                    asked?.access == true,
                    touch = false,
                    "devices:access",
                    change = joining::handAccess
                )
            }
            JoinDone(step, joining::sendAway, onBack)
        }
    }
}

private fun hostOf(url: String) = url.toUri().host ?: url
