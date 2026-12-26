/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.join

import app.pictureshow.core.Account
import app.pictureshow.core.ClientResult
import app.pictureshow.core.JellyfinService
import app.pictureshow.core.PendingQuickConnect
import app.pictureshow.core.QuickConnectApprovalResult
import app.pictureshow.core.QuickConnectState
import app.pictureshow.core.Server
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.net.URISyntaxException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** How a new device ended up (JOIN-06). */
sealed interface JoinArrival {
    class SignedIn(val account: Account, val headers: List<JoinServer.Header>) : JoinArrival

    /** Address and name came over; the password is asked for, after "Is this your server?". */
    class Password(val server: Server, val user: String, val headers: List<JoinServer.Header>) : JoinArrival

    /** This device can't reach the server the other one uses, or gets no request from it. */
    data object NotReached : JoinArrival

    /** The other device's own sign-in couldn't approve it. */
    data object Refused : JoinArrival

    /** Approved, but not this device's request, or somebody else came out of it: look at the devices on the server. */
    data object SomethingElse : JoinArrival
}

/** This device has what it came for. */
internal val JoinArrival.isIn get() = this is JoinArrival.SignedIn || this is JoinArrival.Password

/**
 * The joiner, once proven: takes the address, asks the server for its own key and has the helper approve that. The helper's key never
 * travels. [using] runs a piece of work with a service that sends the given headers to their https origins and carries this
 * device's new id.
 */
suspend fun JoinSession.signIn(
    name: String,
    using: suspend (List<JoinServer.Header>, suspend (JellyfinService) -> JoinArrival) -> JoinArrival
): JoinArrival = try {
    val offer = receiveServer(name)
    val headers = offer.headers.orEmpty()
    using(headers) { service ->
        val server = service.reach(offer)
        val arrival = when {
            server == null -> JoinArrival.NotReached
            offer.password -> JoinArrival.Password(server, offer.user, headers)
            else -> request(service, server, offer, headers)
        }
        // "Not now" ended the connection already.
        if (arrival != JoinArrival.Refused) tell(arrival.isIn, (arrival as? JoinArrival.SignedIn)?.account?.deviceId)
        arrival
    }
} finally {
    close()
}

/** The other side may have hung up already; what this device got stays. */
private suspend fun JoinSession.tell(signedIn: Boolean, device: String?) = try {
    finish(signedIn, device)
} catch (_: JoinSession.SessionException) {
    // It says there by itself that no answer came.
}

/** The first address that answers as the server the helper means. */
private suspend fun JellyfinService.reach(offer: JoinServer): Server? = offer.urls.firstNotNullOfOrNull { url ->
    (probe(url) as? ClientResult.Success)?.value?.takeIf {
        it.id == offer.id && (it.url.startsWith("https://", ignoreCase = true) || !url.startsWith("https://", ignoreCase = true))
    }
}

private suspend fun JoinSession.request(
    service: JellyfinService,
    server: Server,
    offer: JoinServer,
    headers: List<JoinServer.Header>
): JoinArrival {
    var pending: PendingQuickConnect? = null
    val asked = service.quickConnect(server, null) { pending = it }.first()
    if (asked !is QuickConnectState.Code) return JoinArrival.NotReached
    val approved = try {
        approve(asked.code)
    } catch (e: JoinSession.SessionException) {
        // It may have been approved before the line broke.
        if (e.failure == JoinSession.Failure.GONE) null else throw e
    }
    if (approved == false) return JoinArrival.Refused
    // Only our own secret says whether it was our request that got approved, not somebody else's under the same digits.
    val account = withTimeoutOrNull(20_000) { service.ownKey(server, pending, asked.code) }
        ?: if (approved == true) return JoinArrival.SomethingElse else throw JoinSession.SessionException(JoinSession.Failure.GONE)
    if (account.user.id == offer.userId) return JoinArrival.SignedIn(account, headers)
    service.logout(account)
    return JoinArrival.SomethingElse
}

/** The key for this device's own request, or null when the server has forgotten it. A server that doesn't answer is asked again. */
private suspend fun JellyfinService.ownKey(server: Server, pending: PendingQuickConnect?, code: String): Account? {
    while (true) {
        when (val state = quickConnect(server, pending) {}.first { it !is QuickConnectState.Code || it.code != code }) {
            is QuickConnectState.Authorized -> return state.account
            is QuickConnectState.Failed -> delay(1_000)
            else -> return null
        }
    }
}

/**
 * The helper, once proven and once its person agreed: hands over the address and approves the new device's request. The helper's own
 * key never travels. The code is enough, for the server's owner too; who wants more has a PIN, which is asked before there is a code.
 */
suspend fun JoinSession.handOver(
    account: Account,
    service: JellyfinService,
    headers: List<JoinServer.Header> = emptyList()
): JoinSession.Outcome {
    val server = account.server
    val codes = (service.quickConnectEnabled(server) as? ClientResult.Success)?.value == true
    return handOver(
        JoinServer(
            urls = listOf(server.url),
            id = server.id,
            name = server.name,
            user = account.user.name,
            userId = account.user.id,
            home = onlyAtHome(server.url),
            password = !codes,
            headers = headers.ifEmpty { null }
        )
    ) { code ->
        when (service.authorizeQuickConnect(account, code)) {
            QuickConnectApprovalResult.APPROVED -> true
            QuickConnectApprovalResult.OFFLINE, QuickConnectApprovalResult.FAILED -> null
            else -> false
        }
    }
}

/** Whether an address only works at home: a private one, or a name that leads to one from here. */
internal suspend fun onlyAtHome(url: String): Boolean = withContext(Dispatchers.IO) {
    try {
        InetAddress.getAllByName(URI(url).host ?: return@withContext false).all { JoinConnection.atHome(it, allowLoopback = true) }
    } catch (_: IOException) {
        false
    } catch (_: URISyntaxException) {
        false
    }
}
