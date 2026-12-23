package app.pictureshow

import androidx.annotation.VisibleForTesting
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pictureshow.core.Account
import app.pictureshow.core.AccountSnapshot
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ClientResult
import app.pictureshow.core.CustomHeader
import app.pictureshow.core.DiscoveredServer
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.JellyfinService
import app.pictureshow.core.PendingQuickConnect
import app.pictureshow.core.QuickConnectState
import app.pictureshow.core.Server
import app.pictureshow.core.ServerDiscovery
import app.pictureshow.core.SignInHeaders
import app.pictureshow.core.User
import app.pictureshow.core.mergeCustomHeader
import app.pictureshow.core.pendingHeaderOrigins
import app.pictureshow.core.secureHeaderProbeAddress
import app.pictureshow.core.secureServerHeaderOrigin
import app.pictureshow.core.serverHeaderOrigin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SAVE_ERROR = "Could not save accounts on this device. Please try again."

class SessionViewModel(private val accounts: AccountStore, private val service: JellyfinService) : ViewModel() {
    data class State(val loading: Boolean = true, val snapshot: AccountSnapshot = AccountSnapshot(), val error: String? = null)

    private val mutableState = MutableStateFlow(State())
    val state = mutableState.asStateFlow()
    private var loading: Job? = null
    private val refreshing = mutableSetOf<Pair<String, String>>()

    init {
        load()
    }

