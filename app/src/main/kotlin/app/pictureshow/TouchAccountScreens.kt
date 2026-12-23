/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.pictureshow.core.Account
import app.pictureshow.core.AccountSnapshot
import app.pictureshow.core.Server
import app.pictureshow.core.discoveredServerLabel
import app.pictureshow.core.serverDisplayName
import app.pictureshow.core.serverLabel

@Composable
internal fun TouchServers(
    state: ServerState,
    snapshot: AccountSnapshot,
    onAddress: (String) -> Unit,
    onConnect: () -> Unit,
    onRemembered: (Server) -> Unit,
    onScan: () -> Unit,
    onAccounts: () -> Unit,
    onBack: (() -> Unit)? = null,
    onCustomHeaders: (() -> Unit)? = null,
    onDiscovered: (String) -> Unit
) {
    val keyboard = LocalSoftwareKeyboardController.current
    fun connect() {
        keyboard?.hide()
        onConnect()
    }
    TouchPage("Welcome to Pictureshow", onBack) {
        Text("Your Jellyfin library, wherever you watch.", style = MaterialTheme.typography.titleMedium)
        Text("Connect to your server to get started.")
        OutlinedTextField(
            value = state.address,
            onValueChange = onAddress,
            label = { Text("Server address") },
            placeholder = { Text("https://media.example.com") },
            singleLine = true,
            enabled = !state.connecting,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onGo = { connect() }),
            modifier = Modifier.fillMaxWidth().testTag("touch:server-address")
        )
        TouchAction(if (state.connecting) "Connecting…" else "Connect", enabled = !state.connecting) { connect() }
        TouchMessage(state.error)
        if (snapshot.rememberedServers.isNotEmpty()) {
            Text("Remembered servers", style = MaterialTheme.typography.titleLarge)
            snapshot.rememberedServers.forEach { server ->
                TouchAction("Sign in to ${snapshot.serverLabel(server)}", enabled = !state.connecting) { onRemembered(server) }
            }
        }
        Text("On your network", style = MaterialTheme.typography.titleLarge)
        state.discovered.forEach { server ->
            TouchAction(discoveredServerLabel(server, state.discovered), enabled = !state.connecting) { onDiscovered(server.address) }
        }
        Text(
            when {
                state.scanning -> "Looking for servers…"
                state.discovered.isEmpty() -> "No servers found. Enter an address above, or search again."
                else -> "Choose a server above."
            },
            Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
        TouchSecondaryAction("Search again", enabled = !state.scanning, onClick = onScan)
        if (onCustomHeaders != null) {
            val label = if (state.draftHeaderNames.isEmpty()) {
                "Custom headers"
            } else {
                "Custom headers (${state.draftHeaderNames.size})"
            }
            TouchSecondaryAction(label, enabled = !state.connecting, onClick = onCustomHeaders)
        }
        if (snapshot.accounts.isNotEmpty() ||
            snapshot.rememberedServers.isNotEmpty()
        ) {
            TouchAction("Remembered accounts", onClick = onAccounts)
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun TouchLogin(
    state: LoginState,
    server: Server,
    sessionEnded: Boolean,
    onUsername: (String) -> Unit,
    onPassword: (String) -> Unit,
    onSignIn: () -> Unit,
    onQuickConnect: () -> Unit,
    onBack: () -> Unit,
    serverLabel: String = server.name,
    onRetryHeaders: () -> Unit = {}
) {
    var reveal by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun submit() {
        keyboard?.hide()
        onSignIn()
    }
    // P-21 (AUTH-04, as web W-14): public users as chips first; picking one names who is signing in.
    var showAllUsers by rememberSaveable { mutableStateOf(false) }
    // Only a tapped chip counts: typing a name that happens to match a public user mustn't swap the field away.
    var pickedName by rememberSaveable { mutableStateOf<String?>(null) }
    val picked = state.users.firstOrNull { it.name == pickedName && it.name == state.username }
    val passwordFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    var focusPassword by remember { mutableStateOf(0) }
    LaunchedEffect(focusPassword) { if (focusPassword > 0) runCatching { passwordFocus.requestFocus() } }
    TouchPage("Sign in to $serverLabel", onBack) {
        if (sessionEnded) TouchMessage("Your session ended. Sign in again.")
        if (state.users.isNotEmpty() && picked == null) {
            Text(stringResource(R.string.login_public_users), style = MaterialTheme.typography.titleMedium)
            val shown = if (showAllUsers) state.users else state.users.take(TOUCH_LOGIN_USER_CHIPS)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                shown.forEach { user ->
                    FilledTonalButton(
                        onClick = {
                            pickedName = user.name
                            onUsername(user.name)
                            focusPassword++
                        },
                        enabled = !state.busy,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("touch:user:${user.name}")
                    ) { Text(user.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                if (!showAllUsers && state.users.size > TOUCH_LOGIN_USER_CHIPS) {
                    TextButton(onClick = { showAllUsers = true }, modifier = Modifier.heightIn(min = 48.dp).testTag("touch:users-all")) {
                        val count = state.users.size
                        Text(androidx.compose.ui.res.pluralStringResource(R.plurals.login_show_all_users, count, count))
                    }
                }
            }
        }
        if (picked != null) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("touch:signing-in-as")) {
                Text(stringResource(R.string.login_signing_in_as, picked.name), modifier = Modifier.weight(1f, fill = false))
                TextButton(onClick = {
                    pickedName = null
                    onUsername("")
                }, enabled = !state.busy, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.login_not_you))
                }
            }
        } else {
            OutlinedTextField(
                value = state.username,
                onValueChange = onUsername,
                label = { Text("Username") },
                singleLine = true,
                enabled = !state.busy,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Down) }),
                modifier = Modifier.fillMaxWidth().testTag("touch:username")
            )
        }
        OutlinedTextField(
            value = state.password,
            onValueChange = onPassword,
            label = { Text("Password") },
            singleLine = true,
            enabled = !state.busy,
            visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            trailingIcon = {
                TextButton(onClick = { reveal = !reveal }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (reveal) "Hide" else "Show")
                }
            },
            modifier = Modifier.fillMaxWidth().focusRequester(passwordFocus).testTag("touch:password")
        )
        TouchAction(if (state.busy) "Signing in…" else "Sign in", enabled = !state.busy) { submit() }
        TouchMessage(state.error)
        TouchMessage(state.notice)
        if (state.retryHeaders) TouchAction("Try again", enabled = !state.busy, onClick = onRetryHeaders)
        if (state.loading) Text("Loading sign-in options…")
        if (state.quickConnect) TouchAction("Use Quick Connect", enabled = !state.busy, onClick = onQuickConnect)
    }
}

