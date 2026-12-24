/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)


package app.pictureshow.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import kotlinx.coroutines.delay
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

import app.pictureshow.core.*
import app.pictureshow.core.playback.*
import app.pictureshow.ui.*
import java.util.concurrent.ConcurrentHashMap
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import io.ktor.http.encodeURLPathPart

@Composable
internal fun FormPage(title: String, subtitle: String, beside: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize()) {
        Row(Modifier.align(Alignment.TopCenter).fillMaxHeight().verticalScroll(scroll).padding(horizontal = 32.dp, vertical = 32.dp), horizontalArrangement = Arrangement.spacedBy(72.dp)) {
            Column(Modifier.widthIn(max = 460.dp).then(if (beside == null) Modifier.fillMaxWidth() else Modifier.weight(1f, fill = false)).padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
                    if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                content()
            }
            beside?.invoke()
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

/**
 * What the sign-in and account pages ask of the app. [DesktopController] provides it through
 * [authActions]; the UI tests drive the same pages with a recorder.
 */
internal interface AuthActions {
    fun discover()
    fun connect(address: String)
    fun signIn(username: String, password: String)
    fun quickConnect()
    /** The code to show beside the form, once the server has given one. */
    fun quickCodes(server: Server): kotlinx.coroutines.flow.Flow<String> = kotlinx.coroutines.flow.emptyFlow()
    fun clearError()
    fun accounts()
    fun selectAccount(key: String)
    /** AUTH-07: sign another viewer in on a saved server, without asking for its address again. */
    fun addAccountOn(server: Server)
    fun addServer()
    fun signOut()
    fun back()
}

internal fun DesktopController.authActions(): AuthActions {
    val c = this
    return object : AuthActions {
        override fun discover() = c.discover()
        override fun connect(address: String) = c.connect(address)
        override fun signIn(username: String, password: String) = c.signIn(username, password)
        override fun quickConnect() = c.quickConnect()
        override fun quickCodes(server: Server) = c.quickCodes(server)
        override fun clearError() = c.clearError()
        override fun accounts() = c.accounts()
        override fun selectAccount(key: String) = c.selectAccount(key)
        override fun addAccountOn(server: Server) = c.addAccountOn(server)
        override fun addServer() = c.addServer()
        override fun signOut() = c.signOut()
        override fun back() = c.back()
    }
}

/** AUTH-04: the copy for a username and password the server refused at sign-in. */
internal const val SIGN_OUT_PASSWORD_COPY = "You'll need the password to sign in again."
internal const val SIGN_OUT_CONSEQUENCE_COPY = "$SIGN_OUT_PASSWORD_COPY Your account stays saved on this computer."
internal const val WRONG_CREDENTIALS_COPY = "That username and password didn't work. Check them and try again."
/** AUTH-04: how many public users the picker shows before "Show all N users". */
internal const val PUBLIC_USERS_SHOWN = 8

@Composable
internal fun ServerPage(state: DesktopState, c: DesktopController) = ServerForm(state, remember(c) { c.authActions() })

@Composable
internal fun ServerForm(state: DesktopState, c: AuthActions) {
    LaunchedEffect(Unit) { c.discover() }
    var address by remember { mutableStateOf("") }
    var missing by remember { mutableStateOf(false) }
    val addressFocus = remember { FocusRequester() }
    val submit: () -> Unit = {
        if (address.isBlank()) { missing = true; addressFocus.requestFocus() } else if (!state.busy) c.connect(address)
    }
    // AUTH-01: what went wrong stands where the viewer pressed, at the address they typed or at the server they chose.
    val problem = state.error?.takeIf { !state.busy }
    val typed = address.isNotBlank() && address == state.serverAddress
    LaunchedEffect(problem) { if (problem != null && typed) addressFocus.requestFocus() }
    FormPage("Your library, on your desktop", "Connect to your Jellyfin server to start watching.") {
        OutlinedTextField(
            address, { address = it; if (it.isNotBlank()) missing = false; if (state.error != null) c.clearError() },
            label = { Text("Server address") },
            supportingText = { Text(if (missing) ADDRESS_HELP else problem?.takeIf { typed } ?: "For example, jellyfin.example.com", Modifier.semantics { liveRegion = LiveRegionMode.Polite }) },
            isError = missing || problem != null && typed, singleLine = true, enabled = !state.busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            modifier = Modifier.fillMaxWidth().focusRequester(addressFocus).probe("server-address")
        )
        Button(onClick = submit, enabled = !state.busy, modifier = Modifier.controlFocus().heightIn(min = 48.dp).probe("connect")) { Text(if (state.busy) "Connecting…" else "Connect") }
        val known = state.rememberedServers
        val found = state.discovered.filter { d -> known.none { it.id.replace("-", "").equals(d.id.replace("-", ""), ignoreCase = true) } }
        if (known.isNotEmpty() || found.isNotEmpty() || state.discovering) Text(if (known.isEmpty()) "On your network" else "Your servers", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        // A container's id is no name (AUTH-20): such a server goes by what it is, with its address under it.
        known.forEach { s -> ServerRow(serverDisplayName(s, known) ?: "Jellyfin server", s.url, !state.busy, "server:${s.id}", problem?.takeIf { !typed && s.url == state.serverAddress }) { address = ""; c.connect(s.url) } }
        // AUTH-22: one nobody named needs no port either, unless two of them share an address.
        found.forEach { d ->
            val name = serverDisplayName(Server(d.id, d.name, d.address, ""), emptyList())
            ServerRow(name ?: "Jellyfin server", if (name == null) discoveredServerLabel(d, state.discovered) else d.address, !state.busy, "server:${d.id}", problem?.takeIf { !typed && d.address == state.serverAddress }) { address = ""; c.connect(d.address) }
        }
        if (state.discovering) Text("Looking for Jellyfin servers…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        else if (known.isEmpty() && found.isEmpty()) Text("No server found on your network. You can always enter its address above.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        InlineTextAction("Search again", "discover", c::discover, enabled = !state.discovering)
        if (state.accounts.isNotEmpty()) InlineTextAction("Remembered accounts", "remembered-accounts", c::accounts)
    }
}

/** A server one click away: its name over its address. */
@Composable
private fun ServerRow(name: String, address: String, enabled: Boolean, tag: String, problem: String?, onClick: () -> Unit) = Surface(
    onClick, Modifier.fillMaxWidth().probe(tag).controlFocus(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)), enabled = enabled,
    shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp), color = veil(.06f)
) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(app.pictureshow.touchActionIcon("computer"), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            Text(address.removePrefix("https://").removePrefix("http://").trimEnd('/'), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            problem?.let { Text(it, Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
        Icon(app.pictureshow.touchActionIcon("chevron-right"), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun SignInPage(state: DesktopState, c: DesktopController) = SignInForm(state, remember(c) { c.authActions() })

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SignInForm(state: DesktopState, c: AuthActions) {
    val serverKey = state.server?.let { it.id to it.url }
    val savedUsername = state.signInUsername
    var username by remember(serverKey, savedUsername) { mutableStateOf(savedUsername.orEmpty()) }
    var password by remember(serverKey, savedUsername) { mutableStateOf(TextFieldValue("")) }
    var picked by remember(serverKey, savedUsername) { mutableStateOf(savedUsername) }
    var missing by remember(serverKey, savedUsername) { mutableStateOf(false) }
    var allUsers by remember(serverKey, savedUsername) { mutableStateOf(false) }
    var submitted by remember { mutableStateOf(false) }
    var show by remember { mutableStateOf(false) }
    val usernameFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    val firstRevealedUser = remember { FocusRequester() }
    val credentialsRejected = state.errorKind == ErrorKind.INVALID_CREDENTIALS
    LaunchedEffect(credentialsRejected, state.busy) {
        if (credentialsRejected && !state.busy) {
            passwordFocus.requestFocus()
            password = password.copy(selection = TextRange(0, password.text.length))
        }
    }
    LaunchedEffect(state.busy) { if (!state.busy) submitted = false }
    // A sign-in that opens with no username starts there, whatever this page last had focused (a new account after an
    // earlier sign-in left Password as the page's remembered focus). Fields are disabled while busy, so wait for idle.
    val page = LocalDesktopPage.current
    LaunchedEffect(serverKey, savedUsername, state.busy) {
        if (!state.busy && !credentialsRejected) {
            if (!savedUsername.isNullOrBlank() && username == savedUsername) {
                withFrameNanos { }
                DesktopUiProbe.lastFocus[page] = "password"
                passwordFocus.requestFocus()
            } else if (username.isBlank()) {
                DesktopUiProbe.lastFocus.remove(page)
                runCatching { usernameFocus.requestFocus() }
            }
        }
    }
    val submit = {
        if (username.isBlank()) { missing = true; usernameFocus.requestFocus() }
        else if (!state.busy) { submitted = true; c.signIn(username, password.text) }
    }
    val confirmedPick = picked?.takeIf { it == username }
    // Its place is kept while the server is asked for a code, so the form doesn't move when one comes.
    var asking by remember(serverKey) { mutableStateOf(state.server != null) }
    val code by produceState<String?>(null, serverKey) { value = null; state.server?.let { server -> c.quickCodes(server).collect { value = it } }; asking = false }
    val width = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val besideFits = width >= if (state.account == null) 920.dp else 1140.dp
    val beside: (@Composable () -> Unit)? = if (besideFits && (code != null || asking)) ({ QuickCodePanel(code) }) else null
    FormPage("Sign in", state.server?.let { serverDisplayName(it, state.rememberedServers) } ?: "Your Jellyfin server", beside) {
        OutlinedTextField(
            username, { username = it; if (it.isNotBlank()) missing = false; c.clearError() },
            label = { Text("Username") },
            supportingText = if (missing) ({ Text("Enter your username.") }) else null,
            isError = missing, singleLine = true, enabled = !state.busy,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onNext = { passwordFocus.requestFocus() }),
            modifier = Modifier.fillMaxWidth().focusRequester(usernameFocus).probe("username")
        )
        if (confirmedPick != null) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.probe("signing-in-as")) {
            Text("Signing in as ", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(confirmedPick, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Text(" · ", color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { picked = null; username = ""; c.clearError(); usernameFocus.requestFocus() }, contentPadding = PaddingValues(horizontal = 4.dp), modifier = Modifier.controlFocus().probe("not-you")) { Text("Not you?") }
        }
        OutlinedTextField(password, { value ->
            // Cursor/selection changes are not a corrected credential. Keep the
            // rejection visible until the viewer actually edits the password.
            val edited = value.text != password.text
            password = value
            if (edited) c.clearError()
        }, label = { Text("Password") },
            supportingText = if (credentialsRejected) ({ Text(WRONG_CREDENTIALS_COPY) }) else null,
            isError = credentialsRejected, singleLine = true,
            visualTransformation = if(show) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = { TextButton(onClick = { show = !show }, modifier = Modifier.controlFocus().semantics { contentDescription = if (show) "Hide password" else "Show password" }) { Text(if(show) "Hide" else "Show") } },
            enabled = !state.busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            modifier = Modifier.fillMaxWidth().focusRequester(passwordFocus).probe("password")
        )
        Button(onClick = { submit() }, enabled = username.isNotBlank() && !state.busy, modifier = Modifier.controlFocus().heightIn(min = 48.dp).probe("sign-in")) { Text(if (state.busy && submitted) "Signing in…" else "Sign in") }
        if (beside == null) QuietButton(onClick = c::quickConnect, enabled = !state.busy, modifier = Modifier.controlFocus().heightIn(min = 48.dp).probe("quick-connect")) { Text("Use Quick Connect") }
        val users = state.publicUsers
        if (users.isNotEmpty()) {
            HorizontalDivider()
            Text("Or choose your name", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            // Chips otherwise pad themselves to a 48 dp touch target, which spaces a pointer-and-keyboard list unevenly.
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val shown = if (allUsers || users.size <= PUBLIC_USERS_SHOWN) users else users.take(PUBLIC_USERS_SHOWN)
                shown.forEachIndexed { i, u ->
                    FilterChip(
                        selected = confirmedPick == u.name,
                        onClick = { username = u.name; picked = u.name; missing = false; c.clearError(); passwordFocus.requestFocus() },
                        label = { Text(u.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        enabled = !state.busy,
                        modifier = Modifier.controlFocus(RoundedCornerShape(8.dp)).then(if (i == PUBLIC_USERS_SHOWN) Modifier.focusRequester(firstRevealedUser) else Modifier).probe("user:${u.id}").semantics { contentDescription = u.name }
                    )
                }
                if (users.size > PUBLIC_USERS_SHOWN && !allUsers) {
                    TextButton(onClick = { allUsers = true }, modifier = Modifier.controlFocus().heightIn(min = 32.dp).probe("show-all-users")) { Text("Show all ${users.size} users") }
                }
            }
            }
            // The button that was focused goes away: keep focus where the list grew.
            LaunchedEffect(allUsers) { if (allUsers && users.size > PUBLIC_USERS_SHOWN) firstRevealedUser.requestFocus() }
        }
    }
}

/** AUTH-04: signing in without typing, from a phone or another computer that is signed in already. */
@Composable
private fun QuickCodePanel(code: String?) = if (code == null) Spacer(Modifier.width(320.dp)) else Surface(Modifier.padding(top = 24.dp).width(320.dp), shape = RoundedCornerShape(18.dp), color = veil(.06f)) {
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Or use your phone", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Text(code.chunked(3).joinToString(" "), Modifier.probe("quick-code").semantics { contentDescription = "Quick Connect code " + code.toCharArray().joinToString(" "); liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.displayMedium, maxLines = 1)
        Text("In Jellyfin, where you're signed in, open Quick Connect in your settings and enter this code.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun QuickConnectPage(state: DesktopState, controller: DesktopController) {
    FormPage("Quick Connect", "Approve this computer from a signed-in Jellyfin app.") {
        Text(state.quickCode?.toCharArray()?.joinToString(" ") ?: "Getting your code…", style = MaterialTheme.typography.displayLarge, modifier = Modifier.probe("quick-code").semantics { liveRegion = LiveRegionMode.Polite })
        Text("In Jellyfin, open Settings → Quick Connect and enter this code. Keep this window open while you approve.")
        InlineTextAction("Use username and password", "quick-back", controller::back)
    }
}

/**
 * The letters an account's avatar shows when the server has no picture for it: the first letter of the first and the
 * last word, so "ux-tom" and "ux-mei" read UT and UM rather than both U. Separators are spaces, dots, dashes,
 * underscores and @.
 */
internal fun accountInitials(name: String): String {
    val words = name.trim().split(Regex("[\\s._@-]+")).filter { w -> w.any(Char::isLetterOrDigit) }
    if (words.isEmpty()) return "?"
    fun letter(w: String) = w.first(Char::isLetterOrDigit).uppercase()
    return if (words.size == 1) letter(words[0]) else letter(words.first()) + letter(words.last())
}

/** Jellyfin serves a viewer's own picture without sign-in, as its login screen does. A 404 leaves the initials showing. */
internal fun userImageUrl(server: Server, user: User, size: Int = 96): String =
    "${server.url.trimEnd('/')}/Users/${user.id.encodeURLPathPart()}/Images/Primary?maxWidth=$size&maxHeight=$size&quality=90"

/** A viewer's own colour behind their initial: steady per user id, dark enough for white type. */
internal fun profileColor(userId: String): Color = Color.hsl(((userId.hashCode() and 0x7FFFFFFF) % 360).toFloat(), 0.42f, 0.36f)

/** The viewer's picture in a circle; their initials on their colour until it loads, and for good when there is none (AUTH-20). */
@Composable
internal fun AccountAvatar(account: Account, size: Dp = 40.dp) {
    var loaded by remember(account.key) { mutableStateOf(false) }
    Box(Modifier.size(size).clip(CircleShape).background(profileColor(account.user.id)), contentAlignment = Alignment.Center) {
        if (!loaded) Text(accountInitials(account.user.name), color = Color.White, modifier = Modifier.probe("initials:${account.key}"),
            style = if (size >= 88.dp) MaterialTheme.typography.displaySmall else MaterialTheme.typography.titleSmall)
        coil3.compose.AsyncImage(userImageUrl(account.server, account.user, (size.value * 2).toInt()), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
            onSuccess = { loaded = true }, onError = { loaded = false })
    }
}

@Composable
internal fun AccountsPage(state: DesktopState, controller: DesktopController, onRemove: (Account) -> Unit) {
    var managing by remember { mutableStateOf(false) }
    val actions = remember(controller) { controller.authActions() }
    if (!managing && state.accounts.isNotEmpty()) ProfilePicker(state, actions, controller::returnFocusDone) { managing = true }
    else Box {
        AccountsList(state, actions, onFocusRestored = controller::returnFocusDone, onRemove = onRemove)
        if (state.accounts.isNotEmpty()) TextButton({ managing = false }, Modifier.align(Alignment.TopEnd).padding(12.dp).controlFocus().probe("profiles-done")) { Text("Done") }
    }
}

/**
 * AUTH-20: who is watching, as faces. A line under a name only when that viewer can't simply start; adding someone is a
 * face of its own, and everything about saved sign-ins waits behind Manage profiles.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProfilePicker(state: DesktopState, c: AuthActions, onFocusRestored: () -> Unit = {}, onManage: () -> Unit) {
    val servers = (state.rememberedServers + state.accounts.map { it.server }).distinctBy { it.id to it.url }
    val several = servers.distinctBy { it.id }.size > 1
    val page = LocalDesktopPage.current
    LaunchedEffect(state.busy, state.returnFocus, state.accounts.map { it.key }) {
        if (state.busy) return@LaunchedEffect
        val back = state.returnFocus?.takeIf { tag -> state.accounts.any { "account:${it.key}" == tag } }
        val last = DesktopUiProbe.lastFocus[page]
        val target = back ?: if (last == null || !last.startsWith("account:") || state.accounts.none { "account:${it.key}" == last }) "account:${(state.accounts.firstOrNull { it.key == state.account?.key } ?: state.accounts.first()).key}" else return@LaunchedEffect
        DesktopUiProbe.lastFocus[page] = target
        withFrameNanos { }
        DesktopUiProbe.requestFocus[target]?.let { runCatching { it.requestFocus() } }
        if (back != null) onFocusRestored()
    }
    val scroll = rememberScrollState()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().heightIn(min = maxHeight).verticalScroll(scroll).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("Who's watching?", Modifier.semantics { heading() }, style = MaterialTheme.typography.displaySmall)
            Spacer(Modifier.height(40.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                state.accounts.forEach { a ->
                    val signedOut = a.expired || a.accessToken.isBlank()
                    val line = listOfNotNull(if (signedOut) "Signed out" else null, serverDisplayName(a.server, servers).takeIf { several }).joinToString(" · ")
                    ProfileTile(a.user.name, line, "account:${a.key}", { c.selectAccount(a.key) }) { AccountAvatar(a, 112.dp) }
                }
                val home = state.account?.server ?: state.accounts.first().server
                ProfileTile("Add user", "", "add-account:${home.id}", { c.addAccountOn(home) }, enabled = !state.busy) {
                    Box(Modifier.size(112.dp).background(veil(.09f), CircleShape), contentAlignment = Alignment.Center) { Icon(app.pictureshow.tvIcon("add"), null, Modifier.size(40.dp)) }
                }
            }
            Spacer(Modifier.height(40.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(c::addServer, Modifier.controlFocus().probe("add-server")) { Text("Switch server") }
                TextButton(onManage, Modifier.controlFocus().probe("manage-profiles")) { Text("Manage profiles") }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable
private fun ProfileTile(name: String, line: String, tag: String, onClick: () -> Unit, enabled: Boolean = true, face: @Composable () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Column(
        Modifier.width(148.dp).controlFocus(RoundedCornerShape(18.dp)).probe(tag).clip(RoundedCornerShape(18.dp)).background(if (hovered) veil(.07f) else Color.Transparent)
            .clickable(interaction, LocalIndication.current, enabled, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = listOf(name, line).filter(String::isNotEmpty).joinToString(", ") }.padding(vertical = 16.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.clearAndSetSemantics {}) { face() }
        Text(name, Modifier.padding(top = 14.dp).clearAndSetSemantics {}, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (line.isNotEmpty()) Text(line, Modifier.padding(top = 2.dp).clearAndSetSemantics {}, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun AccountsList(state: DesktopState, c: AuthActions, onFocusRestored: () -> Unit = {}, onRemove: (Account) -> Unit) {
    val servers = (state.rememberedServers + state.accounts.map { it.server }).distinctBy { it.id to it.url }
    val page = LocalDesktopPage.current
    LaunchedEffect(state.busy, state.account?.key, state.accounts.map { it.key }, state.returnFocus) {
        val preferred = state.returnFocus?.takeIf { tag -> state.accounts.any { "account:${it.key}" == tag } }
        if (!state.busy && preferred != null) {
            withFrameNanos { }
            DesktopUiProbe.requestFocus[preferred]?.let { requester ->
                DesktopUiProbe.lastFocus[page] = preferred
                requester.requestFocus()
                onFocusRestored()
            }
            return@LaunchedEffect
        }
        // The shell restores a page's last focus when it settles. On this page that could be a Remove button (after an
        // earlier removal dialog) or Sign out, which is gone once used: start on the current or first account instead.
        val last = DesktopUiProbe.lastFocus[page]
        if (!state.busy && (last == null || last.startsWith("remove:") || last == "accounts-sign-out" || (last.startsWith("account:") && state.accounts.none { "account:${it.key}" == last }))) {
            val first = state.accounts.firstOrNull { it.key == state.account?.key } ?: state.accounts.firstOrNull()
            if (first != null) DesktopUiProbe.lastFocus[page] = "account:${first.key}" else DesktopUiProbe.lastFocus.remove(page)
        }
    }
    FormPage("Manage profiles", "Removing someone only forgets them on this computer.") {
        state.account?.let { current ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 16.dp, vertical = 12.dp).probe("current-account"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Signed in as ${current.user.name}" + serverDisplayName(current.server, servers)?.let { " on $it" }.orEmpty() + ".")
                    Text(SIGN_OUT_CONSEQUENCE_COPY, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                QuietButton(onClick = c::signOut, enabled = !state.busy, modifier = Modifier.controlFocus().heightIn(min = 40.dp).probe("accounts-sign-out")) { Text("Sign out") }
            }
        }
        servers.forEach { s ->
            val label = serverDisplayName(s, servers) ?: "your server"
            val onServer = state.accounts.filter { it.server.id == s.id && it.server.url == s.url }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(label.replaceFirstChar(Char::uppercase), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                onServer.forEach { a -> AccountRow(a, current = a.key == state.account?.key, select = { c.selectAccount(a.key) }, remove = { onRemove(a) }) }
                QuietButton(onClick = { c.addAccountOn(s) }, enabled = !state.busy, modifier = Modifier.controlFocus().heightIn(min = 40.dp).probe("add-account:${s.id}")) {
                    Text(if (onServer.isEmpty()) "Sign in on $label" else "Sign in another user on $label", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        QuietButton(onClick = c::addServer, modifier = Modifier.controlFocus().heightIn(min = 40.dp).probe("add-server")) { Text("Add a server") }
    }
}

@Composable
private fun AccountRow(a: Account, current: Boolean, select: () -> Unit, remove: () -> Unit) {
    val rowHover = remember { MutableInteractionSource() }
    val rowHovered by rowHover.collectIsHoveredAsState()
    var removeFocused by remember { mutableStateOf(false) }
    val removeHover = remember { MutableInteractionSource() }
    val removeHovered by removeHover.collectIsHoveredAsState()
    Row(
        Modifier.controlFocus(RoundedCornerShape(12.dp)).fillMaxWidth().heightIn(min = 72.dp).clip(RoundedCornerShape(12.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .hoverable(rowHover)
            // probe before clickable: its FocusRequester binds the next focus target, which must be the row, not Remove inside it.
            .probe("account:${a.key}").clickable(role = Role.Button, onClick = select)
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AccountAvatar(a)
        Column(Modifier.weight(1f)) {
            Text(a.user.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (current) "Watching now" else if (a.expired || a.accessToken.isBlank()) "Signed out · Sign in again to continue" else "Saved on this computer",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!current && (a.expired || a.accessToken.isBlank())) {
            Icon(DesktopGlyph.ChevronRight, contentDescription = "Sign in as ${a.user.name}",
                modifier = Modifier.size(20.dp).probe("account-sign-in:${a.key}"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // The icon alone didn't read as Remove (D-15): the word shows while the row or the button has the pointer or
        // focus. The button keeps its width so nothing shifts when it appears.
        TextButton(
            onClick = remove,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
            modifier = Modifier.controlFocus().width(112.dp).heightIn(min = 40.dp).hoverable(removeHover).onFocusChanged { removeFocused = it.isFocused }
                .probe("remove:${a.key}").semantics { contentDescription = "Remove ${a.user.name}" }
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                Text("Remove", modifier = Modifier.probe("remove-label:${a.key}")); Spacer(Modifier.width(8.dp))
                Icon(DesktopGlyph.Remove, contentDescription = null, modifier = Modifier.size(20.dp))
            }
        }
    }
}
