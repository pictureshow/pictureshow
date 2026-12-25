/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.ProfileLockStore
import app.pictureshow.core.QuickConnectApprovalResult
import app.pictureshow.core.normalizeQuickConnectCode
import app.pictureshow.core.tr
import app.pictureshow.core.validQuickConnectCode
import app.pictureshow.ui.look.OutlinedTextField
import kotlinx.coroutines.launch

/** The copy for each approval outcome (AUTH-15); never a raw HTTP status or server body. */
internal fun quickConnectApprovalMessage(result: QuickConnectApprovalResult, user: String): String = when (result) {
    QuickConnectApprovalResult.APPROVED -> tr("Approved. The TV signs in as {user} in a moment.", "user" to user)
    QuickConnectApprovalResult.INVALID_INPUT -> tr("Codes are 6 letters and numbers. Check the code on the TV.")
    QuickConnectApprovalResult.WRONG_OR_EXPIRED -> tr(
        "That code didn't work. It may have expired: the TV shows a new one by itself, so enter the code it shows now."
    )
    QuickConnectApprovalResult.DISABLED -> tr(
        "Quick Connect is turned off on this server. A server administrator can turn it on in the server's Dashboard."
    )
    QuickConnectApprovalResult.OFFLINE -> tr("Pictureshow can't reach your server right now. Check your connection and try again.")
    QuickConnectApprovalResult.SIGN_IN_REQUIRED -> tr("Your sign-in on this device has ended. Sign in again, then approve the code.")
    QuickConnectApprovalResult.FAILED -> tr("The server couldn't approve the code. Try again in a moment.")
}

/**
 * AUTH-15: the viewer signed in on this phone or tablet approves the code a TV shows, so the TV signs in as them.
 * Jellyfin's approval answers only yes or no, so success names the viewer, not the TV. [newDevice]: one wants to join by its own code
 * (JOIN-08), which is easily typed here by mistake.
 */
@Composable
internal fun TouchQuickConnectApproval(
    account: Account,
    serverName: String?,
    approve: suspend (Account, String) -> QuickConnectApprovalResult,
    locks: ProfileLockStore,
    proof: PinProof,
    newDevice: Boolean = false,
    onBack: () -> Unit
) = PinFirst(locks, account, proof, onBack) { ApprovalPage(account, serverName, approve, newDevice, onBack) }

@Composable
private fun ApprovalPage(
    account: Account,
    serverName: String?,
    approve: suspend (Account, String) -> QuickConnectApprovalResult,
    newDevice: Boolean,
    onBack: () -> Unit
) {
    // A TextFieldValue, so the cursor stays after the last character when spaces are dropped; with a plain String the
    // keyboard's idea of the text and the field's disagree, and Gboard replaced the code mid-typing (OBSERVED, leg 162).
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    val code = field.text
    var busy by rememberSaveable { mutableStateOf(false) }
    var result by rememberSaveable { mutableStateOf<QuickConnectApprovalResult?>(null) }
    val scope = rememberCoroutineScope()
    fun submit() {
        if (busy) return
        if (!validQuickConnectCode(code)) {
            result = QuickConnectApprovalResult.INVALID_INPUT
            return
        }
        busy = true
        result = null
        scope.launch {
            result = try {
                approve(account, code)
            } finally {
                busy = false
            }
        }
    }
    TouchPage(tr("Quick Connect"), onBack) {
        Text(
            if (serverName == null) {
                tr(
                    "On the new device, choose “Use a code”. Other Jellyfin apps call it Quick Connect. " +
                        "Type the 6 characters it shows here, and it's signed in as {user}.",
                    "user" to account.user.name
                )
            } else {
                tr(
                    "On the new device, choose “Use a code”. Other Jellyfin apps call it Quick Connect. " +
                        "Type the 6 characters it shows here, and it's signed in as {user} on {server}.",
                    "user" to account.user.name,
                    "server" to serverName
                )
            },
            style = MaterialTheme.typography.bodyLarge
        )
        Spacer(Modifier.height(12.dp))
        // Whoever types a stranger's code here lets the stranger in.
        Text(
            tr("Only type a code from a device you know: it can then do everything {user} can.", "user" to account.user.name),
            style = MaterialTheme.typography.bodyLarge
        )
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = field,
            onValueChange = { typed ->
                // Pasted codes may carry spaces or a newline; the field keeps at most what a code could be.
                val cleaned = normalizeQuickConnectCode(typed.text).take(6)
                field = if (cleaned == typed.text) typed else TextFieldValue(cleaned, TextRange(cleaned.length))
                if (result != QuickConnectApprovalResult.APPROVED) result = null
            },
            label = { Text(tr("Code")) },
            singleLine = true,
            enabled = !busy,
            isError = result == QuickConnectApprovalResult.INVALID_INPUT,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            textStyle = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.fillMaxWidth().testTag("qc-approve:code")
        )
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = ::submit,
            enabled = !busy && code.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("qc-approve:submit")
        ) {
            Text(if (busy) tr("Approving…") else tr("Approve"))
        }
        result?.let { outcome ->
            Spacer(Modifier.height(16.dp))
            Text(
                quickConnectApprovalMessage(outcome, account.user.name),
                color = if (outcome == QuickConnectApprovalResult.APPROVED) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.error
                },
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.testTag("qc-approve:result").semantics { liveRegion = LiveRegionMode.Polite }
            )
            // Six digits as well, but the server knows nothing of them.
            if (newDevice && outcome == QuickConnectApprovalResult.WRONG_OR_EXPIRED) {
                Spacer(Modifier.height(8.dp))
                JoinWords(tr("Is this the code from a new TV? Pick it on the page before."))
            }
        }
    }
}
