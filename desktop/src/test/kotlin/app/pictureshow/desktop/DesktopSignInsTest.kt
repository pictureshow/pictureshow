/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.Server
import app.pictureshow.core.User
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** A mistake here signs people out at the next start, or leaves their tokens readable. */
class DesktopSignInsTest {
    private class Vault : DesktopVault {
        private val keys = mutableMapOf<String, ByteArray>()
        var away = false
        override fun keep(key: ByteArray) = "key-${keys.size}".also { keys[it] = key.copyOf() }
        override fun open(kept: String): ByteArray = if (away) throw IOException("Locked") else keys[kept] ?: throw KeyGone("None")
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

    @Test fun aKeyFromAnotherComputerAsksForTheSignInAndMakesANewOne() = runBlocking {
        store().remember(ana)
        val moved = AccountStore(DesktopAccountPersistence(file, DesktopTokenCipher(dir, Vault())))
        assertTrue(moved.load().accounts.single().expired)
        moved.remember(ana.copy(accessToken = "fake-token-again"))
        assertFalse("fake-token" in file.readText())
    }
}
