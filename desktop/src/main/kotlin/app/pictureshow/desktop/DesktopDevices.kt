/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pictureshow.core.*
import app.pictureshow.core.offline.offlineDownloadSetDevice
import app.pictureshow.ui.WideLook
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

/** What the server says is signed in. [owner]: it's the viewer's own server, so the list is everybody's and they may remove. */
internal class DesktopDeviceList(val owner: Boolean, val devices: List<SignedInDevice>, val more: Boolean = false, val failed: Boolean = false)

/** [early]: those that were here lately. The whole list takes the owner's server a while. */
internal suspend fun DesktopController.signedInDevices(account: Account, early: (DesktopDeviceList) -> Unit = {}): DesktopDeviceList {
    // Shows less, not more, when the server won't say whose it is.
    val owner = client.ownsServer(account) == true
    val lately = if (owner) (devices.list(account, owner = true, lately = true) as? ClientResult.Success)?.value else null
    lately?.let { early(DesktopDeviceList(owner, it, more = true)) }
    return when (val answer = devices.list(account, owner)) {
        is ClientResult.Failure -> DesktopDeviceList(owner, lately.orEmpty(), failed = true)
        is ClientResult.Success -> DesktopDeviceList(owner, answer.value)
    }
}

/** "Today", "Yesterday" or the day, with the year once it isn't this one; nothing when the server gave no time. */
internal fun desktopLastHere(written: String?, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Words.locale): String {
    val day = written?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(zone).toLocalDate() }.getOrNull() } ?: return ""
    return when {
        // A server's clock may run ahead.
        !day.isBefore(today) -> tr("Today")
        day == today.minusDays(1) -> tr("Yesterday")
        else -> DateTimeFormatter.ofLocalizedPattern(if (day.year == today.year) "MMMMd" else "yMMMMd").withLocale(locale).format(day)
    }
}

/** A sign-in that only fetches downloads has an id of this shape (OFF-10). */
private const val DOWNLOADS_DEVICE = "pictureshow-dl-"

/** AUTH-24: Settings → Account → Devices. */
@Composable
internal fun DevicesSection(account: Account, c: DesktopController) {
    var open by remember(account.key) { mutableStateOf(false) }
    val opener = remember { FocusRequester() }
    SettingRow(tr("Devices"), tr("Where you're signed in on this server.")) {
        Box {
            QuietButton({ open = true }, Modifier.focusRequester(opener).controlFocus().probe("settings:devices")) { Text(tr("Show devices")) }
            DevicesSheet(open, opener, account, c) { open = false }
        }
    }
}

@Composable
private fun BoxScope.DevicesSheet(open: Boolean, opener: FocusRequester, account: Account, c: DesktopController, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var again by remember { mutableStateOf(0) }
    var removing by remember { mutableStateOf<SignedInDevice?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var gone by remember(account.key) { mutableStateOf(emptySet<String>()) }
    val list by produceState<DesktopDeviceList?>(null, account.key, open, again) {
        if (open) value = c.signedInDevices(account) { if (value == null) value = it } else { value = null; removing = null; problem = null }
    }
    val asked = removing
    DesktopSheet(open, asked?.let { tr("Remove {device}?", "device" to it.name) } ?: tr("Devices"), opener, onClose, width = WideLook.sheetWidth, side = true, tag = "devices-sheet",
        page = asked?.id ?: "list", onBack = if (asked != null) ({ removing = null }) else null) {
        if (asked != null) {
            SheetNote(tr("It's signed out right away. To get back in it needs a code or the password."))
            Row(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                QuietButton({ removing = null }, Modifier.controlFocus(allowInModal = true).probe("devices:cancel")) { Text(tr("Cancel")) }
                QuietButton({
                    busy = true
                    scope.launch {
                        // Off the list at once: reading it all again takes a while.
                        if (c.devices.remove(account, asked) is ClientResult.Success) { problem = null; gone += asked.id } else problem = tr("The server didn't remove it. Try again.")
                        busy = false
                        removing = null
                    }
                }, Modifier.controlFocus(allowInModal = true).probe("devices:confirm"), enabled = !busy) { Text(tr("Remove"), color = MaterialTheme.colorScheme.error) }
            }
            return@DesktopSheet
        }
        problem?.let { Text(it, Modifier.padding(horizontal = 12.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error) }
        val shown = list
        if (shown?.failed == true && shown.devices.isEmpty()) {
            SheetNote(tr("The server didn't answer. Try again."))
            QuietButton({ again++ }, Modifier.padding(horizontal = 12.dp).controlFocus(allowInModal = true).probe("devices:retry")) { Text(tr("Try again")) }
        }
        when {
            shown == null -> SheetNote(tr("Asking the server…"))
            shown.failed && shown.devices.isEmpty() -> Unit
            else -> {
                val here = account.deviceId?.takeIf(String::isNotBlank) ?: c.installationDevice
                val fetching = offlineDownloadSetDevice(c.installationDevice, account.server.id, account.user.id)
                // This computer first, its downloads' own sign-in under it. Neither is removed here: Sign out does both.
                shown.devices.filter { it.id !in gone }.sortedBy { when (it.id) { here -> 0; fetching -> 1; else -> 2 } }.forEach { device ->
                    val own = device.id == here || device.id == fetching
                    DeviceRow(device, listOfNotNull(
                        device.user.takeIf { shown.owner && it.isNotBlank() },
                        tr("Downloads").takeIf { device.id.startsWith(DOWNLOADS_DEVICE) },
                        if (own) tr("This computer") else desktopLastHere(device.lastHere)
                    ).filter(String::isNotBlank).joinToString(" · "), if (shown.owner && !own) ({ removing = device }) else null)
                }
                if (shown.more) SheetNote(tr("Asking the server…")) else if (shown.failed) SheetNote(tr("Only recent devices are shown."))
                SheetDivider()
                SheetNote(tr("Not one of yours? Change your password. That signs your other devices out."))
                if (!shown.owner) SheetNote(tr("Whoever runs the server can remove a device."))
            }
        }
    }
}

@Composable
private fun DeviceRow(device: SignedInDevice, line: String, onRemove: (() -> Unit)?) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 6.dp).probe("device:${device.id}"),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
) {
    Column(Modifier.weight(1f)) {
        Text(device.name.ifBlank { tr("Unnamed device") }, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (onRemove != null) {
        val spoken = tr("Remove {device}", "device" to device.name)
        QuietButton(onRemove, Modifier.controlFocus(allowInModal = true).probe("device-remove:${device.id}").semantics { contentDescription = spoken }) { Text(tr("Remove")) }
    }
}
