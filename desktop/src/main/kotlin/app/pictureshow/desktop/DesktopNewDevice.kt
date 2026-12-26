/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import app.pictureshow.core.*
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val BETWEEN_LOOKS = 3_600_000L

/** One file for everybody on this computer. Losing it costs one look that asks about nobody. */
internal class DesktopKnownDevices(private val file: File) : KnownDevicesStore {
    @Serializable
    private data class Kept(val known: Map<String, KnownDevices> = emptyMap())

    private val json = Json { ignoreUnknownKeys = true }
    private var kept = runCatching { json.decodeFromString<Kept>(file.readText()) }.getOrDefault(Kept())

    @Synchronized override fun known(account: Account): KnownDevices? = kept.known[account.key]
    @Synchronized override fun keep(account: Account, known: KnownDevices) = write(kept.copy(known = kept.known + (account.key to known)))

    private fun write(next: Kept) {
        kept = next
        runCatching { atomicPrivateWrite(file, json.encodeToString(next).toByteArray()) }
    }
}

/** Says once that a new device is signed in as [account] (JOIN-10). [quiet]: a film is on, or the devices are on screen anyway. */
@Composable
internal fun NewDeviceQuestion(account: Account, c: DesktopController, quiet: Boolean) {
    var asking by remember(account.key) { mutableStateOf(emptyList<SignedInDevice>()) }
    var owner by remember(account.key) { mutableStateOf(false) }
    LaunchedEffect(account.key) {
        var looked: Long? = null
        while (true) {
            val now = System.nanoTime() / 1_000_000
            // Somebody let in on this computer since the look isn't asked about.
            asking = c.knownDevices.stillNew(account, asking)
            if (asking.isEmpty() && !c.outOfSight.value && looked.let { it == null || now - it >= BETWEEN_LOOKS }) {
                val here = account.deviceId?.takeIf(String::isNotBlank) ?: c.installationDevice
                c.devices.lookForNew(account, c.client.ownsServer(account), here, c.knownDevices, System.currentTimeMillis())?.let {
                    looked = now
                    owner = it.owner
                    asking = it.devices
                }
            }
            delay(BETWEEN_LOOKS / 6)
        }
    }
    val scope = rememberCoroutineScope()
    var failed by remember { mutableStateOf<String?>(null) }
    val device = remember(asking, quiet) { c.knownDevices.stillNew(account, asking).firstOrNull() }
    if (device != null && !quiet && failed == null) {
        fun answer(remove: Boolean) {
            asking = asking.filter { it.id != device.id }
            if (!remove) return c.knownDevices.know(account, device.id)
            scope.launch {
                if (c.devices.remove(account, device) is ClientResult.Success) return@launch c.knownDevices.know(account, device.id)
                // Still in, so the question comes back.
                failed = tr("The server didn't remove it. Try again.")
                asking = listOf(device) + asking
            }
        }
        NewDeviceDialog(device.name.ifBlank { tr("Unnamed device") }, account.user.name, { answer(remove = false) }, { answer(remove = true) }.takeIf { owner })
    }
    failed?.takeUnless { quiet }?.let {
        DesktopDialog({ failed = null }, { TextButton({ failed = null }, Modifier.controlFocus(allowInModal = true)) { Text(tr("Close")) } }, text = { Text(it) })
    }
}

/** Escape or a click beside it isn't an answer. */
@Composable
internal fun NewDeviceDialog(name: String, person: String, onKeep: () -> Unit, onRemove: (() -> Unit)?) = DesktopDialog(
    onDismissRequest = {}, modifier = Modifier.probe("new-device"),
    title = { Text(tr("New device: {device}", "device" to name)) },
    text = {
        Text(
            if (onRemove != null) tr("It signed in as {person}. If you don't know this device, remove it.", "person" to person)
            else tr("It signed in as {person}. If you don't know this device, tell whoever runs the server: they can remove it.", "person" to person)
        )
    },
    dismissButton = onRemove?.let {
        { TextButton(it, Modifier.controlFocus(allowInModal = true).probe("new-device:remove")) { Text(tr("Remove"), color = MaterialTheme.colorScheme.error) } }
    },
    confirmButton = {
        TextButton(onKeep, Modifier.controlFocus(allowInModal = true).probe("new-device:keep")) { Text(if (onRemove != null) tr("It's mine") else tr("OK")) }
    }
)
