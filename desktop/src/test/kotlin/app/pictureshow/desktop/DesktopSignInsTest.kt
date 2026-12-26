/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.Account
import app.pictureshow.core.AccountSnapshot
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.Server
import app.pictureshow.core.User
import app.pictureshow.core.offline.offlineDownloadSetDevice
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json

/** A mistake here signs people out at the next start, or leaves their tokens readable. */
class DesktopSignInsTest {
    private class Vault : DesktopVault {
        private val keys = mutableMapOf<String, ByteArray>()
        var away = false
        var refusals = 0
        override fun keep(key: ByteArray) = "key-${keys.size}".also { keys[it] = key.copyOf() }
        override fun open(kept: String): ByteArray = if (away || refusals-- > 0) throw IOException("Locked") else keys[kept] ?: throw KeyGone("None")
    }
    private val dir: File = Files.createTempDirectory("ps-sign-ins").toFile().apply { deleteOnExit() }
    private val file = File(dir, "accounts.json")
    private val vault = Vault()
    private val server = Server("server", "Cinema", "https://media.example.test", "12.0.0")
    private val ana = Account(server, User("a", "Ana"), "fake-token-ana", deviceId = "device-a")
    private val ben = Account(server, User("b", "Ben"), "fake-token-ben", deviceId = "device-b")
    /** The app started anew. */
    private fun store() = AccountStore(DesktopAccountPersistence(file, DesktopTokenCipher(dir, vault)))

    @Test fun signInsFromAnEarlierVersionStayAndAreEncrypted() = runBlocking {
        AccountStore(DesktopTextPersistence(file)).run { remember(ana); remember(ben) }
        assertTrue("fake-token-ana" in file.readText())
        assertEquals(listOf(ana, ben), store().load().accounts)
        assertFalse("fake-token" in file.readText())
        assertEquals(listOf(ana, ben), store().load().accounts)
    }

    @Test fun aKeyOutOfReachKeepsEverySignInForTheNextStart() = runBlocking {
        store().run { remember(ana); remember(ben) }
        vault.away = true
        store().run {
            assertTrue(load().accounts.all { it.expired && it.accessToken.isEmpty() })
            recordSearch(ana.key, "a search that writes the file")
            remember(ben.copy(accessToken = "fake-token-new"))
        }
        vault.away = false
        assertEquals(listOf("fake-token-ana", "fake-token-new"), store().load().accounts.map { it.accessToken })
        assertFalse(store().load().accounts.any { it.expired })
    }

    /** Forgotten, the server would list this computer for good. */
    @Test fun aSignOutTheServerHasNotHeardOfSurvivesOneRefusalOfTheKey() = runBlocking {
        val owed = AccountSnapshot(listOf(ana), ana.key, retiredDeviceAccounts = listOf(ben))
        DesktopAccountPersistence(file, DesktopTokenCipher(dir, vault)).write(Json.encodeToString(owed))
        vault.away = true
        store().run {
            assertEquals(emptyList(), load().retiredDeviceAccounts)
            recordSearch(ana.key, "a search that writes the file")
            signOutKeepingAccount(ana.key, owed = true)
        }
        vault.away = false
        assertEquals(listOf("fake-token-ben", "fake-token-ana"), store().load().retiredDeviceAccounts.map { it.accessToken })

        val ended = mutableListOf<String>()
        val api = object : DesktopOfflineApi(ClientIdentity("Computer", "computer")) {
            override suspend fun quickConnectEnabled(serverUrl: String) = false
            override suspend fun issueByPassword(account: Account, deviceId: String, password: String) = "fake-token-downloads" to account.user.id
            override suspend fun logout(serverUrl: String, deviceId: String, token: String) { ended += token }
        }
        val sets = File(dir, "sets.json")
        fun sessions() = DesktopOfflineSessions(sets, api, DesktopTokenCipher(dir, vault, "downloads.key")) { "computer" }
        val first = sessions().token(ana, "password")
        assertTrue(first is DesktopOfflineSetToken.Ready)
        vault.refusals = 1
        assertEquals(DesktopOfflineSetToken.Unavailable("key-out-of-reach"), sessions().token(ana))
        assertEquals(first, sessions().token(ana))
        vault.away = true
        sessions().end(server.id, ana.user.id)
        assertEquals(emptyList(), ended)
        vault.away = false
        assertFalse(sessions().revokeUnownedAndPending { emptySet() })
        assertEquals(listOf("fake-token-downloads"), ended)
    }

