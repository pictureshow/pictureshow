package app.pictureshow.core

import io.ktor.client.HttpClient
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

interface JellyfinService {
    suspend fun probe(address: String): ClientResult<Server>

    suspend fun publicUsers(server: Server): ClientResult<List<User>>

    suspend fun authenticate(server: Server, username: String, password: String): ClientResult<Account>

    suspend fun quickConnectEnabled(server: Server): ClientResult<Boolean>

    fun quickConnect(server: Server): Flow<QuickConnectState>

    fun quickConnect(server: Server, pending: PendingQuickConnect?, onPending: (PendingQuickConnect?) -> Unit): Flow<QuickConnectState> =
        quickConnect(server)

    suspend fun authorizeQuickConnect(account: Account, code: String): QuickConnectApprovalResult = QuickConnectApprovalResult.FAILED

    suspend fun me(account: Account): ClientResult<User>

    /** Whether this person runs the server. Null: it can't be told. */
    suspend fun ownsServer(account: Account): Boolean? = null

    /** Optional same-user credential rotation; unsupported services retain the original account. */
    suspend fun separateDevice(account: Account): ClientResult<Account> = ClientResult.Success(account)

    suspend fun logout(account: Account): ClientResult<Unit>
}

/** AUTH-01: an empty address, or one that can't be an address, gets an example rather than a rule. */
val ADDRESS_HELP: String get() = tr("Type your server's address, like jellyfin.example.com")

/** AUTH-01: nothing answered at the address that was typed. */
val ADDRESS_UNREACHED: String
    get() = tr("Couldn't reach a server at that address. Check the address, and that the server is on.")

