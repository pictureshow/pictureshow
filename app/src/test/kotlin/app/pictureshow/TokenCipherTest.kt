/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import app.pictureshow.core.Account
import app.pictureshow.core.AccountSnapshot
import app.pictureshow.core.AccountStore
import app.pictureshow.core.Server
import app.pictureshow.core.User
import java.nio.file.Files
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A sign-in saved by an older version, or behind a Keystore that fails, is never lost. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class TokenCipherTest {
    private fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun anOlderStoreIsReadOnceAndAFailingKeystoreKeepsTheAccount() = runTest {
        val directory = Files.createTempDirectory("pictureshow-test").toFile()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val preferences = PreferenceDataStoreFactory.create(scope = scope, produceFile = { directory.resolve("a.preferences_pb") })
        try {
            val server = Server("s1", "Home", "https://media.example.test", "12.0.0")
            val pat = Account(server, User("u1", "Pat"), "fake-one", deviceId = "d1")
            val robin = Account(server, User("u2", "Robin"), "fake-two", deviceId = "d2")
            val old = AccountSnapshot(accounts = listOf(pat), currentKey = pat.key, retiredDeviceAccounts = listOf(robin))
            preferences.edit { it[ACCOUNTS_PREF] = Json.encodeToString(old) }
            suspend fun raw() = preferences.data.first()[ACCOUNTS_PREF].orEmpty()
            var key: SecretKey? = newKey()
            fun store() = AccountStore(AccountPersistence(preferences, null, TokenCipher(ServerHeadersCipher(key = { key }))))

            assertEquals(old, store().load())
            assertFalse(raw().contains("fake-one") || raw().contains("fake-two"))
            assertEquals(old, store().load())

            // The Keystore fails for one run, in which something else is saved.
            val good = key
            key = null
            val failing = store()
            assertEquals(listOf(pat.copy(accessToken = "", expired = true)), failing.load().accounts)
            failing.recordSearch(pat.key, "alien")
            key = good
            assertEquals(listOf(pat), store().load().accounts)

            // A Keystore that can't encrypt still keeps a new sign-in.
            key = null
            val renewed = pat.copy(accessToken = "fake-three")
            store().remember(renewed)
            assertTrue(raw().contains("fake-three"))
            assertEquals(renewed, store().load().currentAccount)
        } finally {
            scope.cancel()
            scope.coroutineContext[kotlinx.coroutines.Job]!!.join()
            directory.deleteRecursively()
        }
    }
}
