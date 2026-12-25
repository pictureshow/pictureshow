/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.Context
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.CustomHeader
import app.pictureshow.core.JellyfinService
import app.pictureshow.core.SignInHeaders
import app.pictureshow.core.customHeadersForRequest
import app.pictureshow.core.join.JoinArrival
import app.pictureshow.core.join.JoinServer
import app.pictureshow.core.join.JoinSession
import app.pictureshow.core.join.signIn
import app.pictureshow.core.secureServerHeaderOrigin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** This device takes the address over a proven line and gets a key of its own (JOIN-06). */
internal suspend fun JoinSession.signInHere(context: Context, service: JellyfinService): JoinArrival =
    signIn(deviceDisplayName(context)) { headers, work ->
        val byOrigin = headers.byOrigin()
        if (byOrigin.isEmpty()) {
            work(service)
        } else {
            (service as PersistentIdentityService).withHeaders(
                ServerHeadersLookup { url -> customHeadersForRequest(url, byOrigin) },
                work
            )
        }
    }

/** Keeps the account that came over, with the custom headers for its address. */
internal suspend fun JoinArrival.SignedIn.keep(accounts: AccountStore, service: JellyfinService, onSaved: () -> Unit) =
    rememberSignedIn(accounts, service, account, headers.forServer(account.server.url), onSaved)

/** Where the password is asked for. */
internal fun JoinArrival.Password.connected(store: ServerHeadersStore): ConnectedServer =
    ConnectedServer(server, headers.forServer(server.url)?.let(store::sealSignInHeaders))

private fun List<JoinServer.Header>.byOrigin(): Map<String, List<CustomHeader>> =
    groupBy({ it.origin }, { CustomHeader(it.name, it.value) })

/** What the other device handed over for this server's address, ready to be saved with the account. */
private fun List<JoinServer.Header>.forServer(url: String): SignInHeaders? {
    val headers = customHeadersForRequest(url, byOrigin()).ifEmpty { return null }
    return secureServerHeaderOrigin(url)?.let { SignInHeaders(it, headers) }
}

/** The custom headers of [account]'s server, ready for a device that is let in. */
internal suspend fun ServerHeadersLookup.toHandOver(account: Account): List<JoinServer.Header> = withContext(Dispatchers.IO) {
    val origin = secureServerHeaderOrigin(account.server.url) ?: return@withContext emptyList()
    try {
        headersFor(account.server.url).map { JoinServer.Header(origin, it.name, it.value) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // They can't be read right now; the new device then asks for them itself.
        emptyList()
    }
}