class JellyfinClient(
    private val client: HttpClient,
    private val identity: ClientIdentity,
    private val probeConnectionHint: suspend (String, Throwable) -> String? = { _, _ -> null }
) : JellyfinService,
    CatalogService by CatalogClient(client, identity),
    SearchService by SearchClient(client, identity),
    app.pictureshow.core.music.MusicService by app.pictureshow.core.music.MusicClient(client, identity),
    UserConfigurationService by UserConfigurationClient(client, identity) {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun probe(address: String): ClientResult<Server> {
        val candidates = try {
            AddressCandidates.build(address)
        } catch (_: IllegalArgumentException) {
            return failure(ErrorKind.INVALID_ADDRESS, ADDRESS_HELP)
        }
        // A fully specified endpoint can be slow; only automatic port discovery needs short probes.
        val probeTimeout = if (candidates.size == 1) ApiTimeouts.REQUEST_MILLIS else ApiTimeouts.PROBE_MILLIS
        val unreached = ClientError(ErrorKind.NETWORK, ADDRESS_UNREACHED)
        var error = unreached
        var hint: String? = null
        for (url in candidates) {
            var moved: String? = null
            var result = publicInfo(url, probeTimeout, { failure -> hint = hint ?: probeConnectionHint(url, failure) }) { moved = it }
            moved?.let { result = publicInfo(it, probeTimeout) }
            when (result) {
                is ClientResult.Success -> return if (AddressCandidates.asksFirst(address, result.value.url)) {
                    ClientResult.Failure(unencrypted(result.value.url))
                } else {
                    result
                }
                is ClientResult.Failure -> {
                    val candidateError = if (result.error.kind == ErrorKind.INVALID_CREDENTIALS) {
                        ClientError(
                            ErrorKind.SERVER,
                            tr("This address blocks public server information. Check the server or reverse proxy settings.")
                        )
                    } else {
                        // Before sign-in the likely fault is the address just typed, not the connection.
                        result.error.takeUnless { it.kind == ErrorKind.NETWORK } ?: unreached
                    }
                    if (probeErrorPriority(candidateError.kind) >= probeErrorPriority(error.kind)) error = candidateError
                }
            }
        }
        return ClientResult.Failure(hint?.takeIf { error.kind == ErrorKind.NETWORK }?.let { error.copy(message = it) } ?: error)
    }

    /** Reads who answers at [url]. [onMoved] hears of its own https address, when that is all it says. */
    private suspend fun publicInfo(
        url: String,
        timeoutMillis: Long,
        onNetworkFailure: suspend (Throwable) -> Unit = {},
        onMoved: (String) -> Unit = {}
    ): ClientResult<Server> = request(
        url,
        PUBLIC_INFO,
        timeoutMillis = timeoutMillis,
        onNetworkFailure = onNetworkFailure,
        onRedirect = { location -> AddressCandidates.movedToHttps(url, PUBLIC_INFO, location)?.let(onMoved) }
    ) { text ->
        val info = json.parseToJsonElement(text).jsonObject
        if (info.string("ProductName") != "Jellyfin Server") {
            throw ProtocolFailure(ErrorKind.NOT_JELLYFIN, tr("This address is not a Jellyfin server."))
        }
        val version = info.string("Version")
        if (!supportedVersion(version)) {
            throw ProtocolFailure(
                ErrorKind.UNSUPPORTED_VERSION,
                tr("Jellyfin 10.10.0 or newer is required (server reports {version}).", "version" to version)
            )
        }
        Server(info.string("Id"), info.string("ServerName"), url, version)
    }

    override suspend fun publicUsers(server: Server): ClientResult<List<User>> = request(server.url, "Users/Public") { text ->
        (json.parseToJsonElement(text) as JsonArray).map { user(it.jsonObject) }
    }

    override suspend fun authenticate(server: Server, username: String, password: String): ClientResult<Account> = request(
        server.url,
        "Users/AuthenticateByName",
        HttpMethod.Post,
        buildJsonObject {
            put("Username", username)
            put("Pw", password)
        }
    ) { account(server, it) }

    override suspend fun quickConnectEnabled(server: Server): ClientResult<Boolean> =
        request(server.url, "QuickConnect/Enabled") { json.parseToJsonElement(it).jsonPrimitive.boolean }

    override fun quickConnect(server: Server): Flow<QuickConnectState> = quickConnect(server, null) {}

    override fun quickConnect(
        server: Server,
        pending: PendingQuickConnect?,
        onPending: (PendingQuickConnect?) -> Unit
    ): Flow<QuickConnectState> = flow {
        // A restored attempt is bound to its initiating device, even before its user is known.
        if (!pending?.deviceId.isNullOrBlank() && pending?.deviceId != identity.deviceId) {
            JellyfinClient(
                client,
                identity.copy(deviceId = requireNotNull(pending?.deviceId))
            ).quickConnect(server, pending, onPending).collect {
                emit(it)
            }
            return@flow
        }
        when (val enabled = quickConnectEnabled(server)) {
            is ClientResult.Failure -> {
                emit(QuickConnectState.Failed(enabled.error))
                return@flow
            }
            is ClientResult.Success -> if (!enabled.value) {
                onPending(null)
                emit(QuickConnectState.Disabled)
                return@flow
            }
        }
        var attempt = pending
        var resumeImmediately = pending != null
        while (true) {
            if (attempt == null) {
                val initiation = request(server.url, "QuickConnect/Initiate", HttpMethod.Post) {
                    val body = json.parseToJsonElement(it).jsonObject
                    val code = body.string("Code")
                    require(code.length == 6 && code.all(Char::isDigit))
                    code to body.string("Secret")
                }
                if (initiation is ClientResult.Failure) {
                    emit(QuickConnectState.Failed(initiation.error))
                    return@flow
                }
                val (code, secret) = (initiation as ClientResult.Success).value
                attempt = PendingQuickConnect(code, secret, identity.deviceId)
                onPending(attempt)
            }
            val secret = attempt.secret
            emit(QuickConnectState.Code(attempt.code))
            while (true) {
                if (!resumeImmediately) delay(5_000)
                resumeImmediately = false
                val connected = request(server.url, "QuickConnect/Connect", secret = secret, expiryStatus = true) {
                    json.parseToJsonElement(it).jsonObject.getValue("Authenticated").jsonPrimitive.boolean
                }
                if (connected is ClientResult.Failure) {
                    if (connected.error.kind == ErrorKind.EXPIRED) {
                        attempt = null
                        onPending(null)
                        break
                    }
                    emit(QuickConnectState.Failed(connected.error))
                    return@flow
                }
                if ((connected as ClientResult.Success).value) {
                    val exchanged = request(
                        server.url,
                        "Users/AuthenticateWithQuickConnect",
                        HttpMethod.Post,
                        buildJsonObject { put("Secret", secret) },
                        expiryStatus = true
                    ) { account(server, it) }
                    // Approval and exchange can straddle expiry or revocation. Renew the attempt
                    // just as when polling rejects its secret; other failures still stop for retry.
                    if (exchanged is ClientResult.Failure && exchanged.error.kind == ErrorKind.EXPIRED) {
                        attempt = null
                        onPending(null)
                        break
                    }
                    if (exchanged is ClientResult.Success) onPending(null)
                    emit(
                        when (exchanged) {
                            is ClientResult.Success -> QuickConnectState.Authorized(exchanged.value)
                            is ClientResult.Failure -> QuickConnectState.Failed(exchanged.error)
                        }
                    )
                    return@flow
                }
            }
        }
    }

    override suspend fun authorizeQuickConnect(account: Account, code: String): QuickConnectApprovalResult =
        QuickConnectApprovalClient(client, identity).authorize(account, code)

    override suspend fun me(account: Account): ClientResult<User> =
        request(account.server.url, "Users/Me", token = account.accessToken, requestIdentity = identity.forAccount(account)) {
            user(json.parseToJsonElement(it).jsonObject)
        }

    override suspend fun ownsServer(account: Account): Boolean? = (
        request(account.server.url, "Users/Me", token = account.accessToken, requestIdentity = identity.forAccount(account)) {
            json.parseToJsonElement(it).jsonObject.getValue("Policy").jsonObject.getValue("IsAdministrator").jsonPrimitive.boolean
        } as? ClientResult.Success
        )?.value

    override suspend fun logout(account: Account): ClientResult<Unit> = request(
        account.server.url,
        "Sessions/Logout",
        HttpMethod.Post,
        token = account.accessToken,
        requestIdentity = identity.forAccount(account)
    ) {
    }

    /**
     * Existing authorization approves a fresh identity for the same user; no password is retained or requested. The short limits
     * keep a start from waiting for it; whoever has the time to wait gives longer ones.
     */
    suspend fun renewDevice(account: Account, newDeviceId: String, stepMs: Long = 1_000, exchangeMs: Long = 2_000): ClientResult<Account> {
        val fresh = JellyfinClient(client, identity.copy(deviceId = newDeviceId))
        val enabled = fresh.request(account.server.url, "QuickConnect/Enabled", timeoutMillis = stepMs) {
            json.parseToJsonElement(it).jsonPrimitive.boolean
        }
        if (enabled is ClientResult.Failure) return enabled
        if (!(enabled as ClientResult.Success).value) return failure(ErrorKind.SERVER, tr("The server could not complete the request."))
        val initiated = fresh.request(account.server.url, "QuickConnect/Initiate", HttpMethod.Post, timeoutMillis = stepMs) {
            val value = json.parseToJsonElement(it).jsonObject
            val code = value.string("Code")
            require(code.length == 6 && code.all(Char::isDigit))
            code to value.string("Secret")
        }
        if (initiated is ClientResult.Failure) return initiated
        val (code, secret) = (initiated as ClientResult.Success).value
        val approved = request(
            account.server.url,
            "QuickConnect/Authorize?code=$code",
            HttpMethod.Post,
            token = account.accessToken,
            requestIdentity = identity.forAccount(account),
            timeoutMillis = stepMs
        ) { require(json.parseToJsonElement(it).jsonPrimitive.boolean) }
        if (approved is ClientResult.Failure && approved.error.kind == ErrorKind.INVALID_CREDENTIALS) {
            // Quick Connect can be disabled between Enabled and Authorize. Only expire the saved
            // credential when a normal authenticated endpoint also refuses it.
            val checked = withTimeoutOrNull(stepMs) { me(account) }
            return if (checked is ClientResult.Failure && checked.error.kind == ErrorKind.INVALID_CREDENTIALS) {
                approved
            } else {
                failure(ErrorKind.SERVER, tr("The server could not complete the request."))
            }
        }
        if (approved is ClientResult.Failure && approved.error.kind != ErrorKind.NETWORK) return approved
        // Exchange is cached by the server. A lost reply can safely be retried with the same
        // secret and identity, within one bounded window rather than minting another device.
        val exchanged = withTimeoutOrNull(exchangeMs) {
            suspend fun exchange() = fresh.request(
                account.server.url,
                "Users/AuthenticateWithQuickConnect",
                HttpMethod.Post,
                buildJsonObject { put("Secret", secret) },
                timeoutMillis = exchangeMs
            ) { fresh.account(account.server, it) }
            val first = exchange()
            if (first is ClientResult.Failure && first.error.kind == ErrorKind.NETWORK) exchange() else first
        } ?: failure(ErrorKind.NETWORK, tr("The server took too long to respond. Check your connection and try again."))
        return if (exchanged is ClientResult.Success && exchanged.value.user.id != account.user.id) {
            withTimeoutOrNull(exchangeMs) { fresh.logout(exchanged.value) }
            failure(ErrorKind.INVALID_RESPONSE, tr("The server returned an unexpected response."))
        } else {
            exchanged
        }
    }

    private fun account(server: Server, text: String): Account {
        val body = json.parseToJsonElement(text).jsonObject
        require(body.string("ServerId") == server.id)
        return Account(server, user(body.getValue("User").jsonObject), body.string("AccessToken"), deviceId = identity.deviceId)
    }

    private fun user(body: JsonObject): User = User(body.string("Id"), body.string("Name"))

    private suspend fun <T> request(
        baseUrl: String,
        path: String,
        method: HttpMethod = HttpMethod.Get,
        body: JsonObject? = null,
        token: String? = null,
        requestIdentity: ClientIdentity = identity,
        secret: String? = null,
        expiryStatus: Boolean = false,
        timeoutMillis: Long = ApiTimeouts.REQUEST_MILLIS,
        onNetworkFailure: suspend (Throwable) -> Unit = {},
        onRedirect: (String) -> Unit = {},
        decode: (String) -> T
    ): ClientResult<T> = try {
        withTimeoutOrNull(timeoutMillis) {
            val response = client.request("${baseUrl.trimEnd('/')}/$path") {
                this.method = method
                headers.append(HttpHeaders.Authorization, AuthorizationHeader.build(requestIdentity, token))
                if (secret != null) url.parameters.append("secret", secret)
                if (body != null) {
                    contentType(ContentType.Application.Json)
                    setBody(body.toString())
                }
            }
            if (response.status.value in REDIRECTS) response.headers[HttpHeaders.Location]?.let(onRedirect)
            when (response.status.value) {
                in 200..299 -> ClientResult.Success(decode(response.bodyAsText()))
                401, 404 -> if (expiryStatus) {
                    // Not shown: a new code takes its place.
                    failure(ErrorKind.EXPIRED, "The Quick Connect code expired.")
                } else if (response.status.value == 401) {
                    failure(
                        ErrorKind.INVALID_CREDENTIALS,
                        if (path == "Users/AuthenticateByName") {
                            tr("That username and password didn't work. Check them and try again.")
                        } else {
                            tr("This sign-in has expired. Sign in again.")
                        }
                    )
                } else {
                    statusFailure(response.status.value)
                }
                403 -> ClientResult.Failure(accessRefusal(signIn = path == "Users/AuthenticateByName"))
                else -> statusFailure(response.status.value)
            }
        } ?: failure(ErrorKind.NETWORK, tr("The server took too long to respond. Check your connection and try again."))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: ProtocolFailure) {
        failure(error.kind, error.message.orEmpty())
    } catch (_: SerializationException) {
        failure(ErrorKind.INVALID_RESPONSE, tr("The server returned an unreadable response."))
    } catch (_: IllegalArgumentException) {
        failure(ErrorKind.INVALID_RESPONSE, tr("The server returned an incomplete response."))
    } catch (_: NoSuchElementException) {
        failure(ErrorKind.INVALID_RESPONSE, tr("The server returned an incomplete response."))
    } catch (_: ClassCastException) {
        failure(ErrorKind.INVALID_RESPONSE, tr("The server returned an unexpected response."))
    } catch (error: Exception) {
        onNetworkFailure(error)
        failure(ErrorKind.NETWORK, tr("Could not reach the server. Check your connection and try again."))
    }

    private fun statusFailure(status: Int): ClientResult.Failure = ClientResult.Failure(
        ClientError(ErrorKind.SERVER, tr("The server could not complete the request ({status}).", "status" to status), status)
    )

    private class ProtocolFailure(val kind: ErrorKind, message: String) : Exception(message)
}

