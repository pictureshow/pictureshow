/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.ViewModelStore
import app.pictureshow.core.Account
import app.pictureshow.core.AccountSnapshot
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.CustomHeader
import app.pictureshow.core.DiscoveredServer
import app.pictureshow.core.JellyfinClient
import app.pictureshow.core.Server
import app.pictureshow.core.ServerDiscovery
import app.pictureshow.core.User
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Leg 203 Part F3: the AUTH-21 review findings (crash, cleartext, redirect leak, save timing, lost key). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class ServerHeadersHardeningTest {
    private fun testKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun newDataStore() = PreferenceDataStoreFactory.create {
        File.createTempFile("server-headers-${UUID.randomUUID()}", ".preferences_pb").apply { deleteOnExit() }
    }

    private val accountJson = Json { ignoreUnknownKeys = true }

    /** Writes [headers] for [origin] the way an older build could have (before the value rule existed). */
    private suspend fun writeLegacy(
        prefs: androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>,
        cipher: ServerHeadersCipher,
        origin: String,
        headers: List<CustomHeader>
    ) {
        val encrypted = cipher.encrypt(origin, serverHeadersJson.encodeToString(headers))
        prefs.edit {
            it[SERVER_HEADERS_PREF] = serverHeadersJson.encodeToString(
                mapOf(origin to SavedServerHeaders(headers.map(CustomHeader::name), encrypted))
            )
        }
    }

    /** Finding 1: a saved value OkHttp refuses is skipped, never thrown (it used to crash every request). */
    @Test
    fun nonAsciiSavedValueIsSkippedInsteadOfCrashingRequestsAndTheWebSocket() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val origin = "http://${server.hostName}:${server.port}"
            val prefs = newDataStore()
            val key = testKey()
            writeLegacy(
                prefs,
                ServerHeadersCipher { key },
                origin,
                listOf(
                    CustomHeader("CF-Access-Client-Id", "cid-42"),
                    // A pasted token with a no-break space inside: OkHttp's Headers rejects it.
                    CustomHeader("CF-Access-Client-Secret", "csec\u00a099")
                )
            )
            val store = ServerHeadersStore(prefs, ServerHeadersCipher { key })
            store.load()

            val client = OkHttpClient.Builder().addNetworkInterceptor(ServerHeadersInterceptor(store)).build()
            server.enqueue(MockResponse().setBody("ok"))
            client.newCall(Request.Builder().url("$origin/Items").build()).execute().use { assertEquals(200, it.code) }
            val recorded = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("cid-42", recorded.getHeader("CF-Access-Client-Id"))
            assertNull(recorded.getHeader("CF-Access-Client-Secret"))

            // The interceptor guards on its own too, whatever a lookup hands it.
            val raw = ServerHeadersLookup { listOf(CustomHeader("X-Proxy-Auth", "\u201ctoken\u201d"), CustomHeader("X-Ok", "1")) }
            val rawClient = OkHttpClient.Builder().addNetworkInterceptor(ServerHeadersInterceptor(raw)).build()
            server.enqueue(MockResponse().setBody("ok"))
            rawClient.newCall(Request.Builder().url("$origin/Items").build()).execute().use { assertEquals(200, it.code) }
            val rawRecorded = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("1", rawRecorded.getHeader("X-Ok"))
            assertNull(rawRecorded.getHeader("X-Proxy-Auth"))

            // The WebSocket attaches headers itself (no network interceptors there); opening must not throw either.
            val done = CountDownLatch(1)
            server.enqueue(MockResponse().setResponseCode(400))
            val socket = OkHttpRemoteSocketFactory(OkHttpClient(), store).open(
                "ws://${server.hostName}:${server.port}/socket",
                "MediaBrowser Token=\"t\"",
                object : RemoteSocketEvents {
                    override fun opened() = done.countDown()
                    override fun message(text: String) = Unit
                    override fun closed() = done.countDown()
                }
            )
            done.await(2, TimeUnit.SECONDS)
            socket.close()
            val upgrade = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("cid-42", upgrade.getHeader("CF-Access-Client-Id"))
            assertNull(upgrade.getHeader("CF-Access-Client-Secret"))
        } finally {
            server.shutdown()
        }
    }

    /**
     * Finding 2: an address typed without a scheme probes https first, then http. When https fails, the draft
     * headers must not ride along on the plain-http candidate.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun noSchemeProbeWithHttpsFailingSendsNoDraftHeadersOverHttp() {
        // Real time on a real thread: the probe's timeouts and OkHttp callbacks are real.
        val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(main)
        val server = MockWebServer()
        server.start()
        val viewModels = ViewModelStore()
        try {
            // Plain-http MockWebServer: the https candidate on the same port fails its TLS handshake.
            server.enqueue(
                MockResponse().setBody(
                    """{"ProductName":"Jellyfin Server","Id":"srv1","ServerName":"Home","Version":"10.11.0"}"""
                )
            )
            val store = ServerHeadersStore(newDataStore(), ServerHeadersCipher { testKey() })
            val service = JellyfinClient(createApiHttpClient(store), ClientIdentity("Test TV", "dev-1"))
            val discovery = object : ServerDiscovery {
                override suspend fun discover(): List<DiscoveredServer> = emptyList()
            }
            val vm = ServerViewModel(service, discovery, store)
            viewModels.put("server", vm)
            vm.addDraftHeader(CustomHeader("CF-Access-Client-Id", "cid-42"))
            vm.addDraftHeader(CustomHeader("CF-Access-Client-Secret", "csec-99"))
            // host:port without a scheme -> https://host:port, then http://host:port.
            val address = "${server.hostName}:${server.port}"
            vm.connect(address)

            val deadline = System.currentTimeMillis() + 20_000
            while (vm.state.value.connected == null && vm.state.value.error == null && System.currentTimeMillis() < deadline) {
                Thread.sleep(50)
            }
            val requests = generateSequence { server.takeRequest(200, TimeUnit.MILLISECONDS) }.toList()
            val probe = requests.firstOrNull { it.path == "/System/Info/Public" }
            assertTrue(probe != null, "the http candidate reached the server: ${requests.map { it.path }}, state ${vm.state.value}")
            requests.forEach { request ->
                assertNull(request.getHeader("CF-Access-Client-Id"), "no draft header over plain http")
                assertNull(request.getHeader("CF-Access-Client-Secret"), "no draft header over plain http")
            }
            // And the answer over http does not stage them for later requests either.
            assertTrue(store.headersFor("http://$address/Users/Public").isEmpty())
        } finally {
            viewModels.clear()
            server.shutdown()
            Dispatchers.resetMain()
            main.close()
        }
    }

    @Test
    fun draftHeadersGoOnlyToHttpsCandidatesUnlessHttpWasTyped() {
        assertEquals(
            setOf("https://media.example.com", "https://media.example.com:8920"),
            pendingHeaderOrigins("media.example.com")
        )
        assertEquals(setOf("https://media.example.com:8443"), pendingHeaderOrigins("media.example.com:8443"))
        assertEquals(setOf("http://media.example.com:8096"), pendingHeaderOrigins("http://media.example.com:8096"))
    }

    /** Finding 3: the upgrade's own headers must not follow a 302 to another host. */
    @Test
    fun webSocketUpgradeRedirectIsNotFollowedWithCustomHeaders() {
        val target = MockWebServer()
        val other = MockWebServer()
        target.start()
        other.start()
        try {
            val targetOrigin = "http://${target.hostName}:${target.port}"
            val lookup = ServerHeadersLookup { url ->
                if (app.pictureshow.core.serverHeaderOrigin(url) == targetOrigin) {
                    listOf(CustomHeader("CF-Access-Client-Secret", "csec-99"))
                } else {
                    emptyList()
                }
            }
            target.enqueue(MockResponse().setResponseCode(302).addHeader("Location", other.url("/cdn-cgi/access/login").toString()))
            other.enqueue(MockResponse().setResponseCode(400))
            val done = CountDownLatch(1)
            // A default client follows redirects; the factory must not, whatever client it is given.
            val socket = OkHttpRemoteSocketFactory(OkHttpClient(), lookup).open(
                "ws://${target.hostName}:${target.port}/socket",
                "MediaBrowser Token=\"t\"",
                object : RemoteSocketEvents {
                    override fun opened() = done.countDown()
                    override fun message(text: String) = Unit
                    override fun closed() = done.countDown()
                }
            )
            assertTrue(done.await(5, TimeUnit.SECONDS), "the socket fails on the 302")
            socket.close()
            assertEquals("csec-99", target.takeRequest(2, TimeUnit.SECONDS)!!.getHeader("CF-Access-Client-Secret"))
            assertNull(other.takeRequest(500, TimeUnit.MILLISECONDS), "nothing reaches the redirect's host")
        } finally {
            target.shutdown()
            other.shutdown()
        }
    }

    /** Finding 6: headers from Connect are written with the account that remembers their server, never before. */
    @Test
    fun stagedHeadersAreWrittenOnlyWithTheAccountThatRemembersTheirServer() = runBlocking {
        val prefs = newDataStore()
        val key = testKey()
        val store = ServerHeadersStore(prefs, ServerHeadersCipher { key })
        val persistence = AccountPersistence(prefs, store)
        val newServer = Server("s-new", "Proxied", "https://proxied.example.com", "10.11.0")
        val other = Server("s-old", "Home", "https://home.example.com", "10.11.0")
        val headers = listOf(CustomHeader("CF-Access-Client-Id", "cid-42"), CustomHeader("CF-Access-Client-Secret", "csec-99"))

        store.stageForServer(newServer.url, headers)
        // Sent while signing in, but nothing on disk yet: backing out leaves no secret behind.
        assertEquals(headers, store.headersFor("https://proxied.example.com/Users/AuthenticateByName"))
        assertNull(prefs.data.first()[SERVER_HEADERS_PREF])

        // An unrelated account write in between neither saves nor deletes them.
        persistence.write(
            accountJson.encodeToString(AccountSnapshot(accounts = listOf(Account(other, User("u0", "Other"), "t0")), lastServer = other))
        )
        assertNull(prefs.data.first()[SERVER_HEADERS_PREF])
        assertEquals(headers, store.headersFor("https://proxied.example.com/Users/AuthenticateByName"))

        // Signing in remembers the server: the headers are written in that same transaction.
        persistence.write(
            accountJson.encodeToString(
                AccountSnapshot(
                    accounts = listOf(Account(other, User("u0", "Other"), "t0"), Account(newServer, User("u1", "Viewer"), "t1")),
                    lastServer = newServer
                )
            )
        )
        val raw = prefs.data.first()[SERVER_HEADERS_PREF].orEmpty()
        assertTrue(raw.contains("CF-Access-Client-Secret"))
        assertFalse(raw.contains("csec-99"))
        val reloaded = ServerHeadersStore(prefs, ServerHeadersCipher { key })
        reloaded.load()
        assertEquals(headers, reloaded.headersFor("https://proxied.example.com/Items"))
    }

    /** Finding 7: headers that can no longer be decrypted are not listed as saved; the store reports them. */
    @Test
    fun undecryptableHeadersAreDeletedAndReportedForReentry() = runBlocking {
        val prefs = newDataStore()
        val origin = "https://proxied.example.com"
        ServerHeadersStore(prefs, ServerHeadersCipher { testKey() })
            .saveForServer(origin, listOf(CustomHeader("CF-Access-Client-Secret", "csec-99")))
        assertEquals(listOf("CF-Access-Client-Secret"), ServerHeadersStore(prefs).headerNames.first()[origin])

        // The keystore key is gone: a different key cannot open the ciphertext.
        val store = ServerHeadersStore(prefs, ServerHeadersCipher { testKey() })
        store.load()
        assertTrue(store.headersFor("$origin/Items").isEmpty())
        assertEquals(setOf(origin), store.needsReentry.value)
        assertNull(store.headerNames.first()[origin], "no longer shown as saved")

        // Entering them again clears the report.
        store.addHeader(origin, CustomHeader("CF-Access-Client-Secret", "csec-100"))
        assertEquals(emptySet(), store.needsReentry.value)
        assertEquals(listOf(CustomHeader("CF-Access-Client-Secret", "csec-100")), store.headersFor("$origin/Items"))
    }
}
