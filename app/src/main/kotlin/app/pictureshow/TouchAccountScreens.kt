/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pictureshow.core.Account
import app.pictureshow.core.AccountSnapshot
import app.pictureshow.core.Server
import app.pictureshow.core.serverChoices
import app.pictureshow.core.serverDisplayName
import app.pictureshow.core.serverLabel
import app.pictureshow.core.tr
import app.pictureshow.core.trn
import app.pictureshow.ui.LocalLook
import app.pictureshow.ui.TouchLook
import app.pictureshow.ui.TvType
import app.pictureshow.ui.look.OutlinedTextField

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
    signedIn: NewPhone? = null,
    onLeave: () -> Unit = {},
    onDiscovered: (String) -> Unit
) {
    val keyboard = LocalSoftwareKeyboardController.current
    fun connect() {
        keyboard?.hide()
        onConnect()
    }
    val choices = serverChoices(snapshot.rememberedServers, snapshot.serverAtHand, state.discovered)
    val room = snapshot.serverAtHand ?: choices.used.firstOrNull()
    var typing by rememberSaveable { mutableStateOf(false) }
    // The found server a viewer chose, until they say it is theirs (AUTH-02).
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    val leaveAddress = {
        typing = false
        onLeave()
    }
    BackHandler(enabled = typing, onBack = leaveAddress)
    LaunchedEffect(state.connected) { if (state.connected != null) asking = null }
    val leave = {
        asking = null
        onLeave()
        // What went wrong there says nothing about the list.
        onAddress(state.address)
    }
    BackHandler(enabled = asking != null, onBack = leave)
    if (typing) {
        TouchRoom(tr("Type an address"), room, onBack = leaveAddress) {
            val field = remember { FocusRequester() }
            LaunchedEffect(Unit) { if (state.address.isBlank()) field.requestFocus() }
            OutlinedTextField(
                value = state.address,
                onValueChange = onAddress,
                label = { Text(tr("Server address")) },
                placeholder = { Text("https://media.example.com") },
                singleLine = true,
                enabled = !state.connecting,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onGo = { connect() }),
                modifier = Modifier.fillMaxWidth().focusRequester(field).testTag("touch:server-address")
            )
            TouchMessage(state.error)
            TouchAction(if (state.connecting) tr("Connecting…") else tr("Connect"), enabled = !state.connecting) { connect() }
            // Few need them: a proxy in front of the server asks for them (AUTH-21).
            if (onCustomHeaders != null) {
                RoomTextButton(customHeadersTitle(state.draftHeaderNames.size), enabled = !state.connecting, onClick = onCustomHeaders)
            }
        }
        return
    }
    asking?.let { address ->
        TouchRoom(tr("Is this yours?"), null, onBack = leave) {
            Text(address, style = MaterialTheme.typography.titleMedium)
            QuietLine(tr("Any device on this network can say it is a server. Go on if you know this address."))
            TouchMessage(state.error)
            TouchAction(if (state.connecting) tr("Connecting…") else tr("Yes, that's mine"), enabled = !state.connecting) {
                onDiscovered(address)
            }
            RoomTextButton(tr("Go back"), onClick = leave)
        }
        return
    }
    val home = choices.found.isNotEmpty() || state.scanning
    val helpers = signedIn?.device?.cards?.collectAsStateWithLifecycle()?.value.orEmpty()
    val title = when {
        helpers.isNotEmpty() -> tr("Found at home")
        choices.used.isNotEmpty() -> tr("Choose your server")
        home -> tr("Found at home")
        else -> tr("No server found on this network")
    }
    TouchRoom(title, room, onBack) {
        // Somebody who is signed in here is the shortest way: no address, no password.
        if (signedIn != null) SignedInHere(signedIn)
        if (helpers.isNotEmpty() && choices.used.isNotEmpty()) {
            Text(
                tr("Choose your server"),
                Modifier.padding(top = 4.dp).semantics { heading() },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.titleSmall
            )
        }
        choices.used.forEach { server ->
            val (name, address) = usedServerLines(snapshot, server)
            TouchServerCard(name, address, !state.connecting) { onRemembered(server) }
        }
        if (home && choices.used.isNotEmpty()) {
            Text(
                tr("Found at home"),
                Modifier.padding(top = 4.dp).semantics { heading() },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.titleSmall
            )
        }
        choices.found.forEach { server ->
            val (name, address) = foundServerLines(server, state.discovered)
            TouchServerCard(name, address, !state.connecting) { asking = server.address }
        }
        when {
            state.scanning && choices.found.isEmpty() -> Box(contentAlignment = Alignment.CenterStart) {
                LoadingShape(Modifier.fillMaxWidth().height(80.dp), TouchLook.panelRadius)
                QuietLine(tr("Looking for servers"), Modifier.padding(horizontal = 16.dp))
            }

            state.scanning -> QuietLine(tr("Looking for more"))
        }
        if (signedIn != null && joinWorks && helpers.isEmpty() && !state.scanning && choices.used.isEmpty() && choices.found.isEmpty()) {
            QuietLine(
                tr(
                    "Already signed in on another phone or tablet? In Pictureshow there, open Settings → Account → Add a device. " +
                        "It then shows up here."
                )
            )
            QuietLine(tr("If not, check that the server is on, and on the same Wi-Fi as this phone."))
        }
        TouchMessage(state.error)
        when {
            state.scanning -> Unit

            // Nothing to choose from: searching is the way on.
            choices.used.isEmpty() && choices.found.isEmpty() && helpers.isEmpty() ->
                TouchAction(tr("Search again"), enabled = !state.connecting, onClick = onScan)

            else -> RoomTextButton(tr("Search again"), enabled = !state.connecting, onClick = onScan)
        }
        if (snapshot.accounts.isNotEmpty() || choices.used.isNotEmpty()) RoomTextButton(tr("Who's watching?"), onClick = onAccounts)
        RoomTextButton(tr("Type an address"), enabled = !state.connecting) {
            onAddress(state.address)
            typing = true
        }
    }
}