private fun JsonObject.string(key: String): String = getValue(key).jsonPrimitive.content.also {
    require(it.isNotBlank() && it != "null")
}

private fun failure(kind: ErrorKind, message: String): ClientResult.Failure = ClientResult.Failure(ClientError(kind, message))

private fun supportedVersion(version: String): Boolean {
    val numbers = version.substringBefore('-').substringBefore('+').split('.').map { it.toIntOrNull() ?: return false }
    if (numbers.size < 3) return false
    val minimum = listOf(10, 10, 0)
    numbers.take(3).zip(minimum).forEach { (actual, required) ->
        if (actual != required) return actual > required
    }
    return !version.contains('-')
}

private const val PUBLIC_INFO = "System/Info/Public"
private val REDIRECTS = setOf(301, 302, 303, 307, 308)

/** AUTH-29: the sentence under "Connect without encryption?". A page that can't ask shows it and goes no further. */
fun unencrypted(url: String): ClientError = ClientError(
    ErrorKind.UNENCRYPTED,
    tr("{address} doesn't offer a secure connection. Others on this network could get into your account.", "address" to serverHost(url)),
    address = url
)

private fun probeErrorPriority(kind: ErrorKind): Int = when (kind) {
    ErrorKind.UNSUPPORTED_VERSION -> 4
    ErrorKind.NOT_JELLYFIN -> 3
    ErrorKind.INVALID_RESPONSE -> 2
    ErrorKind.SERVER -> 1
    else -> 0
}

/**
 * Jellyfin answers 403 with the same "Error processing request." body for a disabled account, for one outside its
 * access schedule (parental viewing hours), and for an item or feature the account isn't allowed (OBSERVED on demo
 * Jellyfin 12, 2026-11-16). The body can't tell them apart, so the copy names the likely causes without guessing one,
 * and never says the password was wrong (AUTH-17, vector `access-refusal`).
 */
fun accessRefusal(signIn: Boolean): ClientError = ClientError(
    ErrorKind.SERVER,
    if (signIn) {
        tr(
            "The server turned this account away. It may be outside its allowed viewing hours, or turned off. " +
                "Ask your server administrator."
        )
    } else {
        tr(
            "The server didn't allow this for your account. If it has viewing hours, this may be outside them. " +
                "Ask your server administrator."
        )
    },
    403
)
