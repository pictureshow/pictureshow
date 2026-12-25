/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** How long a sign-out the server never answered is asked for again. */
const val OWED_AT_MOST = 30 * 24 * 60 * 60 * 1_000L
private const val CLOCK_IS_SET = 1_750_000_000_000L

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
suspend fun cancelCredentials(
    accounts: AccountStore,
    service: JellyfinService,
    credentials: List<Account>,
    asking: (Account) -> Unit = {}
) {
    for (old in credentials) {
        if (old.accessToken.isBlank()) continue
        asking(old)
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
suspend fun retireDeviceCredentials(
    accounts: AccountStore,
    service: JellyfinService,
    withinMs: Long = 2_000,
    asking: (Account) -> Unit = {}
) = withContext(NonCancellable) {
    withTimeoutOrNull(withinMs) { cancelCredentials(accounts, service, accounts.snapshots.value.owedCancellations(), asking) }
}

/** Without storage left the date can't be written down: the sign-out stays owed, and the next round notes it. */
private suspend fun AccountStore.noteAge(asked: List<Account>, now: Long, longest: Long) {
    try {
        ageRetirements(asked, now, longest)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // The app goes on without it.
    }
}

/**
 * AUTH-10: a sign-out the server didn't hear about is asked for again while the app runs, as a download's sign-in is
 * (CTRL-11): a server coming back tells nobody. One that hasn't answered for 30 days isn't asked any more, and the token goes. A device
 * that was off for so long asks once more first.
 */
suspend fun watchOwedCancellations(accounts: AccountStore, clock: () -> Long = System::currentTimeMillis, service: () -> JellyfinService) {
    accounts.snapshots.map { it.owedCancellations() }.distinctUntilChanged().collectLatest { owed ->
        var wait = 60_000L
        while (owed.isNotEmpty()) {
            // A television without a battery starts in 1970 until the network tells it the time.
            fun today() = clock().takeIf { it > CLOCK_IS_SET }
            today()?.let { accounts.noteAge(owed, it, Long.MAX_VALUE) }
            delay(wait)
            val asked = mutableListOf<Account>()
            retireDeviceCredentials(accounts, service(), withinMs = 30_000, asking = asked::add)
            today()?.let { accounts.noteAge(asked, it, OWED_AT_MOST) }
            wait = (wait * 2).coerceAtMost(600_000)
        }
    }
}
