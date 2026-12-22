/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.Account
import app.pictureshow.core.ClientResult
import app.pictureshow.core.UserConfiguration
import app.pictureshow.core.UserConfigurationService
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * A person's settings on the server are saved as one whole document. A change therefore starts from what the server has now, and
 * only one is made at a time, whichever pages ask: a page that was left can still be saving when the next one opens.
 */
internal object ServerSettings {
    private val locks = ConcurrentHashMap<String, Mutex>()

    private suspend fun <T> alone(account: Account, block: suspend () -> T): T =
        locks.getOrPut(account.key) { Mutex() }.withLock { block() }

    /** Waits for a change under way, so a page never opens with what is about to be replaced. */
    suspend fun read(service: UserConfigurationService, account: Account): ClientResult<UserConfiguration> =
        alone(account) { service.configuration(account) }

    /** Answers with the settings as saved. Leaving the page doesn't take back what was picked on it. */
    suspend fun change(
        service: UserConfigurationService,
        account: Account,
        change: (UserConfiguration) -> UserConfiguration
    ): ClientResult<UserConfiguration> = withContext(NonCancellable) {
        alone(account) {
            when (val now = service.configuration(account)) {
                is ClientResult.Failure -> now

                is ClientResult.Success -> {
                    val next = change(now.value)
                    when (val saved = service.saveConfiguration(account, next)) {
                        is ClientResult.Failure -> saved
                        is ClientResult.Success -> ClientResult.Success(next)
                    }
                }
            }
        }
    }
}
