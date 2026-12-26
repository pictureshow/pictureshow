/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)


package app.pictureshow.desktop

import app.pictureshow.ui.look.OutlinedTextField
import app.pictureshow.ui.look.FilterChip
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

/** From here on the code for another device has its place beside the servers: the smallest window at the ordinary text size has it. */
private val TWO_COLUMNS = 780.dp

@Composable
internal fun FormPage(title: String, subtitle: String, beside: (@Composable () -> Unit)? = null, posters: List<String> = emptyList(), content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    // A plain box: one that measures first composes the fields too late for the page's first focus.
    Box(Modifier.fillMaxSize()) {
        val across = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp() }
        val inset = maxOf(LocalPageInset.current, (across - 1040.dp) / 2)
        Box(Modifier.fillMaxSize().underMenu(LocalMenuWidth.current)) { SignInWall(posters) }
        // From a fixed height down, so the heading stands still while servers and codes arrive under it.
        val down = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
        Row(Modifier.align(Alignment.TopStart).fillMaxWidth().verticalScroll(scroll).padding(start = inset, end = 32.dp, top = if (across < TWO_COLUMNS) 32.dp else maxOf(32.dp, down * .2f), bottom = 32.dp), horizontalArrangement = Arrangement.spacedBy(if (across < 1000.dp) 40.dp else 96.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.widthIn(max = 440.dp).then(if (beside == null) Modifier.fillMaxWidth() else Modifier.weight(1f, fill = false)), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Text("Pictureshow", Modifier.padding(bottom = 14.dp), fontFamily = NameMark, style = MaterialTheme.typography.headlineMedium, color = LocalLook.current.amber)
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
    fun discover(quietly: Boolean = false)
    fun connect(address: String)
    /** With what a login in front of the server asks for (AUTH-21). */
    fun connect(address: String, headers: List<CustomHeader>) = connect(address)
    /** A server that a search found: its http:// isn't the viewer's word (AUTH-29). */
    fun connectFound(address: String) = connect(address)
    fun connectUnencrypted() {}
    fun leaveUnencrypted() {}
    /** The names of a saved server's headers with their values; null when they can't be opened. */
    fun headersOf(server: Server): List<CustomHeader>? = emptyList()
    fun saveHeaders(server: Server, headers: List<CustomHeader>) {}
    fun signIn(username: String, password: String)
    /** The code to show, once the server has given one; empty when there is none to be had. */
    fun quickCodes(server: Server): kotlinx.coroutines.flow.Flow<String> = kotlinx.coroutines.flow.emptyFlow()
    /** Posters for the wall, from an account that is signed in on this server already; none without one. */
    suspend fun posters(server: Server?): List<String> = emptyList()
    /** This computer as a new device that others at home can let in; null where nobody can. */
    fun newComputer(): DesktopNewComputer? = null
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
        override fun discover(quietly: Boolean) = c.discover(quietly)
        override fun connect(address: String) = c.connect(address)
        override fun connect(address: String, headers: List<CustomHeader>) = c.connect(address, headers)
        override fun connectFound(address: String) = c.connect(address, lookUp = app.pictureshow.core.AddressCandidates.suggested(address))
        override fun connectUnencrypted() = c.connectUnencrypted()
        override fun leaveUnencrypted() = c.leaveUnencrypted()
        override fun headersOf(server: Server) = secureServerHeaderOrigin(server.url)?.let { c.serverHeaders.entries.value[it] }.let { if (it == null) emptyList() else it.headers }
        override fun saveHeaders(server: Server, headers: List<CustomHeader>) { c.keepHeaders(server, headers) }
        override fun signIn(username: String, password: String) = c.signIn(username, password)
        override fun quickCodes(server: Server) = c.quickCodes(server)
        override suspend fun posters(server: Server?): List<String> {
            val accounts = c.state.value.accounts.filter { it.signedIn }
            val account = accounts.firstOrNull { it.server.url == server?.url } ?: accounts.firstOrNull().takeIf { server == null } ?: return emptyList()
            // Not shown: Jellyfin query parameters.
            return c.client.items(account, BrowseQuery(parentId = "", includeItemTypes = "Movie,Series", recursive = true, sortBy = "Random", limit = 36)).success()?.items.orEmpty()
                .mapNotNull { item -> cardImage(item, false)?.let { imageRefUrl(account.server, it, 336) } }
        }
        override fun newComputer() = DesktopNewComputer(c)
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
internal val SIGN_OUT_PASSWORD_COPY: String get() = tr("You'll need the password to sign in again.")
internal val SIGN_OUT_CONSEQUENCE_COPY: String get() = tr("You'll need the password to sign in again. Your account stays saved on this computer.")
internal val WRONG_CREDENTIALS_COPY: String get() = tr("That username and password didn't work. Check them and try again.")
/** AUTH-04: how many public users the picker shows before "Show all N users". */
internal const val PUBLIC_USERS_SHOWN = 8

@Composable
internal fun ServerPage(state: DesktopState, c: DesktopController) = ServerForm(state, remember(c) { c.authActions() })

/**
 * AUTH-01: nobody is asked for an address first. The servers used before, then those that answer at home, each one click away;
 * the address stands behind a line of its own for whoever needs it.
 */
@Composable
internal fun ServerForm(state: DesktopState, c: AuthActions) {
    LaunchedEffect(Unit) { c.discover() }
    // The first search on a Mac is over before the viewer has allowed it, and a server may only just be starting: it goes on until one answers.
    LaunchedEffect(state.discovering, state.discovered.isEmpty()) {
        while (!state.discovering && state.discovered.isEmpty()) { delay(2_000); c.discover(quietly = true) }
    }
    var address by remember { mutableStateOf("") }
    var typing by remember { mutableStateOf(false) }
    var asked by remember { mutableStateOf<String?>(null) }
    var headers by remember { mutableStateOf(emptyList<CustomHeader>()) }
    var headersOpen by remember { mutableStateOf(false) }
    var missing by remember { mutableStateOf(false) }
    val addressFocus = remember { FocusRequester() }
    val submit: () -> Unit = {
        if (address.isBlank()) { missing = true; addressFocus.requestFocus() } else if (!state.busy) c.connect(address, headers)
    }
    // What went wrong stands where the viewer pressed, at the address they typed or at the server they chose.
    val problem = state.error?.takeIf { !state.busy }
    val typed = address.isNotBlank() && address == state.serverAddress
    LaunchedEffect(problem) { if (problem != null && typed) addressFocus.requestFocus() }
    val posters by produceState(emptyList<String>()) { value = c.posters(null) }
    val known = state.rememberedServers
    val found = state.discovered.filter { d -> known.none { it.id.replace("-", "").equals(d.id.replace("-", ""), ignoreCase = true) } }
    // The first server that answers takes the keyboard, unless the viewer has begun something else.
    val firstFound = remember { FocusRequester() }
    val joining = rememberNewComputer(c)
    val offered = joining?.offered()
    if (offered != null) {
        FormPage(tr("Is this your server?"), offered.server.url, posters = posters) {
            val first = remember { FocusRequester() }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button({ joining.computer.accept(offered) }, Modifier.focusRequester(first).controlFocus().heightIn(min = 48.dp).probe("join:mine")) { Text(tr("Yes, that's mine")) }
                QuietButton({ joining.picked = null; joining.computer.declined() }, Modifier.controlFocus().heightIn(min = 48.dp).probe("join:not-mine")) { Text(tr("No")) }
            }
            LaunchedEffect(Unit) { withFrameNanos { }; runCatching { first.requestFocus() } }
        }
        return
    }
    state.unencrypted?.let { only ->
        FormPage(tr("Connect without encryption?"), app.pictureshow.core.unencrypted(only).message, posters = posters) {
            val first = remember { FocusRequester() }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(c::leaveUnencrypted, Modifier.focusRequester(first).controlFocus().heightIn(min = 48.dp).probe("unencrypted-cancel")) { Text(tr("Cancel")) }
                QuietButton(c::connectUnencrypted, Modifier.controlFocus().heightIn(min = 48.dp).probe("unencrypted-connect")) { Text(tr("Connect")) }
            }
            LaunchedEffect(Unit) { withFrameNanos { }; runCatching { first.requestFocus() } }
        }
        return
    }
    joining?.picked?.let { picked ->
        Box(Modifier.onPreviewKeyEvent { e -> (e.key == Key.Escape && e.type == KeyEventType.KeyDown).also { if (it) joining.picked = null } }) {
            FormPage(tr("Enter the code shown on {tv}", "tv" to nameOf(picked.device)), "", posters = posters) { NewComputerTyping(joining, picked) }
        }
        return
    }
    val wide = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } >= TWO_COLUMNS
    LaunchedEffect(found.isNotEmpty()) { if (found.isNotEmpty() && known.isEmpty() && !typing && !state.busy) { withFrameNanos { }; runCatching { firstFound.requestFocus() } } }
    FormPage(tr("Connect to your server"), "", if (wide && joining != null) ({ NewComputerCode(joining, Modifier.padding(top = 24.dp).width(320.dp)) }) else null, posters) {
        joining?.let { SignedInHere(it) }
        // A container's id is no name (AUTH-20): such a server goes by what it is, with its address under it.
        if (known.isNotEmpty()) ServerHeading(tr("Your servers"))
        known.forEach { s -> ServerRow(serverDisplayName(s, known) ?: tr("Jellyfin server"), s.url, !state.busy, "server:${s.id}", problem?.takeIf { !typed && s.url == state.serverAddress }) { address = ""; c.connect(s.url) } }
        if (found.isNotEmpty()) ServerHeading(tr("Jellyfin on this network"))
        found.forEachIndexed { i, d ->
            val name = serverDisplayName(Server(d.id, d.name, d.address, ""), emptyList()) ?: tr("Jellyfin server")
            val trouble = problem?.takeIf { !typed && d.address == state.serverAddress }
            // Anybody on this network can answer like a server, so its whole address is shown and the viewer says whose it is before a code or password goes there.
            if (asked == d.address) ServerQuestion(d.address, trouble, state.busy, { asked = null }) { address = ""; c.connectFound(d.address) }
            else ServerRow(name, d.address, !state.busy, "server:${d.id}", trouble, if (i == 0) Modifier.focusRequester(firstFound) else Modifier, whole = true) { if (state.error != null) c.clearError(); asked = d.address; typing = false }
        }
        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.discovering) {
                CircularProgressIndicator(Modifier.size(18.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, strokeWidth = 2.dp)
                Text(tr("Looking for servers at home…"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                if (known.isEmpty() && found.isEmpty()) Text(tr("No server found on this network"), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.onSurfaceVariant)
                InlineTextAction(tr("Search again"), "discover", { c.discover() })
            }
        }
        if (!typing) InlineTextAction(tr("Type an address"), "type-address", { typing = true; asked = null })
        else {
            // For translators: jellyfin.example.com is an example and stays as it is.
            val example = tr("For example, jellyfin.example.com")
            OutlinedTextField(
                address, { address = it; if (it.isNotBlank()) missing = false; if (state.error != null) c.clearError() },
                label = { Text(tr("Server address")) },
                supportingText = { Text(if (missing) ADDRESS_HELP else problem?.takeIf { typed } ?: example, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) },
                isError = missing || problem != null && typed, singleLine = true, enabled = !state.busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth().focusRequester(addressFocus).probe("server-address")
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Button(onClick = submit, enabled = !state.busy, modifier = Modifier.widthIn(min = 160.dp).controlFocus().heightIn(min = 48.dp).probe("connect")) { Text(if (state.busy) tr("Connecting…") else tr("Connect")) }
                InlineTextAction(customHeadersLabel(headers.size), "custom-headers", { headersOpen = true })
            }
            if (headersOpen) ServerHeadersDialog(headers, lost = false, { headersOpen = false }) { headers = it }
            LaunchedEffect(Unit) { withFrameNanos { }; addressFocus.requestFocus() }
        }
        if (state.accounts.isNotEmpty()) InlineTextAction(tr("Remembered accounts"), "remembered-accounts", c::accounts)
        if (!wide && joining != null) NewComputerCode(joining, Modifier.fillMaxWidth(), under = true)
    }
}

@Composable
private fun ServerQuestion(address: String, problem: String?, busy: Boolean, no: () -> Unit, yes: () -> Unit) = Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = LocalLook.current.panel) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(tr("Is this your server?"), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Text(address, style = MaterialTheme.typography.bodyLarge)
        problem?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        val first = remember { FocusRequester() }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(yes, Modifier.focusRequester(first).controlFocus().heightIn(min = 48.dp).probe("server-mine"), enabled = !busy) { Text(if (busy) tr("Connecting…") else tr("Yes, that's mine")) }
            QuietButton(no, Modifier.controlFocus().heightIn(min = 48.dp).probe("server-not-mine"), enabled = !busy) { Text(tr("No")) }
        }
        LaunchedEffect(Unit) { withFrameNanos { }; runCatching { first.requestFocus() } }
    }
}

