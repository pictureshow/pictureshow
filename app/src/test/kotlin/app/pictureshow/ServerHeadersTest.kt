/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import app.pictureshow.core.Account
import app.pictureshow.core.AccountSnapshot
import app.pictureshow.core.CustomHeader
import app.pictureshow.core.Server
import app.pictureshow.core.User
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class ServerHeadersTest {
    @get:Rule
    val compose = createComposeRule()

    private fun testKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun newDataStore() = PreferenceDataStoreFactory.create {
        File.createTempFile("server-headers-${UUID.randomUUID()}", ".preferences_pb").apply { deleteOnExit() }
    }

    @Test
    fun cipherEncryptsPerOriginAndRejectsWrongOriginAad() {
        val key = testKey()
        val cipher = ServerHeadersCipher { key }
        val secret = "cf-secret-token-999"
        val sealed = cipher.encrypt("https://media.example.com", secret)
        assertFalse(sealed.contains(secret))
        assertEquals(secret, cipher.decrypt("https://media.example.com", sealed))
        assertFails { cipher.decrypt("https://other.example.com", sealed) }
    }

    @Test
    fun storePersistsEncryptedHeadersAndDropsThemWhenServerIsRemoved() = runBlocking {
        val prefs = newDataStore()
        val key = testKey()
        val store = ServerHeadersStore(prefs, ServerHeadersCipher { key })
        val server = Server("s1", "Home", "https://media.example.com/jellyfin", "12.0.0")

        store.saveForServer(
            server.url,
            listOf(
                CustomHeader("CF-Access-Client-Id", "id-val"),
                CustomHeader("CF-Access-Client-Secret", "secret-val")
            )
        )

        // Raw DataStore must never hold plaintext secrets.
        val raw = prefs.data.first()[SERVER_HEADERS_PREF].orEmpty()
        assertFalse(raw.contains("secret-val"))
        assertFalse(raw.contains("id-val"))
        assertTrue(raw.contains("CF-Access-Client-Id"))

        // Flow exposes only header names.
        val names = store.headerNames.first()["https://media.example.com"]
        assertEquals(listOf("CF-Access-Client-Id", "CF-Access-Client-Secret"), names)

        // Fresh store decrypts and serves matching origin only.
        val reloaded = ServerHeadersStore(prefs, ServerHeadersCipher { key })
        reloaded.load()
        assertEquals(
            listOf(
                CustomHeader("CF-Access-Client-Id", "id-val"),
                CustomHeader("CF-Access-Client-Secret", "secret-val")
            ),
            reloaded.headersFor("https://media.example.com/Items/1/Images/Primary")
        )
        assertTrue(reloaded.headersFor("https://tmdb.example.com/poster.jpg").isEmpty())

        // Removing the server clears persisted and in-memory headers in one transaction.
        val emptySnapshot = AccountSnapshot(accounts = emptyList(), lastServer = null)
        prefs.edit { retainServerHeaders(it, emptySnapshot) }
        reloaded.syncRetained(emptySnapshot)
        assertNull(prefs.data.first()[SERVER_HEADERS_PREF])
        assertTrue(reloaded.headersFor("https://media.example.com/Items").isEmpty())
    }

    @Test
    fun retainServerHeadersKeepsStillRememberedServer() = runBlocking {
        val prefs = newDataStore()
        val key = testKey()
        val store = ServerHeadersStore(prefs, ServerHeadersCipher { key })
        val kept = Server("s1", "Home", "https://keep.example.com", "12.0.0")
        val gone = Server("s2", "Old", "https://gone.example.com", "12.0.0")
        store.saveForServer(kept.url, listOf(CustomHeader("X-Keep", "k1")))
        store.saveForServer(gone.url, listOf(CustomHeader("X-Gone", "g1")))

        val snapshot = AccountSnapshot(
            accounts = listOf(Account(kept, User("u1", "Viewer"), "tok")),
            lastServer = kept
        )
        prefs.edit { retainServerHeaders(it, snapshot) }
        store.syncRetained(snapshot)

        assertEquals(listOf(CustomHeader("X-Keep", "k1")), store.headersFor("https://keep.example.com/System/Info"))
        assertTrue(store.headersFor("https://gone.example.com/System/Info").isEmpty())
    }

    @Test
    fun interceptorSendsHeadersOnlyToMatchingOriginAndNeverAcrossRedirects() {
        val targetServer = MockWebServer()
        val otherServer = MockWebServer()
        targetServer.start()
        otherServer.start()
        try {
            val targetOrigin = "http://${targetServer.hostName}:${targetServer.port}"
            val lookup = ServerHeadersLookup { url ->
                if (app.pictureshow.core.serverHeaderOrigin(url) == targetOrigin) {
                    listOf(
                        CustomHeader("CF-Access-Client-Id", "cid-42"),
                        CustomHeader("CF-Access-Client-Secret", "csec-99")
                    )
                } else {
                    emptyList()
                }
            }
            val client = OkHttpClient.Builder()
                .addNetworkInterceptor(ServerHeadersInterceptor(lookup))
                .build()

            // 1. Direct request to target server receives both headers.
            targetServer.enqueue(MockResponse().setBody("ok"))
            client.newCall(Request.Builder().url("$targetOrigin/Items").build()).execute().use { resp ->
                assertEquals(200, resp.code)
            }
            val directReq = targetServer.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("cid-42", directReq.getHeader("CF-Access-Client-Id"))
            assertEquals("csec-99", directReq.getHeader("CF-Access-Client-Secret"))

            // 2. Request to another host receives no custom headers.
            otherServer.enqueue(MockResponse().setBody("other"))
            val otherUrl = otherServer.url("/poster.jpg").toString()
            client.newCall(Request.Builder().url(otherUrl).build()).execute().use { resp ->
                assertEquals(200, resp.code)
            }
            val otherReq = otherServer.takeRequest(2, TimeUnit.SECONDS)!!
            assertNull(otherReq.getHeader("CF-Access-Client-Id"))
            assertNull(otherReq.getHeader("CF-Access-Client-Secret"))

            // 3. Redirect from target server to other server must NOT leak custom headers to hop 2.
            targetServer.enqueue(MockResponse().setResponseCode(302).addHeader("Location", otherUrl))
            otherServer.enqueue(MockResponse().setBody("redirected"))
            client.newCall(Request.Builder().url("$targetOrigin/redirect").build()).execute().use { resp ->
                assertEquals(200, resp.code)
            }
            val hop1 = targetServer.takeRequest(2, TimeUnit.SECONDS)!!
            val hop2 = otherServer.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("csec-99", hop1.getHeader("CF-Access-Client-Secret"))
            assertNull(hop2.getHeader("CF-Access-Client-Secret"))

            // 4. WebSocket upgrade to target server also carries custom headers.
            val opened = CountDownLatch(1)
            targetServer.enqueue(MockResponse().setResponseCode(400))
            val socket = OkHttpRemoteSocketFactory(client, lookup).open(
                "ws://${targetServer.hostName}:${targetServer.port}/socket",
                "MediaBrowser Token=\"t\"",
                object : RemoteSocketEvents {
                    override fun opened() = opened.countDown()
                    override fun message(text: String) = Unit
                    override fun closed() = opened.countDown()
                }
            )
            opened.await(2, TimeUnit.SECONDS)
            socket.close()
            val wsReq = targetServer.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("cid-42", wsReq.getHeader("CF-Access-Client-Id"))
            assertEquals("csec-99", wsReq.getHeader("CF-Access-Client-Secret"))
        } finally {
            targetServer.shutdown()
            otherServer.shutdown()
        }
    }

    @Test
    fun tvDialogMasksSavedHeadersAndNeverRevealsValues() {
        val added = mutableListOf<CustomHeader>()
        compose.setContent {
            TvServerHeadersDialog(
                serverTitle = "jellyfin",
                savedNames = listOf("CF-Access-Client-Id"),
                onAdd = { added += it },
                onRemove = {},
                onDismiss = {}
            )
        }
        compose.onNodeWithText("CF-Access-Client-Id").assertIsDisplayed()
        compose.onNodeWithText("••••••••").assertIsDisplayed()

        compose.onNodeWithTag("server-headers:dialog").assertIsDisplayed()
        compose.onNodeWithTag("server-headers:add").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Enter a header name.").assertExists()

        compose.onNodeWithContentDescription("Header name")
            .performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("CF-Access-Client-Secret")) }
        compose.onNodeWithContentDescription("Header value")
            .performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("top-secret-42")) }
        compose.onNodeWithTag("server-headers:add").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        assertEquals(listOf(CustomHeader("CF-Access-Client-Secret", "top-secret-42")), added)
        // Value is cleared immediately and never displayed in plain text.
        compose.onNodeWithText("top-secret-42").assertDoesNotExist()
    }
}