    fun load() {
        if (loading?.isActive == true) return
        loading = viewModelScope.launch {
            mutableState.update { it.copy(loading = true, error = null) }
            try {
                accounts.load()
                // Rotate legacy credentials before the player can capture an old token. Offline/disabled
                // servers keep working with the stored identity; this optional upgrade has a time bound.
                separateLegacyDevices(accounts, service)
                var restored = false
                var selection: Triple<String, String, String>? = null
                accounts.snapshots.collect { snapshot ->
                    // Home uses the saved account immediately; public-info requests never gate navigation.
                    mutableState.value = State(false, snapshot)
                    val opened = snapshot.currentAccount?.let { Triple(it.key, it.accessToken, it.server.url) }
                    if (!restored) {
                        snapshot.accounts.map { it.server }.distinctBy { it.id to it.url }.forEach(::refreshServer)
                    } else if (opened != selection) {
                        snapshot.currentAccount?.server?.let(::refreshServer)
                    }
                    selection = opened
                    restored = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutableState.value = State(false, error = "Could not read saved accounts. Please retry.")
            }
        }
    }

    private fun refreshServer(server: Server) {
        val endpoint = server.id to server.url
        if (!refreshing.add(endpoint)) return
        viewModelScope.launch {
            try {
                when (val result = service.probe(server.url)) {
                    is ClientResult.Success -> accounts.refreshServer(server, result.value)
                    is ClientResult.Failure -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Metadata is best effort. Keep the last persisted record on network or storage failure.
            } finally {
                refreshing.remove(endpoint)
            }
        }
    }
}

data class ServerState(
    val address: String = "",
    val scanning: Boolean = false,
    val connecting: Boolean = false,
    val discovered: List<DiscoveredServer> = emptyList(),
    val connected: Server? = null,
    val error: String? = null,
    /** AUTH-21: names of custom headers staged for the next Connect attempt (values are never exposed in UI state). */
    val draftHeaderNames: List<String> = emptyList()
)

internal data class ConnectedServer(val server: Server, val sealedHeaders: String?)

class ServerViewModel(
    private val service: JellyfinService,
    private val discovery: ServerDiscovery,
    private val headersStore: ServerHeadersStore? = null
) : ViewModel() {
    private val mutableState = MutableStateFlow(ServerState())
    val state = mutableState.asStateFlow()
    private var scanJob: Job? = null
    private var connectJob: Job? = null
    private val draftHeaders = mutableListOf<CustomHeader>()
    private var connected: ConnectedServer? = null

    fun address(value: String) {
        mutableState.update { it.copy(address = value, error = null) }
    }

    fun addDraftHeader(header: CustomHeader) {
        val merged = mergeCustomHeader(draftHeaders, header)
        draftHeaders.clear()
        draftHeaders.addAll(merged)
        mutableState.update { it.copy(draftHeaderNames = draftHeaders.map(CustomHeader::name)) }
    }

    fun removeDraftHeader(name: String) {
        draftHeaders.removeAll { it.name.equals(name, ignoreCase = true) }
        mutableState.update { it.copy(draftHeaderNames = draftHeaders.map(CustomHeader::name)) }
    }

    fun scan() {
        if (scanJob?.isActive == true) return
        scanJob = viewModelScope.launch {
            mutableState.update { it.copy(scanning = true, error = null) }
            try {
                // Show each server as it answers rather than after the whole search window. A repeat search keeps
                // the servers already listed in place, then drops any that did not answer this time.
                val found = discovery.discover { server ->
                    mutableState.update { state ->
                        if (state.discovered.any { it.id == server.id }) state else state.copy(discovered = state.discovered + server)
                    }
                }
                val ids = found.map { it.id }.toSet()
                mutableState.update { state ->
                    val kept = state.discovered.filter { it.id in ids }
                    state.copy(discovered = kept + found.filter { server -> kept.none { it.id == server.id } })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutableState.update { it.copy(error = "Can't search your network. Type the server's address instead.") }
            } finally {
                mutableState.update { it.copy(scanning = false) }
            }
        }
    }

    fun connect() = connect(state.value.address, fromDiscovery = false)

    fun connectDiscovered(address: String) = connect(address, fromDiscovery = true)

    private fun connect(address: String, fromDiscovery: Boolean) {
        if (connectJob?.isActive == true) return
        val drafts = if (fromDiscovery) emptyList() else draftHeaders.toList()
        val target = if (drafts.isEmpty()) {
            address
        } else {
            secureHeaderProbeAddress(address) ?: run {
                val error = if (serverHeaderOrigin(address.trim())?.startsWith("http://") == true) {
                    HeaderProblem.HTTPS_REQUIRED.message
                } else {
                    app.pictureshow.core.ADDRESS_HELP
                }
                mutableState.update { it.copy(error = error) }
                return
            }
        }
        val origins = if (drafts.isEmpty()) emptySet() else pendingHeaderOrigins(address)
        connected = null
        connectJob = viewModelScope.launch {
            mutableState.update { it.copy(connecting = true, connected = null, error = null) }
            try {
                headersStore?.reloadIfRetryable()
                when (val result = service.withSignInHeaders(headersStore, origins, drafts) { it.probe(target) }) {
                    is ClientResult.Success -> {
                        val sealed = if (drafts.isEmpty()) {
                            null
                        } else {
                            val origin = checkNotNull(secureServerHeaderOrigin(result.value.url))
                            check(origin in origins)
                            withContext(Dispatchers.IO) { checkNotNull(headersStore).sealSignInHeaders(SignInHeaders(origin, drafts)) }
                        }
                        connected = ConnectedServer(result.value, sealed)
                        if (sealed != null) draftHeaders.clear()
                        mutableState.update {
                            it.copy(connected = result.value, draftHeaderNames = draftHeaders.map(CustomHeader::name))
                        }
                    }
                    is ClientResult.Failure -> mutableState.update { it.copy(error = result.error.message) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: HeaderEditException) {
                mutableState.update { it.copy(error = e.problem.message) }
            } catch (_: Exception) {
                mutableState.update { it.copy(error = HeaderProblem.RETRY.message) }
            } finally {
                mutableState.update { it.copy(connecting = false) }
            }
        }
    }

    internal fun consumeConnected(): ConnectedServer? = connected.also {
        connected = null
        mutableState.update { state -> state.copy(connected = null) }
    }

    fun leave(preserveDrafts: Boolean = false) {
        if (preserveDrafts) return
        scanJob?.cancel()
        connectJob?.cancel()
        draftHeaders.clear()
        connected = null
        mutableState.update { it.copy(connected = null, connecting = false, draftHeaderNames = emptyList()) }
    }
}

data class LoginState(
    val loading: Boolean = true,
    val users: List<User> = emptyList(),
    val username: String = "",
    val password: String = "",
    val quickConnect: Boolean = false,
    val busy: Boolean = false,
    val signedIn: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val retryHeaders: Boolean = false
)

class LoginViewModel(
    val server: Server,
    private val service: JellyfinService,
    private val accounts: AccountStore,
    private val headersStore: ServerHeadersStore? = null,
    private val savedState: SavedStateHandle? = null
) : ViewModel() {
    private val mutableState = MutableStateFlow(LoginState())
    val state = mutableState.asStateFlow()
    private var signInJob: Job? = null

    private var optionsJob: Job? = null

    init {
        loadOptions()
    }

    fun loadOptions() {
        if (optionsJob?.isActive == true) return
        optionsJob = viewModelScope.launch {
            val retry = state.value.retryHeaders
            if (retry) mutableState.update { it.copy(error = it.error?.takeUnless { message -> message == HeaderProblem.RETRY.message }) }
            val attempt = loadSignInHeaders(headersStore, server, savedState, reload = retry)
            if (attempt is SignInHeaderState.Blocked) {
                mutableState.update {
                    it.copy(
                        loading = false,
                        notice = attempt.reason.message,
                        retryHeaders =
                        attempt.reason == HeaderProblem.RETRY
                    )
                }
                return@launch
            }
            val headers = (attempt as SignInHeaderState.Ready).headers
            try {
                service.withSignInHeaders(headersStore, headers) { scoped ->
                    val users = scoped.publicUsers(server)
                    val quick = scoped.quickConnectEnabled(server)
                    mutableState.update {
                        it.copy(
                            loading = false,
                            users = (users as? ClientResult.Success)?.value.orEmpty(),
                            quickConnect = (quick as? ClientResult.Success)?.value == true,
                            retryHeaders = false,
                            notice = if (users is ClientResult.Failure || quick is ClientResult.Failure) {
                                "Some sign-in options could not be loaded. You can still enter a username and password."
                            } else {
                                null
                            }
                        )
                    }
                }
            } catch (e: HeaderEditException) {
                mutableState.update {
                    it.copy(loading = false, notice = e.problem.message, retryHeaders = e.problem == HeaderProblem.RETRY)
                }
            }
        }
    }

    fun username(value: String) {
        mutableState.update { it.copy(username = value, error = null) }
    }
    fun prefillUsername(value: String) {
        if (state.value.username.isBlank() && value.isNotBlank()) username(value)
    }

    fun password(value: String) {
        mutableState.update { it.copy(password = value, error = null) }
    }

    fun signIn() {
        if (signInJob?.isActive == true || state.value.signedIn) return
        val input = state.value
        if (input.username.isBlank()) {
            mutableState.update { it.copy(error = "Enter your username.") }
            return
        }
        signInJob = viewModelScope.launch {
            mutableState.update { it.copy(busy = true, error = null) }
            try {
                val attempt = loadSignInHeaders(headersStore, server, savedState)
                if (attempt is SignInHeaderState.Blocked) {
                    mutableState.update {
                        it.copy(busy = false, error = attempt.reason.message, retryHeaders = attempt.reason == HeaderProblem.RETRY)
                    }
                    return@launch
                }
                mutableState.update {
                    it.copy(retryHeaders = false, notice = it.notice?.takeUnless { message -> message == HeaderProblem.RETRY.message })
                }
                val headers = (attempt as SignInHeaderState.Ready).headers
                val result = service.withSignInHeaders(headersStore, headers) {
                    it.authenticate(server, input.username.trim(), input.password)
                }
                when (result) {
                    is ClientResult.Failure -> mutableState.update { it.copy(busy = false, error = result.error.message) }
                    is ClientResult.Success -> rememberSignedIn(accounts, service, result.value, headers) {
                        savedState?.remove<String>(SIGN_IN_HEADERS)
                        mutableState.update { it.copy(busy = false, signedIn = true, password = "") }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: HeaderEditException) {
                mutableState.update {
                    it.copy(busy = false, error = e.problem.message, retryHeaders = e.problem == HeaderProblem.RETRY)
                }
            } catch (_: Exception) {
                mutableState.update { it.copy(busy = false, password = "", error = SAVE_ERROR) }
            }
        }
    }

    fun leave(preserveInput: Boolean = false) {
        // The retained ViewModel owns both the input and the in-flight authentication request.
        if (preserveInput) return
        signInJob?.cancel()
        mutableState.update { it.copy(password = "", busy = false) }
    }
}

data class QuickState(
    val code: String? = null,
    val renewed: Boolean = false,
    val busy: Boolean = true,
    val signedIn: Boolean = false,
    val disabled: Boolean = false,
    val error: String? = null
)

class QuickConnectViewModel(
    val server: Server,
    private val service: JellyfinService,
    private val accounts: AccountStore,
    private val savedState: SavedStateHandle,
    private val headersStore: ServerHeadersStore? = null
) : ViewModel() {
    @VisibleForTesting
    constructor(server: Server, service: JellyfinService, accounts: AccountStore) :
        this(server, service, accounts, SavedStateHandle(), null)

    private val mutableState = MutableStateFlow(QuickState())
    val state = mutableState.asStateFlow()
    private var polling: Job? = null
    private data class Authorized(val account: Account, val headers: SignInHeaders?)

    private var authorized: Authorized? = null

    private fun pending(): PendingQuickConnect? {
        val code = savedState.get<String>("quick.code") ?: return null
        val secret = savedState.get<String>("quick.secret") ?: return null
        return PendingQuickConnect(code, secret, savedState.get<String>("quick.deviceId"))
    }

    private fun savePending(attempt: PendingQuickConnect?) {
        if (attempt == null) {
            savedState.remove<String>("quick.code")
            savedState.remove<String>("quick.secret")
            savedState.remove<String>("quick.deviceId")
        } else {
            savedState["quick.code"] = attempt.code
            savedState["quick.secret"] = attempt.secret
            savedState["quick.deviceId"] = attempt.deviceId
        }
    }

    private suspend fun remember(signIn: Authorized) {
        authorized = signIn
        savePending(null)
        rememberSignedIn(accounts, service, signIn.account, signIn.headers) {
            savedState.remove<String>(SIGN_IN_HEADERS)
            authorized = null
            mutableState.update { it.copy(busy = false, signedIn = true) }
        }
    }

    fun start() {
        if (polling?.isActive == true || state.value.signedIn) return
        val retryHeaders = state.value.error == HeaderProblem.RETRY.message
        mutableState.update { it.copy(busy = true, error = null, disabled = false) }
        polling = viewModelScope.launch {
            try {
                authorized?.let {
                    remember(it)
                    return@launch
                }
                val attempt = loadSignInHeaders(headersStore, server, savedState, reload = retryHeaders)
                if (attempt is SignInHeaderState.Blocked) {
                    mutableState.update { it.copy(busy = false, error = attempt.reason.message) }
                    return@launch
                }
                val headers = (attempt as SignInHeaderState.Ready).headers
                service.withSignInHeaders(headersStore, headers) { scoped ->
                    scoped.quickConnect(server, pending(), ::savePending).collect { result ->
                        when (result) {
                            is QuickConnectState.Code -> mutableState.value = QuickState(
                                code = result.code,
                                renewed = state.value.renewed || state.value.code?.let { it != result.code } == true,
                                busy = false
                            )
                            is QuickConnectState.Failed -> mutableState.update { it.copy(busy = false, error = result.error.message) }
                            QuickConnectState.Disabled -> mutableState.value = QuickState(busy = false, disabled = true)
                            is QuickConnectState.Authorized -> remember(Authorized(result.account, headers))
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: HeaderEditException) {
                mutableState.update { it.copy(busy = false, error = e.problem.message) }
            } catch (_: Exception) {
                mutableState.update { it.copy(busy = false, error = SAVE_ERROR) }
            }
        }
    }

    fun stop() {
        polling?.cancel()
        polling = null
    }
}

private suspend fun loadSignInHeaders(
    store: ServerHeadersStore?,
    server: Server,
    state: SavedStateHandle?,
    reload: Boolean = false
): SignInHeaderState {
    val sealed = state?.get<String>(SIGN_IN_HEADERS)
    if (store == null) {
        return if (sealed == null) SignInHeaderState.Ready(null) else SignInHeaderState.Blocked(HeaderProblem.RETRY)
    }
    return withContext(Dispatchers.IO) {
        try {
            if (reload) store.load() else store.reloadIfRetryable()
            store.signInHeaders(server.url, sealed)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            SignInHeaderState.Blocked(HeaderProblem.RETRY)
        }
    }
}

private suspend fun <T> JellyfinService.withSignInHeaders(
    store: ServerHeadersStore?,
    attempt: SignInHeaders?,
    call: suspend (JellyfinService) -> T
): T = withSignInHeaders(store, setOfNotNull(attempt?.origin), attempt?.headers.orEmpty(), call)

private suspend fun <T> JellyfinService.withSignInHeaders(
    store: ServerHeadersStore?,
    origins: Set<String>,
    drafts: List<CustomHeader>,
    call: suspend (JellyfinService) -> T
): T {
    if (drafts.isEmpty()) return call(this)
    val headersByOrigin = withContext(Dispatchers.IO) {
        origins.associateWith { origin -> store?.headersWithDrafts(origin, drafts) ?: drafts }
    }
    val lookup = ServerHeadersLookup { url -> headersByOrigin[secureServerHeaderOrigin(url)].orEmpty() }
    return (this as PersistentIdentityService).withHeaders(lookup, call)
}

data class AccountsState(val busy: Boolean = false, val selected: Boolean = false, val error: String? = null)

class AccountsViewModel(private val accounts: AccountStore, private val service: JellyfinService?) : ViewModel() {
    @VisibleForTesting
    constructor(accounts: AccountStore) : this(accounts, null)

    private val mutableState = MutableStateFlow(AccountsState())
    val state = mutableState.asStateFlow()
    val snapshots = accounts.snapshots

    fun removeAccount(key: String) = remove(
        targets = (accounts.snapshots.value.accounts + accounts.snapshots.value.retiredDeviceAccounts).filter { it.key == key },
        forget = { accounts.removeAccount(key) }
    )

    fun removeServer(server: Server) = remove(
        targets = (accounts.snapshots.value.accounts + accounts.snapshots.value.retiredDeviceAccounts)
            .filter { it.server.id == server.id && it.server.url == server.url },
        forget = { accounts.removeServer(server) }
    )

    private fun remove(targets: List<Account>, forget: suspend () -> Unit) {
        if (state.value.busy) return
        mutableState.value = AccountsState(busy = true)
        viewModelScope.launch {
            try {
                // Commit locally first. Navigation may then clear this model, but reachable remote
                // sessions must still be revoked. The HTTP client's bounded timeout applies offline.
                withContext(NonCancellable) {
                    forget()
                    // The chooser is usable as soon as the local transaction commits. Remote
                    // revocation may take time offline and must not freeze or later overwrite UI.
                    mutableState.value = AccountsState()
                    targets.filter { it.accessToken.isNotBlank() }.forEach { account ->
                        try {
                            service?.logout(account)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Offline remote revocation cannot undo local removal.
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutableState.value = AccountsState(error = SAVE_ERROR)
            }
        }
    }

    fun select(key: String) {
        if (state.value.busy) return
        mutableState.value = AccountsState(busy = true)
        viewModelScope.launch {
            try {
                accounts.select(key)
                mutableState.value = AccountsState(selected = true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutableState.value = AccountsState(error = SAVE_ERROR)
            }
        }
    }
}

data class HomeState(
    val account: Account,
    val busy: Boolean = false,
    val finished: Boolean = false,
    val error: String? = null,
    /** The last check of this sign-in got no answer from the server, which is what [error] then says. */
    val unverified: Boolean = false
)

class HomeViewModel(account: Account, private val service: JellyfinService, private val accounts: AccountStore) : ViewModel() {
    private val mutableState = MutableStateFlow(HomeState(account))
    val state = mutableState.asStateFlow()

    private var verifyJob: Job? = null

    init {
        verify()
    }

    fun verify() {
        if (state.value.busy) return
        verifyJob?.cancel()
        val account = state.value.account
        verifyJob = viewModelScope.launch {
            mutableState.update { it.copy(error = null, unverified = false) }
            when (val result = service.me(account)) {
                is ClientResult.Success -> {
                    val updated = account.copy(user = result.value)
                    mutableState.update { it.copy(account = updated) }
                }
                is ClientResult.Failure -> {
                    if (result.error.kind == ErrorKind.INVALID_CREDENTIALS) accounts.expire(account.key, account.accessToken)
                    mutableState.update {
                        it.copy(
                            error = if (result.error.kind == ErrorKind.INVALID_CREDENTIALS) {
                                "This saved sign-in has expired. Sign in again."
                            } else {
                                "Could not verify the server connection. Your saved sign-in is still available."
                            },
                            unverified = result.error.kind == ErrorKind.NETWORK
                        )
                    }
                }
            }
        }
    }

    /** HOME-09: whether the server answers at all; a refusal is an answer. Nothing on the page changes. */
    suspend fun serverAnswers(): Boolean = (service.me(state.value.account) as? ClientResult.Failure)?.error?.kind != ErrorKind.NETWORK

    fun signOut() {
        if (state.value.busy) return
        verifyJob?.cancel()
        mutableState.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                val account = state.value.account
                val retired = accounts.snapshots.value.retiredDeviceAccounts.filter { it.key == account.key }
                withContext(NonCancellable) {
                    // AUTH-10: the card stays as "Signed out · Sign in again"; only Remove forgets it.
                    SignOutFocus.key = account.key
                    accounts.signOutKeepingAccount(account.key)
                    // What this viewer was allowed to see is not kept past sign-out.
                    app.pictureshow.ui.CollageCache.forgetAccount(account.key)
                    LiveTvOfferCache.clear(account.key)
                    mutableState.update { it.copy(busy = false, finished = true) }
                    // Capture queued credentials before forgetting them, just as account removal does.
                    (listOf(account) + retired).filter { it.accessToken.isNotBlank() }.forEach { credential ->
                        try {
                            service.logout(credential)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Offline remote revocation cannot undo local sign-out.
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutableState.update { it.copy(busy = false, error = SAVE_ERROR) }
            }
        }
    }
}

/** AUTH-10: after Sign out, the account chooser starts on the card that was just signed out, once. */
internal object SignOutFocus {
    @Volatile var key: String? = null

    fun take(): String? = key.also { key = null }
}

/** What a saved card says under its name: a session the viewer ended or the server refused needs signing in again. */
internal fun accountCardStatus(account: app.pictureshow.core.Account): String? = when {
    account.signedOut -> "Signed out · Sign in again"
    account.expired || account.accessToken.isBlank() -> "Session ended · Sign in again"
    else -> null
}