    /** Otherwise no download would start for that viewer any more. */
    @Test fun aDownloadsSignOutFollowsTheServerAndIsNotOwedForever() = runBlocking {
        var now = 1_800_000_000_000L
        var known: String? = null
        var online = true
        val asked = mutableListOf<String>()
        val api = object : DesktopOfflineApi(ClientIdentity("Computer", "computer")) {
            override suspend fun quickConnectEnabled(serverUrl: String) = false
            override suspend fun issueByPassword(account: Account, deviceId: String, password: String) = "fake-token-${account.server.url}" to account.user.id
            override suspend fun logout(serverUrl: String, deviceId: String, token: String) {
                asked += serverUrl
                if (serverUrl == server.url) throw java.io.IOException("not that server")
            }
        }
        val sets = DesktopOfflineSessions(File(dir, "sets.json"), api, clock = { now }, addressOf = { known }, online = { online }) { "computer" }
        val moved = ana.copy(server = server.copy(url = "http://moved.example"))
        assertTrue(sets.token(ana, "password") is DesktopOfflineSetToken.Ready)
        assertTrue(sets.token(moved) is DesktopOfflineSetToken.Ready)
        sets.end(server.id, ana.user.id)
        assertEquals(listOf("http://moved.example"), asked)

        // Moved after the last download: only the viewer's own sign-in knows.
        assertTrue(sets.token(ana, "password") is DesktopOfflineSetToken.Ready)
        known = "http://again.example"
        sets.end(server.id, ana.user.id)
        assertEquals("http://again.example", asked.last())
        known = null

        assertTrue(sets.token(ana, "password") is DesktopOfflineSetToken.Ready)
        assertTrue(sets.revokeUnownedAndPending { emptySet() })
        now += 31 * 24 * 60 * 60 * 1_000L
        online = false
        assertTrue(sets.revokeUnownedAndPending { emptySet() }, "not given up on before there was a network to ask over")
        online = true
        assertFalse(sets.revokeUnownedAndPending { emptySet() })
        assertTrue(sets.token(ana, "password") is DesktopOfflineSetToken.Ready)
    }

    /** Whoever removes a computer from the server's list ends its downloads too: their sign-in's id says whose it is. */
    @Test fun aDownloadsSignInBelongsToTheViewersOwn() = runBlocking {
        val issued = mutableListOf<String>()
        val ended = mutableListOf<String>()
        val api = object : DesktopOfflineApi(ClientIdentity("Computer", "computer")) {
            override suspend fun quickConnectEnabled(serverUrl: String) = false
            override suspend fun issueByPassword(account: Account, deviceId: String, password: String): Pair<String, String> {
                issued += deviceId
                return "fake-token-${issued.size}" to account.user.id
            }
            override suspend fun logout(serverUrl: String, deviceId: String, token: String) { ended += deviceId }
        }
        val sessions = DesktopOfflineSessions(File(dir, "sets.json"), api) { "computer" }
        fun set(sender: String) = offlineDownloadSetDevice(sender, server.id, ana.user.id)
        val first = sessions.token(ana.copy(deviceId = null), "password")
        assertEquals(first, sessions.token(ana.copy(deviceId = "first")), "One from before goes on")
        sessions.end(server.id, ana.user.id)
        sessions.token(ana.copy(deviceId = "first"), "password")
        sessions.token(ana.copy(deviceId = "second"), "password")
        assertEquals(listOf("computer", "first", "second").map(::set), issued)
        assertEquals(listOf("computer", "first").map(::set), ended, "Signed in anew, the set of the sign-in before is ended")
    }

    @Test fun aKeyFromAnotherComputerAsksForTheSignInAndMakesANewOne() = runBlocking {
        store().remember(ana)
        val moved = AccountStore(DesktopAccountPersistence(file, DesktopTokenCipher(dir, Vault())))
        assertTrue(moved.load().accounts.single().expired)
        moved.remember(ana.copy(accessToken = "fake-token-again"))
        assertFalse("fake-token" in file.readText())
    }
}
