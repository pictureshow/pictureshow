/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.ui.look.OutlinedTextField
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.pictureshow.core.*

/**
 * The PIN field: digits only, masked, Enter submits. Desktop's equivalent of the remote's number pad is the keyboard's
 * number keys, so it is one field rather than a grid of buttons. It clears after each submission ([tries]).
 */
@Composable
internal fun DesktopPinField(
    tries: Int,
    enabled: Boolean,
    tag: String,
    // For translators: personal identification number, the label for a PIN field.
    label: String = tr("PIN"),
    onSubmit: (String) -> Unit
) {
    var pin by remember(tries) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    OutlinedTextField(
        pin, { pin = desktopPinInput(it) }, enabled = enabled, singleLine = true, label = { Text(label) },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (pin.isNotEmpty()) onSubmit(pin) }),
        modifier = Modifier.width(280.dp).focusRequester(focus).probe(tag)
            .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter) && pin.isNotEmpty()) { onSubmit(pin); true } else false }
            .semantics { contentDescription = commas(listOf(label, trn(pin.length, "{n} digit entered", "{n} digits entered"))) }
    )
    LaunchedEffect(tries, enabled) { if (enabled) { withFrameNanos { }; runCatching { focus.requestFocus() } } }
    Spacer(Modifier.height(4.dp))
    Button(onClick = { onSubmit(pin) }, enabled = enabled && pin.isNotEmpty(), modifier = Modifier.controlFocus(allowInModal = true).probe("$tag-ok")) { Text(tr("OK")) }
}

/** The whole-window lock (AUTH-16/18): nothing of the viewer composes behind it. */
@Composable
internal fun DesktopPinGate(c: DesktopController, modifier: Modifier = Modifier) {
    val pins by c.pins.state.collectAsState()
    val gate = pins.gate ?: return
    Box(modifier.fillMaxSize().probe("pin-gate"), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 420.dp).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(desktopPinTitle(gate), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, modifier = Modifier.evenLines().semantics { heading() })
            Text(tr("This viewer has a PIN on this computer."), Modifier.evenLines(), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            DesktopPinField(gate.tries, enabled = !gate.busy && !gate.lockedOut && gate.waitSeconds == 0, tag = "pin-gate-field", onSubmit = c.pins::submit)
            desktopPinMessage(gate)?.let { Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center, modifier = Modifier.evenLines().semantics { liveRegion = LiveRegionMode.Polite }) }
            TextButton(onClick = c::lockedUsePassword, modifier = Modifier.controlFocus().probe("pin-gate-password")) { Text(tr("Forgot the PIN? Sign in with the password"), Modifier.evenLines(), textAlign = TextAlign.Center) }
            TextButton(onClick = c::lockedSwitchUser, modifier = Modifier.controlFocus().probe("pin-gate-switch")) { Text(tr("Switch user")) }
        }
    }
}

/** Dialogs over a page: the switch question from the chooser, the current-PIN check in Settings and the new-PIN pad. */
@Composable
internal fun DesktopPinDialogs(c: DesktopController) {
    val pins by c.pins.state.collectAsState()
    pins.prompt?.let { prompt ->
        DesktopDialog(onDismissRequest = c.pins::cancelPrompt, modifier = Modifier.probe("pin-dialog"),
            title = { Text(desktopPinTitle(prompt)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopPinField(prompt.tries, enabled = !prompt.busy && !prompt.lockedOut && prompt.waitSeconds == 0, tag = "pin-dialog-field", onSubmit = c.pins::submit)
                    desktopPinMessage(prompt)?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                    if (prompt.purpose == DesktopPinPurpose.SWITCH) TextButton(onClick = { c.pins.cancelPrompt(); c.signInAgain(prompt.key) }, modifier = Modifier.controlFocus(allowInModal = true).probe("pin-dialog-password")) { Text(tr("Forgot the PIN? Sign in with the password")) }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = c.pins::cancelPrompt, modifier = Modifier.controlFocus(allowInModal = true).probe("pin-dialog-cancel")) { Text(tr("Cancel")) } })
    }
    pins.setup?.let { setup ->
        DesktopDialog(onDismissRequest = c.pins::cancelSetup, modifier = Modifier.probe("pin-setup"),
            title = { Text(if (setup.first == null) tr("Choose a PIN") else tr("Type the PIN again")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (setup.first == null) tr("{least} to {most} digits. Pictureshow asks for it before anyone opens {user} on this computer.", "least" to PROFILE_PIN_MIN, "most" to PROFILE_PIN_MAX, "user" to setup.name)
                        else tr("Type the same PIN again to turn it on for {user}.", "user" to setup.name))
                    DesktopPinField(setup.tries, enabled = true, tag = "pin-setup-field", label = desktopPinSetupLabel(setup), onSubmit = c.pins::setupEnter)
                    desktopPinSetupMessage(setup)?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = c.pins::cancelSetup, modifier = Modifier.controlFocus(allowInModal = true).probe("pin-setup-cancel")) { Text(tr("Cancel")) } })
    }
}