@Composable
private fun QuietLine(text: String, modifier: Modifier = Modifier) = Text(
    text,
    modifier.semantics { liveRegion = LiveRegionMode.Polite },
    color = MaterialTheme.colorScheme.onSurfaceVariant
)

/** What a viewer rarely needs, in words alone under the form. */
@Composable
private fun RoomTextButton(label: String, enabled: Boolean = true, onClick: () -> Unit) = TextButton(
    onClick = onClick,
    enabled = enabled,
    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
) { Text(label) }

@Composable
private fun TouchServerCard(name: String, address: String?, enabled: Boolean, onClick: () -> Unit) {
    val look = LocalLook.current
    androidx.compose.material3.Surface(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.large,
        color = look.panel,
        contentColor = look.text,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier.heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(ServerGlyph, contentDescription = null, modifier = Modifier.size(24.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (address != null) {
                    Text(
                        address,
                        style = MaterialTheme.typography.bodySmall,
                        color = look.second,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Icon(touchActionIcon("chevron-right"), contentDescription = null, modifier = Modifier.size(20.dp))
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
    TouchRoom(tr("Sign in to {server}", "server" to serverLabel), server, onBack) {
        if (sessionEnded) TouchMessage(tr("Your session ended. Sign in again."))
        if (state.users.isNotEmpty() && picked == null) {
            Text(tr("Who's signing in?"), color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                        Text(trn(state.users.size, "Show {n} user", "Show all {n} users"))
                    }
                }
            }
        }
        if (picked != null) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("touch:signing-in-as")) {
                Text(tr("Signing in as {name}", "name" to picked.name), modifier = Modifier.weight(1f, fill = false))
                TextButton(onClick = {
                    pickedName = null
                    onUsername("")
                }, enabled = !state.busy, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(tr("Not you?"))
                }
            }
        } else {
            OutlinedTextField(
                value = state.username,
                onValueChange = onUsername,
                label = { Text(tr("Username")) },
                singleLine = true,
                enabled = !state.busy,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Down) }),
                modifier = Modifier.fillMaxWidth().testTag("touch:username").semantics { contentType = ContentType.Username }
            )
        }
        OutlinedTextField(
            value = state.password,
            onValueChange = onPassword,
            label = { Text(tr("Password")) },
            singleLine = true,
            enabled = !state.busy,
            visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            trailingIcon = {
                IconButton(onClick = { reveal = !reveal }) {
                    Icon(
                        touchActionIcon(if (reveal) "eye-off" else "eye"),
                        contentDescription = if (reveal) tr("Hide password") else tr("Show password")
                    )
                }
            },
            modifier = Modifier.fillMaxWidth().focusRequester(passwordFocus).testTag("touch:password")
                .semantics { contentType = ContentType.Password }
        )
        TouchMessage(state.error)
        TouchMessage(state.notice)
        TouchAction(if (state.busy) tr("Signing in…") else tr("Sign in"), enabled = !state.busy) { submit() }
        if (state.retryHeaders) TouchSecondaryAction(tr("Try again"), enabled = !state.busy, onClick = onRetryHeaders)
        if (state.quickConnect) TouchSecondaryAction(tr("Use a code"), enabled = !state.busy, onClick = onQuickConnect)
        if (state.loading) LoadingShape(Modifier.fillMaxWidth().height(48.dp), 24.dp)
    }
}