private const val TOUCH_LOGIN_USER_CHIPS = 8

@Composable
internal fun TouchQuickConnect(
    state: QuickState,
    server: Server,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    serverLabel: String = server.name
) {
    TouchPage("Quick Connect", onBack) {
        Text(serverLabel, style = MaterialTheme.typography.titleLarge)
        Text(androidx.compose.ui.res.stringResource(R.string.quick_connect_where_touch))
        state.code?.let { code ->
            Text(
                code,
                style = MaterialTheme.typography.displayMedium,
                modifier = Modifier.testTag("touch:quick-code").semantics {
                    contentDescription = "Quick Connect code ${code.toList().joinToString(" ")}"
                    liveRegion = LiveRegionMode.Polite
                }
            )
        }
        if (state.busy) Text("Getting a code…")
        if (state.renewed) Text("The previous code expired. Enter the new code above.")
        if (state.disabled) {
            Text("Quick Connect is disabled on this server. Go back to use your username and password.")
        } else if (!state.busy && state.error == null) {
            Text("Waiting for approval…", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        TouchMessage(state.error)
        if (state.error != null) TouchAction("Try again", onClick = onRetry)
    }
}

/**
 * The one way forward on Accounts: the current account, else the first remembered one. Null when there are none, and
 * then adding a server is the way forward.
 */
internal fun touchAccountsPrimary(snapshot: AccountSnapshot): String? =
    snapshot.accounts.firstOrNull { it.key == snapshot.currentKey }?.key ?: snapshot.accounts.firstOrNull()?.key

@Composable
internal fun TouchAccounts(
    state: AccountsState,
    snapshot: AccountSnapshot,
    onSelect: (Account) -> Unit,
    onRemoveAccount: (String) -> Unit,
    onRemoveServer: (Server) -> Unit,
    onSignIn: (Server) -> Unit,
    onAddServer: () -> Unit,
    onBack: (() -> Unit)? = null,
    onHeaders: ((Server) -> Unit)? = null,
    headersLabel: (Server) -> String = { "Custom headers" }
) {
    var removeKey by rememberSaveable { mutableStateOf<String?>(null) }
    var removeServerId by rememberSaveable { mutableStateOf<String?>(null) }
    var removeServerUrl by rememberSaveable { mutableStateOf<String?>(null) }
    val account = snapshot.accounts.firstOrNull { it.key == removeKey }
    val server = snapshot.rememberedServers.firstOrNull { it.id == removeServerId && it.url == removeServerUrl }
    fun dismiss() {
        removeKey = null
        removeServerId = null
        removeServerUrl = null
    }
    LaunchedEffect(snapshot) {
        if (removeKey != null && account == null) removeKey = null
        if (removeServerId != null && server == null) {
            removeServerId = null
            removeServerUrl = null
        }
    }
    val justSignedOut = rememberSaveable { mutableStateOf(SignOutFocus.take()) }.value
    val primary = justSignedOut?.takeIf { key -> snapshot.accounts.any { it.key == key } } ?: touchAccountsPrimary(snapshot)
    val severalServers = snapshot.rememberedServers.distinctBy { it.id }.size > 1
    TouchPage("Accounts", onBack) {
        if (snapshot.accounts.isEmpty()) Text("No remembered accounts. Sign in to start watching.")
        snapshot.accounts.forEach { remembered ->
            // SHELL-01: a server by its name; its address is said once, under the server itself.
            val where = snapshot.serverDisplayName(remembered.server)?.takeIf { severalServers }
            Text(listOfNotNull(remembered.user.name, where).joinToString(" · "), style = MaterialTheme.typography.titleMedium)
            accountCardStatus(remembered)?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            val label = when {
                remembered.expired -> "Sign in again as ${remembered.user.name}"
                snapshot.currentKey == remembered.key -> "Continue as ${remembered.user.name}"
                else -> "Switch to ${remembered.user.name}"
            }
            if (remembered.key == primary) {
                TouchAction(label, Modifier.testTag("touch:accounts:primary"), enabled = !state.busy) { onSelect(remembered) }
            } else {
                TouchSecondaryAction(label, !state.busy) { onSelect(remembered) }
            }
            TouchRemoveAction("Remove ${remembered.user.name}${onServer(snapshot, remembered.server)}", !state.busy) {
                removeKey = remembered.key
            }
        }
        TouchMessage(state.error)
        snapshot.rememberedServers.forEach { remembered ->
            val name = snapshot.serverDisplayName(remembered)
            Column(Modifier.padding(top = 12.dp)) {
                Text(name ?: "Your server", style = MaterialTheme.typography.titleLarge)
                Text(
                    remembered.url,
                    Modifier.testTag("touch:accounts:address"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            TouchSecondaryAction("Sign in another user${onServer(snapshot, remembered)}", !state.busy) { onSignIn(remembered) }
            if (onHeaders != null) TouchSecondaryAction(headersLabel(remembered), !state.busy) { onHeaders(remembered) }
            TouchRemoveAction(if (name == null) "Remove this server" else "Remove server $name", !state.busy) {
                removeServerId = remembered.id
                removeServerUrl = remembered.url
            }
        }
        if (primary == null) {
            TouchAction("Add a server", Modifier.testTag("touch:accounts:primary"), enabled = !state.busy, onAddServer)
        } else {
            TouchSecondaryAction("Add a server", !state.busy, onAddServer)
        }
    }
    if (account != null || server != null) {
        AlertDialog(
            onDismissRequest = { if (!state.busy) dismiss() },
            properties = DialogProperties(dismissOnBackPress = !state.busy, dismissOnClickOutside = !state.busy),
            title = { Text(if (account != null) "Remove remembered account?" else "Remove server?") },
            text = {
                Column {
                    Text(
                        if (account != null) {
                            "Remove ${account.user.name}${onServer(snapshot, account.server)} from this device? " +
                                "You can sign in again later."
                        } else {
                            "Remove ${serverPhrase(snapshot, server!!)} and its remembered accounts from this device? " +
                                "You can add it again later."
                        }
                    )
                    Text("Downloads saved for it on this device are deleted.")
                    TouchMessage(state.error)
                    if (state.busy) Text("Removing…")
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !state.busy,
                    onClick = { if (account != null) onRemoveAccount(account.key) else server?.let(onRemoveServer) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("touch:confirm-removal")
                ) { Text(if (account != null) "Remove account" else "Remove server", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { dismiss() }, enabled = !state.busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel") }
            }
        )
    }
}