@Composable
private fun ServerHeading(text: String) = Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)

/** A server one click away: its name over its address. */
@Composable
private fun ServerRow(name: String, address: String, enabled: Boolean, tag: String, problem: String?, modifier: Modifier = Modifier, whole: Boolean = false, onClick: () -> Unit) = Surface(
    onClick, modifier.fillMaxWidth().pressed().probe(tag).controlFocus(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)), enabled = enabled,
    shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp), color = LocalLook.current.panel
) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(app.pictureshow.touchActionIcon("computer"), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            Text(if (whole) address else address.removePrefix("https://").removePrefix("http://").trimEnd('/'), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    // Another server answers here: the password wasn't sent, and doesn't wait in the form for the next try.
    val stranger = state.strangerAt != null && state.error == app.pictureshow.core.anotherServerText
    LaunchedEffect(stranger, state.busy) { if (stranger && !state.busy) password = TextFieldValue("") }
    LaunchedEffect(state.busy) { if (!state.busy) submitted = false }
    // Its place is kept while the server is asked for a code, so nothing moves when one comes.
    var asking by remember(serverKey) { mutableStateOf(state.server != null) }
    val code by produceState<String?>(null, serverKey) { value = null; state.server?.let { server -> c.quickCodes(server).collect { value = it.ifEmpty { null } } }; asking = false }
    // AUTH-04: a code asks nobody to type a password. The form is one click away, and there at once for a saved account or without a code.
    var byPassword by remember(serverKey, savedUsername) { mutableStateOf(false) }
    val codeFirst = (code != null || asking) && !byPassword && savedUsername.isNullOrBlank() && !credentialsRejected
    // A sign-in that opens with no username starts there, whatever this page last had focused (a new account after an
    // earlier sign-in left Password as the page's remembered focus). Fields are disabled while busy, so wait for idle.
    val page = LocalDesktopPage.current
    LaunchedEffect(serverKey, savedUsername, state.busy, codeFirst) {
        if (!codeFirst && !state.busy && !credentialsRejected) {
            withFrameNanos { }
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
    val width = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val besideFits = width >= if (state.account == null) 920.dp else 1140.dp
    val beside: (@Composable () -> Unit)? = if (!codeFirst && besideFits && code != null) ({ QuickCodePanel(code, tr("Or use your phone"), Modifier.padding(top = 24.dp).width(320.dp)) }) else null
    val posters by produceState(emptyList<String>(), serverKey) { value = c.posters(state.server) }
    FormPage(tr("Sign in"), state.server?.let { serverDisplayName(it, state.rememberedServers) } ?: tr("Your Jellyfin server"), beside, posters) {
        if (codeFirst) {
            QuickCodePanel(code, null, Modifier.fillMaxWidth())
            val other = remember { FocusRequester() }
            QuietButton(onClick = { byPassword = true }, modifier = Modifier.focusRequester(other).controlFocus().heightIn(min = 48.dp).probe("use-password")) { Text(tr("Use a password")) }
            LaunchedEffect(Unit) { withFrameNanos { }; runCatching { other.requestFocus() } }
            return@FormPage
        }
        OutlinedTextField(
            username, { username = it; if (it.isNotBlank()) missing = false; c.clearError() },
            label = { Text(tr("Username")) },
            supportingText = if (missing) ({ Text(tr("Enter your username.")) }) else null,
            isError = missing, singleLine = true, enabled = !state.busy,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onNext = { passwordFocus.requestFocus() }),
            modifier = Modifier.fillMaxWidth().focusRequester(usernameFocus).probe("username")
        )
        if (confirmedPick != null) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.probe("signing-in-as")) {
            val parts = tr("Signing in as {name}", "name" to "\u0000").split('\u0000', limit = 2)
            if (parts[0].isNotEmpty()) Text(parts[0], color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(confirmedPick, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (parts.size > 1 && parts[1].isNotEmpty()) Text(parts[1], color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(" · ", color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { picked = null; username = ""; c.clearError(); usernameFocus.requestFocus() }, contentPadding = PaddingValues(horizontal = 4.dp), modifier = Modifier.controlFocus().probe("not-you")) { Text(tr("Not you?")) }
        }
        OutlinedTextField(password, { value ->
            // Cursor/selection changes are not a corrected credential. Keep the
            // rejection visible until the viewer actually edits the password.
            val edited = value.text != password.text
            password = value
            if (edited) c.clearError()
        }, label = { Text(tr("Password")) },
            supportingText = if (credentialsRejected) ({ Text(WRONG_CREDENTIALS_COPY) }) else null,
            isError = credentialsRejected, singleLine = true,
            visualTransformation = if(show) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                // For translators: button to reveal or mask the typed password.
                val action = if (show) tr("Hide") else tr("Show")
                val spoken = if (show) tr("Hide password") else tr("Show password")
                TextButton(onClick = { show = !show }, modifier = Modifier.controlFocus().semantics { contentDescription = spoken }) { Text(action) }
            },
            enabled = !state.busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            modifier = Modifier.fillMaxWidth().focusRequester(passwordFocus).probe("password")
        )
        Button(onClick = { submit() }, enabled = username.isNotBlank() && !state.busy, modifier = Modifier.widthIn(min = 160.dp).controlFocus().heightIn(min = 48.dp).probe("sign-in")) { Text(if (state.busy && submitted) tr("Signing in…") else tr("Sign in")) }
        if (beside == null && code != null && byPassword) QuietButton(onClick = { byPassword = false }, enabled = !state.busy, modifier = Modifier.controlFocus().heightIn(min = 48.dp).probe("use-code")) { Text(tr("Use a code")) }
        val users = state.publicUsers
        if (users.isNotEmpty()) {
            Text(tr("Or choose your name"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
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
                    TextButton(onClick = { allUsers = true }, modifier = Modifier.controlFocus().heightIn(min = 32.dp).probe("show-all-users")) { Text(trn(users.size, "Show {n} user", "Show all {n} users")) }
                }
            }
            }
            // The button that was focused goes away: keep focus where the list grew.
            LaunchedEffect(allUsers) { if (allUsers && users.size > PUBLIC_USERS_SHOWN) firstRevealedUser.requestFocus() }
        }
    }
}

/** AUTH-04: signing in without typing, from a phone, a TV or another computer that is signed in already. */
@Composable
private fun QuickCodePanel(code: String?, title: String?, modifier: Modifier) = Surface(modifier, shape = RoundedCornerShape(16.dp), color = LocalLook.current.panel) {
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (title != null) Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        val spoken = code?.let { tr("Quick Connect code {code}", "code" to it.toCharArray().joinToString(" ")) } ?: tr("Getting your code…")
        // Dots hold the code's place until the server has given one.
        Text(code?.chunked(3)?.joinToString(" ") ?: "··· ···", Modifier.then(if (code != null) Modifier.probe("quick-code") else Modifier).semantics { contentDescription = spoken; liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.displayMedium, color = if (code == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
        Text(tr("Where you're signed in already, open Quick Connect in Settings and enter this code."), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    "${server.url.trimEnd('/')}/Users/${user.id.encodeURLPathPart()}/Images/Primary?maxWidth=$size&maxHeight=$size&quality=90" +
        DesktopProfilePictures.version(server.id, user.id)?.let { "&tag=${it.encodeURLPathPart()}" }.orEmpty()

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
    // Nobody is left to manage: on to the first page, once the last one's sign-out has been sent.
    val empty = state.accounts.isEmpty() && !state.busy
    LaunchedEffect(empty) { if (empty) actions.addServer() }
    if (!managing && state.accounts.isNotEmpty()) ProfilePicker(state, actions, controller::returnFocusDone) { managing = true }
    else Box {
        AccountsList(state, actions, onFocusRestored = controller::returnFocusDone, onRemove = onRemove)
        if (state.accounts.isNotEmpty()) TextButton({ managing = false }, Modifier.align(Alignment.TopEnd).padding(12.dp).controlFocus().probe("profiles-done")) { Text(tr("Done")) }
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
            Text(tr("Who's watching?"), Modifier.semantics { heading() }, style = MaterialTheme.typography.displaySmall)
            Spacer(Modifier.height(40.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                state.accounts.forEach { a ->
                    val signedOut = a.expired || a.accessToken.isBlank()
                    val line = listOfNotNull(if (signedOut) tr("Signed out") else null, serverDisplayName(a.server, servers).takeIf { several }).joinToString(" · ")
                    ProfileTile(a.user.name, line, "account:${a.key}", { c.selectAccount(a.key) }) { AccountAvatar(a, 112.dp) }
                }
                val home = state.account?.server ?: state.accounts.first().server
                ProfileTile(tr("Add user"), "", "add-account:${home.id}", { c.addAccountOn(home) }, enabled = !state.busy) {
                    Box(Modifier.size(112.dp).background(veil(.09f), CircleShape), contentAlignment = Alignment.Center) { Icon(app.pictureshow.tvIcon("add"), null, Modifier.size(40.dp)) }
                }
            }
            Spacer(Modifier.height(40.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(c::addServer, Modifier.controlFocus().probe("add-server")) { Text(tr("Switch server")) }
                TextButton(onManage, Modifier.controlFocus().probe("manage-profiles")) { Text(tr("Manage profiles")) }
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
            .semantics(mergeDescendants = true) { contentDescription = commas(listOf(name, line).filter(String::isNotEmpty)) }.padding(vertical = 16.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.clearAndSetSemantics {}) { face() }
        Text(name, Modifier.padding(top = 14.dp).clearAndSetSemantics {}, style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
    FormPage(tr("Manage profiles"), tr("Removing someone only forgets them on this computer.")) {
        state.account?.let { current ->
            val currentServer = serverDisplayName(current.server, servers)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 16.dp, vertical = 12.dp).probe("current-account"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (currentServer != null) tr("Signed in as {user} on {server}.", "user" to current.user.name, "server" to currentServer)
                        else tr("Signed in as {user}.", "user" to current.user.name)
                    )
                    Text(SIGN_OUT_CONSEQUENCE_COPY, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                QuietButton(onClick = c::signOut, enabled = !state.busy, modifier = Modifier.controlFocus().heightIn(min = 40.dp).probe("accounts-sign-out")) { Text(tr("Sign out")) }
            }
        }
        servers.forEach { s ->
            val serverName = serverDisplayName(s, servers)
            val onServer = state.accounts.filter { it.server.id == s.id && it.server.url == s.url }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(serverName?.replaceFirstChar(Char::uppercase) ?: tr("Your server"), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                onServer.forEach { a -> AccountRow(a, current = a.key == state.account?.key, select = { c.selectAccount(a.key) }, remove = { onRemove(a) }) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    QuietButton(onClick = { c.addAccountOn(s) }, enabled = !state.busy, modifier = Modifier.controlFocus().heightIn(min = 40.dp).probe("add-account:${s.id}")) {
                        Text(when {
                            serverName != null && onServer.isEmpty() -> tr("Sign in on {server}", "server" to serverName)
                            serverName != null -> tr("Sign in another user on {server}", "server" to serverName)
                            onServer.isEmpty() -> tr("Sign in on your server")
                            else -> tr("Sign in another user on your server")
                        }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (secureServerHeaderOrigin(s.url) != null) {
                        var open by remember(s.url) { mutableStateOf(false) }
                        var saved by remember(s.url) { mutableStateOf(c.headersOf(s)) }
                        InlineTextAction(customHeadersLabel(saved?.size ?: 0, saved == null), "headers:${s.id}", { open = true })
                        if (open) ServerHeadersDialog(saved.orEmpty(), lost = saved == null, { open = false }) { c.saveHeaders(s, it); saved = it }
                    }
                }
            }
        }
        QuietButton(onClick = c::addServer, modifier = Modifier.controlFocus().heightIn(min = 40.dp).probe("add-server")) { Text(tr("Add a server")) }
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
            Text(if (current) tr("Watching now") else if (a.expired || a.accessToken.isBlank()) tr("Signed out · Sign in again to continue") else tr("Saved on this computer"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!current && (a.expired || a.accessToken.isBlank())) {
            Icon(DesktopGlyph.ChevronRight, contentDescription = tr("Sign in as {name}", "name" to a.user.name),
                modifier = Modifier.size(20.dp).probe("account-sign-in:${a.key}"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // The icon alone didn't read as Remove (D-15): the word shows while the row or the button has the pointer or
        // focus. The button keeps its width so nothing shifts when it appears.
        TextButton(
            onClick = remove,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
            modifier = Modifier.controlFocus().width(112.dp).heightIn(min = 40.dp).hoverable(removeHover).onFocusChanged { removeFocused = it.isFocused }
                .probe("remove:${a.key}").semantics { contentDescription = tr("Remove {user}", "user" to a.user.name) }
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Remove"), modifier = Modifier.probe("remove-label:${a.key}")); Spacer(Modifier.width(8.dp))
                Icon(DesktopGlyph.Remove, contentDescription = null, modifier = Modifier.size(20.dp))
            }
        }
    }
}