/** Settings rows for the current viewer's PIN (AUTH-16/19). Each viewer sets its own while it is the one signed in. */
@Composable
internal fun ProfilePinSettingsSection(state: DesktopState, c: DesktopController) {
    val account = state.account?.takeIf { it.signedIn } ?: return
    val pins by c.pins.state.collectAsState()
    if (pins.unlocked != account.key) return
    val lock = pins.locks[account.key]
    val name = account.user.name
    SettingsSection(tr("Profile PIN")) {
        SettingRow(
            if (lock == null) tr("Set a PIN") else tr("Change PIN"),
            if (lock == null) tr("Off. Anyone using this computer can open {user}.", "user" to name)
            else if (lock.askOnStart) tr("On. Asked when switching to {user}. Asks again after 5 minutes away.", "user" to name)
            else tr("On. Asked when switching to {user}.", "user" to name),
            fact = true
        ) {
            QuietButton(onClick = { c.pins.beginSetOrChange(account) }, modifier = Modifier.controlFocus().probe("settings:pin")) { Text(if (lock == null) tr("Set a PIN") else tr("Change PIN")) }
        }
        if (lock != null) {
            SettingSwitch(tr("Ask when Pictureshow opens"), if (lock.askOnStart) tr("On: the PIN is asked every time Pictureshow starts on {user}.", "user" to name) else tr("Off: asked only when someone switches to {user}.", "user" to name), lock.askOnStart, "settings:pin-ask-on-open") { c.pins.setAskOnStart(account, it) }
            SettingRow(tr("Turn off PIN"), tr("The PIN stays on this computer. Ratings, libraries and viewing hours are set for each user on your Jellyfin server.")) {
                // For translators: button to remove the profile PIN.
                QuietButton(onClick = { c.pins.beginRemove(account) }, modifier = Modifier.controlFocus().probe("settings:pin-remove")) { Text(tr("Turn off")) }
            }
        }
        pins.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

/** Returns five minutes after the last key or click. */
internal suspend fun DesktopController.untilNobodyIsHere() {
    while (true) {
        val left = PROFILE_PIN_RELOCK_AFTER_MS - viewerInput.idleMs()
        if (left <= 0) return
        kotlinx.coroutines.delay(left)
    }
}

/** AUTH-15: the server's own code, from Add a device. */
@Composable
internal fun QuickConnectApprovalSection(state: DesktopState, c: DesktopController) {
    val account = state.account?.takeIf { it.signedIn } ?: return
    val approval by c.approval.state.collectAsState()
    // A PIN typed here counts for whoever sits here now: it ends with the page, with the lock, and after five minutes without a key or a click.
    DisposableEffect(account.key) { onDispose { c.approval.close() } }
    LaunchedEffect(account.key, approval.open) {
        if (!approval.open || c.pins.lock(account.key) == null) return@LaunchedEffect
        c.untilNobodyIsHere()
        c.approval.close()
    }
    if (approval.open) {
        var code by remember { mutableStateOf("") }
        val field = remember { FocusRequester() }
        val serverName = serverDisplayName(account.server, state.rememberedServers + account.server)
        DesktopDialog(onDismissRequest = c.approval::close, modifier = Modifier.probe("approve-dialog"),
            title = { Text(tr("Enter a Quick Connect code")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        if (serverName != null) tr("On the new device, choose “Use a code”. Other Jellyfin apps call it Quick Connect. Type the 6 characters it shows here, and it's signed in as {user} on {server}.", "user" to account.user.name, "server" to serverName)
                        else tr("On the new device, choose “Use a code”. Other Jellyfin apps call it Quick Connect. Type the 6 characters it shows here, and it's signed in as {user}.", "user" to account.user.name)
                    )
                    // For translators: a warning. "it" is the device the code is from.
                    Text(tr("Only type a code from a device you know: it can then do everything {user} can.", "user" to account.user.name))
                    OutlinedTextField(code, { code = it.take(32); c.approval.edited() }, singleLine = true, label = { Text(tr("Code")) }, enabled = !approval.busy,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { c.approval.approve(code) }),
                        modifier = Modifier.fillMaxWidth().focusRequester(field).probe("approve-code"))
                    approval.result?.let { Text(desktopApprovalText(it, approval.approvedAs), color = if (it == QuickConnectApprovalResult.APPROVED) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.probe("approve-result")) }
                }
            },
            confirmButton = { Button(onClick = { c.approval.approve(code) }, enabled = !approval.busy && code.isNotBlank(), modifier = Modifier.controlFocus(allowInModal = true).probe("approve-submit")) { Text(if (approval.busy) tr("Approving…") else tr("Approve")) } },
            dismissButton = { TextButton(onClick = c.approval::close, modifier = Modifier.controlFocus(allowInModal = true).probe("approve-close")) { Text(if (approval.result == QuickConnectApprovalResult.APPROVED) tr("Done") else tr("Cancel")) } })
        LaunchedEffect(Unit) { withFrameNanos { }; runCatching { field.requestFocus() } }
    }
}

/** The setup field's label: the second entry is a confirmation, not another new PIN (pilot 172). */
internal fun desktopPinSetupLabel(setup: DesktopPinSetup): String = if (setup.first == null) tr("New PIN") else tr("Confirm PIN")