private const val TOUCH_LOGIN_USER_CHIPS = 8

@Composable
internal fun TouchQuickConnect(
    state: QuickState,
    server: Server,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onPassword: () -> Unit = onBack,
    serverLabel: String = server.name,
    /** Whose session ended, when that is why they are here. */
    endedFor: String? = null
) {
    val title = endedFor?.let { tr("Sign in as {name}", "name" to it) } ?: tr("Sign in to {server}", "server" to serverLabel)
    TouchRoom(title, server, onBack) {
        if (endedFor != null) TouchMessage(tr("Your session ended. Sign in again."))
        val code = state.code
        if (!state.disabled) {
            Text(
                tr(
                    "On a device that's signed in, enter this code in Jellyfin's settings under Quick Connect, " +
                        "or in Pictureshow's under Account, Add a device."
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        val spoken = code?.let { tr("Quick Connect code {code}", "code" to it.toList().joinToString(" ")) }
        when {
            state.disabled -> TouchMessage(tr("Quick Connect is disabled on this server. Go back to use your username and password."))

            code != null && spoken != null -> CodeFigures(
                code,
                MaterialTheme.colorScheme.onSurface,
                Modifier.fillMaxWidth().padding(vertical = 12.dp).testTag("touch:quick-code").semantics {
                    contentDescription = spoken
                    liveRegion = LiveRegionMode.Polite
                },
                TvType.code.copy(textAlign = TextAlign.Center)
            )

            state.busy -> LoadingShape(Modifier.fillMaxWidth().height(96.dp), TouchLook.panelRadius, tr("Getting a code"))
        }
        if (state.renewed) Text(tr("New code ready"), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        TouchMessage(state.error)
        if (state.error != null) TouchAction(tr("Try again"), onClick = onRetry)
        TouchSecondaryAction(tr("Use a password"), onClick = onPassword)
    }
}

/** Who is watching on a phone or tablet: each server with its viewers. What is needed seldom is behind the dots. */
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
    headersLabel: (Server) -> String = { customHeadersTitle(0) }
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
    // The server in use comes first.
    val servers = snapshot.rememberedServers.sortedByDescending {
        it.id == snapshot.serverAtHand?.id && it.url == snapshot.serverAtHand?.url
    }
    TouchPage(tr("Who's watching?"), onBack) {
        TouchMessage(state.error)
        servers.forEach { shown ->
            Column {
                ServerHeading(shown, snapshot, !state.busy, onHeaders?.let { headersLabel(shown) to { it(shown) } }) {
                    removeServerId = shown.id
                    removeServerUrl = shown.url
                }
                snapshot.accounts.filter { it.server.id == shown.id && it.server.url == shown.url }.forEach { remembered ->
                    ViewerRow(
                        remembered,
                        current = remembered.key == snapshot.currentKey,
                        enabled = !state.busy,
                        removeLabel = removeAccountLabel(snapshot, remembered),
                        onSelect = { onSelect(remembered) },
                        onRemove = { removeKey = remembered.key }
                    )
                }
                AccountRow(
                    { onSignIn(shown) },
                    enabled = !state.busy,
                    Modifier.testTag("touch:sign-in-another").semantics { contentDescription = signInAnotherLabel(snapshot, shown) }
                ) {
                    Box(
                        Modifier.size(AvatarSize).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape),
                        Alignment.Center
                    ) {
                        Icon(tvIcon("add"), contentDescription = null)
                    }
                    Text(tr("Add user"), Modifier.weight(1f).clearAndSetSemantics {}, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        if (servers.isEmpty()) {
            Text(tr("Nobody is signed in on this device."))
            TouchAction(tr("Add a server"), enabled = !state.busy, onClick = onAddServer)
        } else {
            RoomTextButton(tr("Add a server"), enabled = !state.busy, onClick = onAddServer)
        }
    }
    val removal = account?.let { accountRemoval(snapshot, it) } ?: server?.let { serverRemoval(snapshot, it) }
    if (removal != null) {
        AlertDialog(
            onDismissRequest = { if (!state.busy) dismiss() },
            properties = DialogProperties(dismissOnBackPress = !state.busy, dismissOnClickOutside = !state.busy),
            title = { Text(removal.question) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (line in listOf(removal.takes, removal.stays, removal.downloads)) Text(line)
                    TouchMessage(state.error)
                    if (state.busy) Text(tr("Removing…"))
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !state.busy,
                    onClick = { if (account != null) onRemoveAccount(account.key) else server?.let(onRemoveServer) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("touch:confirm-removal")
                ) { Text(removal.confirm, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { dismiss() }, enabled = !state.busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("Cancel")) }
            }
        )
    }
}

private val AvatarSize = 40.dp

/** The server's name with its address under it, so one server by two addresses can be told apart. */
@Composable
private fun ServerHeading(
    server: Server,
    snapshot: AccountSnapshot,
    enabled: Boolean,
    headers: Pair<String, () -> Unit>?,
    onRemove: () -> Unit
) = Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    val name = snapshot.serverDisplayName(server) ?: tr("Your server")
    Column(Modifier.weight(1f)) {
        Text(name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Text(
            server.url,
            Modifier.testTag("touch:accounts:address"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )
    }
    Dots(tr("More for {name}", "name" to name), enabled, listOfNotNull(headers, removeServerLabel(snapshot, server) to onRemove))
}

@Composable
private fun ViewerRow(
    account: Account,
    current: Boolean,
    enabled: Boolean,
    removeLabel: String,
    onSelect: () -> Unit,
    onRemove: () -> Unit
) = Row(verticalAlignment = Alignment.CenterVertically) {
    AccountRow(
        onSelect,
        enabled,
        Modifier.weight(1f).testTag("touch:account:${account.user.name}").semantics { selected = current }
    ) {
        ProfileAvatar(account.server, account.user.id, account.user.name, AvatarSize)
        Column(Modifier.weight(1f)) {
            Text(account.user.name, style = MaterialTheme.typography.bodyLarge)
            accountCardStatus(account)?.let {
                Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (current) Icon(touchActionIcon("check"), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    }
    Dots(tr("More for {name}", "name" to account.user.name), enabled, listOf(removeLabel to onRemove))
}

@Composable
private fun AccountRow(onClick: () -> Unit, enabled: Boolean, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(TouchLook.panelRadius)).clickable(enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 60.dp).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )

@Composable
private fun Dots(label: String, enabled: Boolean, choices: List<Pair<String, () -> Unit>>) = Box {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }, enabled = enabled) { Icon(touchActionIcon("more"), contentDescription = label) }
    DropdownMenu(open, { open = false }) {
        choices.forEach { (text, act) ->
            DropdownMenuItem(text = { Text(text) }, onClick = {
                open = false
                act()
            })
        }
    }
}
