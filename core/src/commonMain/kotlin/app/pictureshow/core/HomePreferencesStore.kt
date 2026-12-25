/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One serialized read/modify/write stream for this catalog session; tokens never enter the saved document. */
class HomePreferencesStore(private val service: CatalogService, private val accounts: AccountStore) {
    private val mutex = Mutex()
    data class Read(val preferences: HomePreferences, val status: String? = null, val retrySave: Boolean = false)

    suspend fun read(account: Account): Read = mutex.withLock { readLocked(account) }

    /** This device's copy, without asking the server: for a request that can't wait for [read]. */
    suspend fun saved(account: Account): HomePreferences = accounts.load().homePreferences[account.key] ?: HomePreferences()

    private suspend fun readLocked(account: Account): Read {
        val snapshot = accounts.load()
        val local = snapshot.homePreferences[account.key] ?: HomePreferences()
        if (account.key in
            snapshot.pendingHomePreferences
        ) {
            return Read(local, tr("Couldn’t save to your server. Saved on this device."), retrySave = true)
        }
        return when (val result = service.displayPreferences(account)) {
            is ClientResult.Failure -> {
                expire(account, result)
                Read(local, tr("Using this device's layout. Server preferences could not be read."))
            }
            is ClientResult.Success -> {
                val preferences = readHomePreferences(result.value) ?: local
                if (snapshot.accounts.any { it.key == account.key }) {
                    try {
                        accounts.saveHomePreferences(account.key, preferences, pending = false)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        return Read(preferences, tr("Using the server layout. Could not save a copy on this device."))
                    }
                }
                Read(preferences)
            }
        }
    }

    /**
     * The viewer has already seen the change, so it's on this device before the server is asked anything, and it goes on to the
     * server even when the screen that made it is gone. What another device saved meanwhile is kept: the change is made again on
     * the server's own copy.
     */
    suspend fun change(account: Account, transform: (HomePreferences) -> HomePreferences): Read = withContext(NonCancellable) {
        mutex.withLock { changeLocked(account, transform) }
    }

    private suspend fun changeLocked(account: Account, transform: (HomePreferences) -> HomePreferences): Read {
        val snapshot = accounts.load()
        val local = snapshot.homePreferences[account.key] ?: HomePreferences()
        val waiting = account.key in snapshot.pendingHomePreferences
        var next = transform(local)
        if (!keep(account, next, pending = true)) return Read(local, tr("Could not save the layout on this device. Try again."))
        val document = service.displayPreferences(account)
        if (document is ClientResult.Success) {
            val server = if (waiting) null else readHomePreferences(document.value)
            if (server != null && server != local) {
                next = transform(server)
                keep(account, next, pending = true)
            }
            val saved = service.saveDisplayPreferences(account, homePreferencesDocument(document.value, next))
            if (saved is ClientResult.Success) {
                if (keep(account, next, pending = false)) return Read(next)
                return Read(next, tr("Saved on the server and this device. Couldn’t confirm the save on this device."), retrySave = true)
            }
            if (saved is ClientResult.Failure) expire(account, saved)
        } else if (document is ClientResult.Failure) {
            expire(account, document)
        }
        return Read(next, tr("Couldn’t save to your server. Saved on this device."), retrySave = true)
    }

    private suspend fun keep(account: Account, preferences: HomePreferences, pending: Boolean): Boolean = try {
        accounts.saveHomePreferences(account.key, preferences, pending)
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }

    private suspend fun expire(account: Account, failure: ClientResult.Failure) {
        if (failure.error.kind == ErrorKind.EXPIRED) accounts.expire(account.key, account.accessToken)
    }
}
