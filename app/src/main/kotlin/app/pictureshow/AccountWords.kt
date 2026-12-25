/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.Account
import app.pictureshow.core.AccountSnapshot
import app.pictureshow.core.Server
import app.pictureshow.core.serverDisplayName
import app.pictureshow.core.tr
import app.pictureshow.core.trn

// SHELL-01: a server is called by its name, and an address is not a name, so each sentence has a form without one.

internal fun signInAnotherLabel(snapshot: AccountSnapshot, server: Server) =
    snapshot.serverDisplayName(server)?.let { tr("Sign in another user on {server}", "server" to it) } ?: tr("Sign in another user")

internal fun removeAccountLabel(snapshot: AccountSnapshot, account: Account) =
    snapshot.serverDisplayName(account.server)?.let { tr("Remove {user} on {server}", "user" to account.user.name, "server" to it) }
        ?: tr("Remove {user}", "user" to account.user.name)

internal fun removeServerLabel(snapshot: AccountSnapshot, server: Server) =
    snapshot.serverDisplayName(server)?.let { tr("Remove server {server}", "server" to it) } ?: tr("Remove this server")

/** What a removal takes with it, and what stays. */
internal class Removal(val question: String, val confirm: String, val takes: String, val stays: String, val downloads: String) {
    val spoken get() = "$question $takes $stays $downloads"
}

internal fun accountRemoval(snapshot: AccountSnapshot, account: Account) = Removal(
    tr("Remove remembered account?"),
    tr("Remove account"),
    snapshot.serverDisplayName(account.server)
        ?.let { tr("This removes {user} on {server} from this device.", "user" to account.user.name, "server" to it) }
        ?: tr("This removes {user} from this device.", "user" to account.user.name),
    tr("Other accounts stay signed in. You can add it again later."),
    tr("Downloads saved for it on this device are deleted.")
)

internal fun serverRemoval(snapshot: AccountSnapshot, server: Server): Removal {
    val name = snapshot.serverDisplayName(server)
    val count = snapshot.accounts.count { it.server.id == server.id && it.server.url == server.url }
    val takes = when {
        name != null && count > 0 -> trn(
            count,
            "This removes {server} and {n} remembered account from this device.",
            "This removes {server} and {n} remembered accounts from this device.",
            "server" to name
        )

        name != null -> tr("This removes {server} from this device.", "server" to name)

        count > 0 -> trn(
            count,
            "This removes this server and {n} remembered account from this device.",
            "This removes this server and {n} remembered accounts from this device."
        )

        else -> tr("This removes this server from this device.")
    }
    return Removal(
        tr("Remove server?"),
        tr("Remove server"),
        takes,
        tr("Other accounts stay signed in. You can add it again later."),
        tr("Downloads saved for it on this device are deleted.")
    )
}

internal fun accountCardStatus(account: Account): String? = when {
    account.signedOut -> tr("Signed out · Sign in again")
    account.expired || account.accessToken.isBlank() -> tr("Session ended · Sign in again")
    else -> null
}
