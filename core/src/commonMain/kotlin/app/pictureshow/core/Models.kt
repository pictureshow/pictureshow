package app.pictureshow.core

import kotlinx.serialization.Serializable

@Serializable
data class Server(val id: String, val name: String, val url: String, val version: String)

@Serializable
data class User(val id: String, val name: String)

@Serializable
data class Account(
    val server: Server,
    val user: User,
    val accessToken: String,
    val expired: Boolean = false,
    val deviceId: String? = null,
    /**
     * AUTH-10: the viewer chose Sign out and the card stays as "Signed out · Sign in again". Unlike a server-side expiry
     * (AUTH-12), which keeps downloads for the next sign-in, this ends the session's private local state (OFF-09).
     */
    val signedOut: Boolean = false,
    /** AUTH-10, on a retired account only: since when, in epoch milliseconds, the server has been asked to cancel its token. */
    val owedSince: Long? = null
) {
    val key: String get() = "${server.id}:${user.id}"

    /** A usable session: neither ended by the viewer nor refused by the server. */
    val signedIn: Boolean get() = !expired && !signedOut && accessToken.isNotBlank()

    // Not shown: for logs.
    override fun toString(): String = "Account(server=$server, user=$user, accessToken=[redacted], expired=$expired, signedOut=$signedOut)"
}

data class ClientIdentity(
    val deviceName: String,
    val deviceId: String,
    val version: String = "0.1.0",
    /** SET-32, for a client that keeps one identity while it runs: the name the viewer gave this device, asked for with each request. */
    val rename: (() -> String?)? = null
) {
    val name: String get() = rename?.invoke() ?: deviceName

    /** Legacy tokens remain bound to the install id; new tokens carry their own id with the account. */
    fun forAccount(account: Account): ClientIdentity = account.deviceId?.takeIf(String::isNotBlank)?.let { copy(deviceId = it) } ?: this
}

/** SET-32: the name travels in a quoted header value, so quotes and line breaks can't be part of it. */
fun cleanDeviceName(typed: String?): String? =
    typed?.filter { it != '"' && it != '\\' && !it.isISOControl() }?.trim()?.take(40)?.takeIf(String::isNotBlank)

enum class ErrorKind {
    INVALID_ADDRESS,
    NOT_JELLYFIN,
    UNSUPPORTED_VERSION,
    INVALID_CREDENTIALS,
    NETWORK,
    SERVER,
    EXPIRED,
    INVALID_RESPONSE,
    LOCAL_STORAGE,

    /** AUTH-29: only an address without encryption answered; [ClientError.address] is what the viewer is asked about. */
    UNENCRYPTED
}

data class ClientError(val kind: ErrorKind, val message: String, val status: Int? = null, val address: String? = null)

sealed interface ClientResult<out T> {
    data class Success<T>(val value: T) : ClientResult<T>

    data class Failure(val error: ClientError) : ClientResult<Nothing>
}

/** Short-lived server credential; never include its secret in diagnostics. */
class PendingQuickConnect(val code: String, val secret: String, val deviceId: String? = null) {
    override fun toString() = "PendingQuickConnect(<redacted>)"
}

sealed interface QuickConnectState {
    data class Code(val code: String) : QuickConnectState

    data class Authorized(val account: Account) : QuickConnectState

    data class Failed(val error: ClientError) : QuickConnectState

    data object Disabled : QuickConnectState
}
