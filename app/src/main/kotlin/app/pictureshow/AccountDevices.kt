/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.Account
import app.pictureshow.core.AccountSnapshot
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.JellyfinService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Retired credentials whose device no signed-in viewer uses any more, so cancelling them signs nobody out. */
private fun AccountSnapshot.owedCancellations(): List<Account> = retiredDeviceAccounts.filter { old ->
    accounts.none {
        it.accessToken.isNotBlank() &&
            !it.expired &&
            it.server.id == old.server.id &&
            (it.deviceId == old.deviceId || (it.deviceId.isNullOrBlank() && old.deviceId.isNullOrBlank()))
    }
}

/** Asks the server to cancel each credential, and forgets the ones it has: a refused one is dead already. */
internal suspend fun cancelCredentials(accounts: AccountStore, service: JellyfinService, credentials: List<Account>) {
    for (old in credentials) {
        if (old.accessToken.isBlank()) continue
        try {
            val result = service.logout(old)
            if (result is ClientResult.Success ||
                result is ClientResult.Failure &&
                result.error.kind == ErrorKind.INVALID_CREDENTIALS
            ) {
                accounts.completeDeviceRetirement(old)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // It stays owed: watchOwedCancellations and the next start ask again.
        }
    }
}

/** Retired credentials survive a crash, but never revoke a device still used by a saved viewer. */
internal suspend fun retireDeviceCredentials(accounts: AccountStore, service: JellyfinService, withinMs: Long = 2_000) =
    withContext(NonCancellable) {
        withTimeoutOrNull(withinMs) { cancelCredentials(accounts, service, accounts.snapshots.value.owedCancellations()) }
    }

/**
 * AUTH-10: a sign-out the server didn't hear about is asked for again while the app runs, as a download's sign-in is
 * (CTRL-11): a server coming back tells nobody.
 */
internal suspend fun watchOwedCancellations(accounts: AccountStore, service: () -> JellyfinService) {
    accounts.snapshots.map { it.owedCancellations() }.distinctUntilChanged().collectLatest { owed ->
        var wait = 60_000L
        while (owed.isNotEmpty()) {
            delay(wait)
            retireDeviceCredentials(accounts, service(), withinMs = 30_000)
            wait = (wait * 2).coerceAtMost(600_000)
        }
    }
}

internal suspend fun rememberSignedIn(
    accounts: AccountStore,
    service: JellyfinService,
    account: Account,
    headers: app.pictureshow.core.SignInHeaders? = null,
    onSaved: () -> Unit = {}
) = withContext(NonCancellable) {
    // A password or Quick Connect sign-in opens a viewer with a PIN before the account becomes current.
    org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<app.pictureshow.core.ProfileLockStore>()?.provenByPassword(account.key)
    accounts.remember(account, headers)
    onSaved()
    retireDeviceCredentials(accounts, service)
}

/** Make progress per viewer; a slow, offline or revoked account cannot undo a completed rotation. */
internal suspend fun separateLegacyDevices(
    accounts: AccountStore,
    service: JellyfinService,
    clock: () -> Long = System::currentTimeMillis
) {
    val started = clock()
    val snapshot = accounts.snapshots.value
    val legacy = snapshot.accounts.filter { it.deviceId.isNullOrBlank() && !it.expired && it.accessToken.isNotBlank() }
        .sortedBy { if (it.key == snapshot.currentKey) 0 else 1 }
    val deferred = mutableSetOf<String>()
    try {
        for (old in legacy) {
            if (clock() - started >= 3_000) break
            if (old.server.id in deferred || (snapshot.deviceUpgradeRetryAfter[old.server.id] ?: 0) > clock()) continue
            // The bounded protocol and local commit finish together. Once Authorize mints a token,
            // cancellation must not discard it between exchange and persistence/cleanup.
            withContext(NonCancellable) {
                var replacement: Account? = null
                var committed = false
                try {
                    when (val result = service.separateDevice(old)) {
                        is ClientResult.Success -> {
                            val value = result.value
                            if (!value.deviceId.isNullOrBlank() && value.key == old.key && value.accessToken != old.accessToken) {
                                replacement = value
                                committed = accounts.replaceCredentials(listOf(old), listOf(value))
                            } else if (value != old) {
                                deferred += old.server.id
                            }
                            // The interface's default no-op service does not support rotation.
                        }
                        is ClientResult.Failure -> {
                            if (result.error.kind == ErrorKind.INVALID_CREDENTIALS) {
                                accounts.expire(old.key, old.accessToken)
                            } else {
                                deferred += old.server.id
                            }
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    deferred += old.server.id
                } finally {
                    if (!committed) {
                        replacement?.let { fresh ->
                            withTimeoutOrNull(2_000) { runCatching { service.logout(fresh) } }
                        }
                    }
                }
            }
        }
        for (serverId in deferred) {
            runCatching { accounts.deferDeviceUpgrade(serverId, clock() + 30 * 60 * 1_000L) }
        }
    } finally {
        retireDeviceCredentials(accounts, service)
    }
}
