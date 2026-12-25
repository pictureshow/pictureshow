/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest

class OwedSignOutsTest {
    private val server = Server("server", "Cinema", "https://media.example.test", "12.0.0")
    private val first = Account(server, User("a", "Viewer A"), "fake-old-a")
    private var saved: String? = null
    private val persistence = object : TextPersistence {
        override suspend fun read() = saved
        override suspend fun write(value: String) {
            saved = value
        }
    }
    private val accounts = AccountStore(persistence)
    private val revoked = mutableListOf<Account>()
    private var failLogout = false
    private val service = object : JellyfinService {
        override suspend fun probe(address: String) = ClientResult.Success(server)
        override suspend fun publicUsers(server: Server) = ClientResult.Success(emptyList<User>())
        override suspend fun authenticate(server: Server, username: String, password: String) = ClientResult.Success(first)
        override suspend fun quickConnectEnabled(server: Server) = ClientResult.Success(true)
        override fun quickConnect(server: Server) = emptyFlow<QuickConnectState>()
        override suspend fun me(account: Account) = ClientResult.Success(account.user)
        override suspend fun logout(account: Account): ClientResult<Unit> {
            revoked += account
            return if (failLogout) ClientResult.Failure(ClientError(ErrorKind.NETWORK, "Unavailable")) else ClientResult.Success(Unit)
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun aSignOutTheServerMissedIsAskedForAgain() = runTest {
        accounts.remember(first.copy(deviceId = "device-a"))
        failLogout = true
        accounts.signOutKeepingAccount(first.key, owed = true)
        val watch = backgroundScope.launch { watchOwedCancellations(accounts) { service } }
        advanceTimeBy(61_000)
        assertEquals(listOf("fake-old-a"), revoked.map { it.accessToken })
        assertEquals(listOf("fake-old-a"), AccountStore(persistence).load().retiredDeviceAccounts.map { it.accessToken })
        failLogout = false
        advanceTimeBy(121_000)
        assertEquals(2, revoked.size)
        assertFalse(saved.orEmpty().contains("fake-old-a"))
        advanceTimeBy(3_600_000)
        assertEquals(2, revoked.size)
        watch.cancel()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun aServerThatNeverAnswersIsLetGoAfterThirtyDays() = runTest {
        val today = 1_800_000_000_000L
        val day = 86_400_000L
        accounts.remember(first.copy(deviceId = "device-a"))
        failLogout = true
        accounts.signOutKeepingAccount(first.key, owed = true)
        val watch = backgroundScope.launch { watchOwedCancellations(accounts, { today + testScheduler.currentTime }) { service } }
        advanceTimeBy(29 * day)
        assertEquals(listOf<Long?>(today), AccountStore(persistence).load().retiredDeviceAccounts.map { it.owedSince })
        advanceTimeBy(2 * day)
        assertFalse(saved.orEmpty().contains("fake-old-a"))
        val asked = revoked.size
        advanceTimeBy(day)
        assertEquals(asked, revoked.size)
        watch.cancel()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun aDeviceThatWasOffForLongerAsksOnceMore() = runTest {
        accounts.remember(first.copy(deviceId = "device-a"))
        failLogout = true
        accounts.signOutKeepingAccount(first.key, owed = true)
        accounts.ageRetirements(accounts.snapshots.value.retiredDeviceAccounts, 1_800_000_000_000L, Long.MAX_VALUE)
        failLogout = false
        val again = AccountStore(persistence).apply { load() }
        val watch = backgroundScope.launch { watchOwedCancellations(again, { 1_800_000_000_000L + 40 * 86_400_000L }) { service } }
        advanceTimeBy(61_000)
        assertEquals(listOf("fake-old-a"), revoked.map { it.accessToken })
        assertFalse(saved.orEmpty().contains("fake-old-a"))
        watch.cancel()
    }
}
