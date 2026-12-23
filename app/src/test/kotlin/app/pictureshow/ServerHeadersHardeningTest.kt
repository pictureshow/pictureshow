/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.CustomHeader
import app.pictureshow.core.DiscoveredServer
import app.pictureshow.core.Server
import app.pictureshow.core.ServerDiscovery
import app.pictureshow.core.SignInHeaders
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import java.io.File
import java.io.IOException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.IllegalBlockSizeException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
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

    /** Invalid legacy storage must block the whole request until the missing name is handled. */
    @Test
    fun invalidSavedValueBlocksRequestsAndTheWebSocketUntilReentry() = runBlocking<Unit> {
        val server = MockWebServer()
        val tls = HeaderTestTls()
        tls.secure(server)
        server.start()
        try {
            val origin = "https://${server.hostName}:${server.port}"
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

            val client = tls.okHttp().addNetworkInterceptor(ServerHeadersInterceptor(store)).build()
            assertFailsWith<HeaderRequestBlocked> {
                client.newCall(Request.Builder().url("$origin/Items").build()).execute().close()
            }
            assertEquals(0, server.requestCount)

            // The interceptor guards on its own too, whatever a lookup hands it.
            val raw = ServerHeadersLookup { listOf(CustomHeader("X-Proxy-Auth", "\u201ctoken\u201d"), CustomHeader("X-Ok", "1")) }
            val rawClient = tls.okHttp().addNetworkInterceptor(ServerHeadersInterceptor(raw)).build()
            server.enqueue(MockResponse().setBody("ok"))
            rawClient.newCall(Request.Builder().url("$origin/Items").build()).execute().use { assertEquals(200, it.code) }
            val rawRecorded = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("1", rawRecorded.getHeader("X-Ok"))
            assertNull(rawRecorded.getHeader("X-Proxy-Auth"))

            assertFailsWith<HeaderRequestBlocked> {
                OkHttpRemoteSocketFactory(tls.okHttp().build(), store).open(
                    "wss://${server.hostName}:${server.port}/socket",
                    "MediaBrowser Token=\"t\"",
                    socketEvents(CountDownLatch(1))
                )
            }
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun explicitHttpAndFailedTlsKeepDraftsAndNeverFallBack() = withViewModels { models ->
        MockWebServer().use { server ->
            server.start()
            val prefs = newDataStore()
            val store = ServerHeadersStore(prefs, ServerHeadersCipher { testKey() })
            createApiHttpClient(store).use { http ->
                val service = PersistentIdentityService(http, DeviceIdentityStore(prefs), { "Test TV" })
                val vm = ServerViewModel(service, noDiscovery, store)
                models.put("connect", vm)
                vm.addDraftHeader(accessSecret)
                vm.address(server.url("/").toString())
                vm.connect()
                assertEquals(HeaderProblem.HTTPS_REQUIRED.message, vm.state.value.error)
                assertEquals(0, server.requestCount)
                assertEquals(listOf(accessSecret.name), vm.state.value.draftHeaderNames)

                server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
                server.enqueue(publicInfo())
                vm.address("${server.hostName}:${server.port}")
                vm.connect()
                withTimeout(15_000) { vm.state.first { !it.connecting && it.error != null } }
                assertNull(vm.consumeConnected())
                assertEquals(listOf(accessSecret.name), vm.state.value.draftHeaderNames)
                assertEquals(
                    0,
                    generateSequence {
                        server.takeRequest(100, TimeUnit.MILLISECONDS)
                    }.count { it.path == "/System/Info/Public" }
                )
            }
        }
    }

    @Test
    fun plainHttpAndWsRejectEvenAnUnscopedLookup() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.start()
            val unscoped = ServerHeadersLookup { listOf(accessSecret) }
            val http = OkHttpClient.Builder().addNetworkInterceptor(ServerHeadersInterceptor(unscoped)).build()
            server.enqueue(MockResponse().setBody("ok"))
            http.newCall(Request.Builder().url(server.url("/Items")).build()).execute().close()
            assertNull(server.takeRequest(2, TimeUnit.SECONDS)!!.getHeader(accessSecret.name))
            server.enqueue(MockResponse().setResponseCode(400))
            val done = CountDownLatch(1)
            val socket = OkHttpRemoteSocketFactory(http, unscoped).open(
                "ws://${server.hostName}:${server.port}/socket",
                "MediaBrowser Token=\"t\"",
                socketEvents(done)
            )
            assertTrue(done.await(5, TimeUnit.SECONDS))
            socket.close()
            assertNull(server.takeRequest(2, TimeUnit.SECONDS)!!.getHeader(accessSecret.name))
        }
    }

    /** Finding 3: the upgrade's own headers must not follow a 302 to another host. */
    @Test
    fun webSocketUpgradeRedirectIsNotFollowedWithCustomHeaders() = runBlocking<Unit> {
        val target = MockWebServer()
        val other = MockWebServer()
        val tls = HeaderTestTls()
        tls.secure(target)
        target.start()
        other.start()
        try {
            val targetOrigin = "https://${target.hostName}:${target.port}"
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
            val socket = OkHttpRemoteSocketFactory(tls.okHttp().build(), lookup).open(
                "wss://${target.hostName}:${target.port}/socket",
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

    @Test
    fun staleDiscoveryClickWithBlankAddressNeverUsesDrafts() = withViewModels { models ->
        val tls = HeaderTestTls()
        MockWebServer().use { server ->
            tls.secure(server)
            server.start()
            server.enqueue(publicInfo())
            val prefs = newDataStore()
            val store = ServerHeadersStore(prefs, ServerHeadersCipher { testKey() })
            tls.api(store).use { http ->
                val service = PersistentIdentityService(http, DeviceIdentityStore(prefs), { "Test TV" }, tls::api)
                val vm = ServerViewModel(service, noDiscovery, store)
                models.put("connect", vm)
                vm.addDraftHeader(accessSecret)
                // This callback can outlive the discovery row that supplied the address.
                vm.connectDiscovered(server.url("/").toString())
                withTimeout(8_000) { vm.state.first { it.connected != null || it.error != null } }
                val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
                assertNull(request.getHeader(accessSecret.name))
                assertNull(assertNotNull(vm.consumeConnected()).sealedHeaders)
                assertEquals(listOf(accessSecret.name), vm.state.value.draftHeaderNames)
            }
        }
    }

    @Test
    fun unauthenticatedAttemptCannotChangeAnotherRememberedOriginsHeaders() = runBlocking {
        val prefs = newDataStore()
        val key = testKey()
        val store = ServerHeadersStore(prefs, ServerHeadersCipher { key })
        val accounts = AccountStore(AccountPersistence(prefs, store))
        val owner = account("a", "https://a.example.com")
        val other = account("b", "https://b.example.com")
        val original = accessSecret.copy(value = "original")
        accounts.remember(owner, SignInHeaders(owner.server.url, listOf(original)))
        val draft = SignInHeaders(owner.server.url, listOf(accessSecret))
        val sealed = store.sealSignInHeaders(draft)

        accounts.recordSearch(owner.key, "a film")
        accounts.remember(other)
        assertFailsWith<IllegalArgumentException> { accounts.remember(other, draft) }
        assertEquals(listOf(original), store.headersFor(owner.server.url))
        assertTrue(store.headersFor(other.server.url).isEmpty())
        assertIs<SignInHeaderState.Blocked>(store.signInHeaders(other.server.url, sealed))
        assertEquals(other, accounts.snapshots.value.currentAccount)
    }

    @Test
    fun providerWrappersAreRetryableAndPreserveCiphertext() = runBlocking {
        val prefs = newDataStore()
        val key = testKey()
        val target = account("a", "https://a.example.com")
        val store = ServerHeadersStore(prefs, ServerHeadersCipher { key })
        store.saveForServer(target.server.url, listOf(accessSecret))
        val original = prefs.data.first()[SERVER_HEADERS_PREF]
        for (failure in listOf(
            IllegalBlockSizeException().apply { initCause(ProviderException("operation invalidated")) },
            UnrecoverableKeyException().apply { initCause(ProviderException("system temporarily unavailable")) },
            IllegalArgumentException("provider rejected initialization"),
            ProviderException("temporary outage")
        )) {
            val retryable = ServerHeadersStore(prefs, ServerHeadersCipher { throw failure })
            retryable.load()
            assertEquals(HeaderProblem.RETRY, retryable.problems.first()[target.server.url])
            assertEquals(original, prefs.data.first()[SERVER_HEADERS_PREF], failure.javaClass.simpleName)
        }
    }

    @Test
    fun legacyMissingKeyResultPreservesCiphertextUntilCompleteExplicitReentry() = runBlocking {
        val prefs = newDataStore()
        val originalKey = testKey()
        val target = account("a", "https://a.example.com")
        val original = ServerHeadersStore(prefs, ServerHeadersCipher { originalKey })
        val headers = listOf(accessId, accessSecret)
        AccountStore(AccountPersistence(prefs, original)).remember(target, SignInHeaders(target.server.url, headers))
        val sealed = original.sealSignInHeaders(SignInHeaders(target.server.url, headers))
        val originalCiphertext = prefs.data.first()[SERVER_HEADERS_PREF]
        val replacementKey = testKey()
        val unavailableReads = AtomicInteger(Int.MAX_VALUE)
        val store = ServerHeadersStore(prefs, ServerHeadersCipher { if (unavailableReads.getAndDecrement() > 0) null else replacementKey })
        val accounts = AccountStore(AccountPersistence(prefs, store))

        store.load()
        assertEquals(HeaderProblem.RETRY, store.problems.first()[target.server.url])
        assertEquals(SignInHeaderState.Blocked(HeaderProblem.RETRY), store.signInHeaders(target.server.url, sealed))
        assertFailsWith<HeaderEditException> {
            accounts.remember(target, SignInHeaders(target.server.url, listOf(accessSecret)))
        }
        assertEquals(originalCiphertext, prefs.data.first()[SERVER_HEADERS_PREF])

        val replacement = headers.map { it.copy(value = "${it.value}-updated") }
        unavailableReads.set(1)
        accounts.remember(target, SignInHeaders(target.server.url, replacement))
        assertEquals(replacement, store.headersFor(target.server.url))
        assertTrue(store.problems.first().isEmpty())
    }

    @Test
    fun failedPartialEditsPreserveEveryHeaderAndCanRetryInSameProcess() = runBlocking {
        val prefs = newDataStore()
        val key = testKey()
        val origin = "https://a.example.com"
        val headers = listOf(accessId, accessSecret)
        AccountStore(AccountPersistence(prefs)).remember(account("a", origin))
        ServerHeadersStore(prefs, ServerHeadersCipher { key }).saveForServer(origin, headers)
        val original = prefs.data.first()[SERVER_HEADERS_PREF]
        val failNextRead = java.util.concurrent.atomic.AtomicBoolean(true)
        val store = ServerHeadersStore(
            prefs,
            ServerHeadersCipher {
                if (failNextRead.getAndSet(false)) throw ProviderException("busy")
                key
            }
        )
        store.load()
        failNextRead.set(true)
        assertFailsWith<HeaderEditException> { store.addHeader(origin, accessSecret.copy(value = "updated")) }
        failNextRead.set(true)
        assertFailsWith<HeaderEditException> { store.removeHeader(origin, accessSecret.name) }
        assertEquals(original, prefs.data.first()[SERVER_HEADERS_PREF])

        store.addHeader(origin, accessSecret.copy(value = "updated"))
        assertEquals(listOf(accessId, accessSecret.copy(value = "updated")), store.headersFor(origin))
        assertTrue(store.problems.first().isEmpty())
    }

    @Test
    fun confirmedKeyLossAndLegacyDroppingKeepMissingNamesUntilReentered() = runBlocking {
        val prefs = newDataStore()
        val key = testKey()
        val origin = "https://a.example.com"
        val original = ServerHeadersStore(prefs, ServerHeadersCipher { key })
        AccountStore(AccountPersistence(prefs)).remember(account("a", origin))
        writeLegacy(prefs, ServerHeadersCipher { key }, origin, listOf(accessId, accessSecret.copy(value = "csec 99")))
        original.load()
        assertEquals(listOf(accessId.name), original.headerNames.first()[origin])
        assertEquals(HeaderProblem.NEEDS_REENTRY, original.problems.first()[origin])

        val newKey = testKey()
        val store = ServerHeadersStore(prefs, ServerHeadersCipher { newKey })
        store.load()
        assertEquals("", decodeSavedServerHeaders(prefs.data.first()).getValue(origin).encryptedValues)
        assertEquals(HeaderProblem.NEEDS_REENTRY, store.problems.first()[origin])
        store.addHeader(origin, accessSecret)
        assertEquals(HeaderProblem.NEEDS_REENTRY, store.problems.first()[origin])

        val restarted = ServerHeadersStore(prefs, ServerHeadersCipher { newKey })
        restarted.load()
        assertEquals(HeaderProblem.NEEDS_REENTRY, restarted.problems.first()[origin])
        restarted.addHeader(origin, accessId)
        assertEquals(null, restarted.problems.first()[origin])
        assertTrue(restarted.headersFor(origin).containsAll(listOf(accessId, accessSecret)))
    }

    @Test
    fun inFlightHydrationCannotPublishAnOlderVersionAfterSignIn() = runBlocking {
        val prefs = newDataStore()
        val key = testKey()
        val account = account("a", "https://a.example.com")
        val origin = account.server.url
        val old = accessSecret.copy(value = "original")
        ServerHeadersStore(prefs, ServerHeadersCipher { key }).saveForServer(origin, listOf(old))
        val loading = CountDownLatch(1)
        val release = CountDownLatch(1)
        val keyCalls = AtomicInteger()
        val store = ServerHeadersStore(
            prefs,
            ServerHeadersCipher {
                if (keyCalls.incrementAndGet() == 1) {
                    loading.countDown()
                    check(release.await(8, TimeUnit.SECONDS))
                }
                key
            }
        )
        val accounts = AccountStore(AccountPersistence(prefs, store))
        val hydration = async(Dispatchers.IO) { store.load() }
        try {
            assertTrue(loading.await(5, TimeUnit.SECONDS))
            val write = async(Dispatchers.IO) { accounts.remember(account, SignInHeaders(origin, listOf(accessSecret))) }
            assertNull(
                withTimeoutOrNull(200) {
                    write.await()
                    true
                },
                "account write must wait for hydration's writer lock"
            )
            release.countDown()
            hydration.await()
            write.await()
            assertEquals(listOf(accessSecret), store.headersFor(origin))
            assertEquals(listOf(accessSecret), ServerHeadersStore(prefs, ServerHeadersCipher { key }).headersFor(origin))
        } finally {
            release.countDown()
        }
    }

    @Test
    fun passwordAlreadyAuthorizedStillCommitsHeadersAfterLoginViewModelClears() = withViewModels { models ->
        val tls = HeaderTestTls()
        MockWebServer().use { server ->
            tls.secure(server)
            server.start()
            server.enqueue(MockResponse().setBody("[]"))
            server.enqueue(MockResponse().setBody("false"))
            server.enqueue(authenticated())
            val prefs = newDataStore()
            val key = testKey()
            val store = ServerHeadersStore(prefs, ServerHeadersCipher { key })
            val endpoint = server.url("/").toString().trimEnd('/')
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val persistence = AccountPersistence(prefs, store)
            val accounts = AccountStore(object : TextPersistence by persistence {
                override suspend fun writeSignIn(value: String, headers: SignInHeaders?) {
                    entered.complete(Unit)
                    release.await()
                    persistence.writeSignIn(value, headers)
                }
            })
            tls.api(store).use { http ->
                val service = PersistentIdentityService(http, DeviceIdentityStore(prefs), { "Test TV" }, tls::api)
                val handle = SavedStateHandle(
                    mapOf(
                        SIGN_IN_HEADERS to store.sealSignInHeaders(SignInHeaders(endpoint, listOf(accessSecret)))
                    )
                )
                val vm = LoginViewModel(account("srv1", endpoint).server, service, accounts, store, handle)
                models.put("login", vm)
                try {
                    withTimeout(8_000) { vm.state.first { !it.loading } }
                    vm.username("Viewer")
                    vm.password("password")
                    vm.signIn()
                    withTimeout(8_000) { entered.await() }
                    models.clear()
                } finally {
                    release.complete(Unit)
                }
                withTimeout(8_000) { accounts.snapshots.first { it.currentAccount != null } }
                assertEquals(listOf(accessSecret), ServerHeadersStore(prefs, ServerHeadersCipher { key }).headersFor(endpoint))
                assertEquals(accessSecret.value, List(3) { server.takeRequest(2, TimeUnit.SECONDS) }.last()?.getHeader(accessSecret.name))
            }
        }
    }

    @Test
    fun encryptedAttemptRestoresForQuickConnectAndIsConsumedOnlyAfterCommit() = withViewModels { models ->
        val tls = HeaderTestTls()
        MockWebServer().use { server ->
            tls.secure(server)
            server.start()
            val prefs = newDataStore()
            val key = testKey()
            val store = ServerHeadersStore(prefs, ServerHeadersCipher { key })
            val headers = listOf(accessId, accessSecret)
            val endpoint = server.url("/").toString().trimEnd('/')
            tls.api(store).use { http ->
                val service = PersistentIdentityService(http, DeviceIdentityStore(prefs), { "Test TV" }, tls::api)
                val connect = ServerViewModel(service, noDiscovery, store)
                models.put("connect", connect)
                headers.forEach(connect::addDraftHeader)
                connect.address(endpoint)
                server.enqueue(publicInfo())
                connect.connect()
                withTimeout(8_000) { connect.state.first { it.connected != null || it.error != null } }
                val handoff = assertNotNull(connect.consumeConnected())
                assertEquals(endpoint, handoff.server.url)
                assertEquals(accessSecret.value, server.takeRequest(2, TimeUnit.SECONDS)?.getHeader(accessSecret.name))
                assertTrue(store.headersFor(endpoint).isEmpty(), "probe-private headers never enter the shared client")
                assertFalse(assertNotNull(handoff.sealedHeaders).contains(accessSecret.value))

                val restored = ServerHeadersStore(prefs, ServerHeadersCipher { key })
                val saved = SavedStateHandle(mapOf(SIGN_IN_HEADERS to handoff.sealedHeaders))
                val wrongKey = testKey()
                val lost = ServerHeadersStore(prefs, ServerHeadersCipher { wrongKey })
                val lostAttempt = assertIs<SignInHeaderState.Blocked>(lost.signInHeaders(endpoint, handoff.sealedHeaders))
                assertEquals(HeaderProblem.NEEDS_REENTRY, lostAttempt.reason)
                val retrying = ServerHeadersStore(prefs, ServerHeadersCipher { throw ProviderException("busy") })
                val retryable = assertIs<SignInHeaderState.Blocked>(retrying.signInHeaders(endpoint, handoff.sealedHeaders))
                assertEquals(HeaderProblem.RETRY, retryable.reason)
                assertEquals(handoff.sealedHeaders, saved.get<String>(SIGN_IN_HEADERS))

                val accounts = AccountStore(AccountPersistence(prefs, restored))
                val quick = QuickConnectViewModel(handoff.server, service, accounts, saved, restored)
                models.put("quick", quick)
                server.enqueue(MockResponse().setBody("true"))
                server.enqueue(MockResponse().setBody("""{"Code":"123456","Secret":"qc-sec","Authenticated":false}"""))
                server.enqueue(MockResponse().setBody("""{"Code":"123456","Secret":"qc-sec","Authenticated":true}"""))
                server.enqueue(authenticated())
                quick.start()
                val result = withTimeout(12_000) { quick.state.first { it.signedIn || it.error != null } }
                assertTrue(result.signedIn, result.error)
                repeat(4) {
                    val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
                    assertEquals(accessId.value, request.getHeader(accessId.name), request.path)
                    assertEquals(accessSecret.value, request.getHeader(accessSecret.name), request.path)
                }
                assertNull(saved.get<String>(SIGN_IN_HEADERS))
                assertEquals(headers, ServerHeadersStore(prefs, ServerHeadersCipher { key }).headersFor(endpoint))
            }
        }
    }

    @Test
    fun coldKeystoreOutageBlocksTheWireAndHomeKeepsItsSessionThenRecovers() = withViewModels { models ->
        val tls = HeaderTestTls()
        MockWebServer().use { server ->
            tls.secure(server)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (request.getHeader(accessSecret.name) == accessSecret.value) {
                        MockResponse().setBody("""{"Id":"u1","Name":"Verified"}""")
                    } else {
                        MockResponse().setResponseCode(401)
                    }
            }
            server.start()
            val target = account("srv1", server.url("/").toString().trimEnd('/'))
            val prefs = newDataStore()
            val key = testKey()
            AccountStore(AccountPersistence(prefs)).remember(target)
            writeLegacy(prefs, ServerHeadersCipher { key }, target.server.url, listOf(accessSecret))
            val unavailable = AtomicBoolean(true)
            val reads = AtomicInteger()
            val store = ServerHeadersStore(
                prefs,
                ServerHeadersCipher {
                    reads.incrementAndGet()
                    if (unavailable.get()) throw ProviderException("keystore busy")
                    key
                }
            )
            val accounts = AccountStore(AccountPersistence(prefs, store))
            accounts.load()
            store.load()
            tls.api(store).use { http ->
                val service = PersistentIdentityService(http, DeviceIdentityStore(prefs), { "Test TV" }, tls::api)
                val home = HomeViewModel(target, service, accounts)
                models.put("home", home)
                withTimeout(8_000) { home.state.first { it.error != null } }
                assertEquals(0, server.requestCount, "the proxy must never receive a headerless request")
                assertEquals(target.key, accounts.snapshots.value.currentAccount?.key)
                unavailable.set(false)
                withTimeout(5_000) { store.problems.first { it.isEmpty() } }
                home.verify()
                withTimeout(8_000) { home.state.first { it.account.user.name == "Verified" } }
                assertEquals(1, server.requestCount)
                assertTrue(reads.get() in 2..4)
            }
        }
    }

    @Test
    fun unreadablePreferencesBlockColdRequestsUntilTheStoreCanBeRead() = runBlocking<Unit> {
        val prefs = newDataStore()
        val origin = "https://a.example.com"
        val key = testKey()
        writeLegacy(prefs, ServerHeadersCipher { key }, origin, listOf(accessSecret))
        val unavailable = AtomicBoolean(true)
        val blockedPreferences = object : DataStore<Preferences> by prefs {
            override val data = flow {
                if (unavailable.get()) throw IOException("preferences temporarily unavailable")
                emitAll(prefs.data)
            }
        }
        val store = ServerHeadersStore(blockedPreferences, ServerHeadersCipher { key })
        assertEquals(HeaderProblem.RETRY, assertFailsWith<HeaderRequestBlocked> { store.headersFor(origin) }.problem)
        assertEquals(HeaderProblem.RETRY, store.issues.first().forRequest(origin))
        unavailable.set(false)
        withTimeout(5_000) { store.issues.first { !it.unavailable } }
        assertEquals(listOf(accessSecret), store.headersFor(origin))
    }

    @Test
    fun unavailableOriginsShareOneBoundedRetryScheduleAndManualReloadRestartsIt() = runBlocking<Unit> {
        val prefs = newDataStore()
        val key = testKey()
        val origin = "https://protected.example.test"
        writeLegacy(prefs, ServerHeadersCipher { key }, origin, listOf(accessSecret))
        val calls = AtomicInteger()
        val unavailable = AtomicBoolean(true)
        val store = ServerHeadersStore(
            prefs,
            ServerHeadersCipher {
                calls.incrementAndGet()
                if (unavailable.get()) throw ProviderException("keystore busy")
                key
            }
        )
        store.load()
        withTimeout(6_000) {
            while (calls.get() < 4) delay(20)
        }
        repeat(20) { assertFailsWith<HeaderRequestBlocked> { store.headersFor(origin) } }
        delay(300)
        assertEquals(4, calls.get())
        unavailable.set(false)
        store.load()
        assertEquals(listOf(accessSecret), store.headersFor(origin))
    }

    @Test
    fun android11CanaryProvesAbsentAliasButAnEmptyListingPreservesCiphertext() = runBlocking<Unit> {
        val prefs = newDataStore()
        val origin = "https://a.example.com"
        val original = testKey()
        writeLegacy(prefs, ServerHeadersCipher { original }, origin, listOf(accessId, accessSecret))
        val stored = prefs.data.first()[SERVER_HEADERS_PREF]
        var canRead = false
        var canaryCreated = false
        val store = ServerHeadersStore(
            prefs,
            ServerHeadersCipher(
                legacyKeyMissing = { alias ->
                    proveLegacyAliasMissing(
                        alias,
                        { if (canRead && canaryCreated) listOf("pictureshow.server_headers.probe") else emptyList() },
                        { canaryCreated = true }
                    )
                },
                key = { null }
            )
        )

        store.load()
        assertEquals(HeaderProblem.RETRY, store.problems.first()[origin])
        assertEquals(stored, prefs.data.first()[SERVER_HEADERS_PREF])
        canRead = true
        store.load()
        assertEquals(HeaderProblem.NEEDS_REENTRY, store.problems.first()[origin])
        assertEquals(setOf(accessId.name, accessSecret.name), store.savedNames.first().getValue(origin).missing)
    }

    @Test
    fun legacyHttpHeadersCanBeRemovedAndNeverBlockRememberedSignIn() = runBlocking<Unit> {
        val prefs = newDataStore()
        val key = testKey()
        val origin = "http://legacy.example.test:8096"
        val cipher = ServerHeadersCipher { key }
        AccountStore(AccountPersistence(prefs)).remember(account("a", origin))
        writeLegacy(prefs, cipher, origin, listOf(accessSecret))
        prefs.edit { it[SERVER_HEADERS_REENTRY_PREF] = setOf(origin) }
        val store = ServerHeadersStore(prefs, cipher)
        store.load()
        assertEquals(HeaderProblem.HTTPS_REQUIRED, store.problems.first()[origin])
        assertEquals(listOf(accessSecret.name), store.headerNames.first()[origin])
        assertEquals(SignInHeaderState.Ready(null), store.signInHeaders(origin, null))
        assertTrue(store.headersFor(origin).isEmpty())
        assertTrue(decodeReentryOrigins(prefs.data.first()).isEmpty())
        store.removeHeader(origin, accessSecret.name.lowercase())
        assertTrue(store.headerNames.first().isEmpty())
        assertTrue(store.problems.first().isEmpty())
        assertNull(prefs.data.first()[SERVER_HEADERS_PREF])
    }

    @Test
    fun removingOneMissingNameKeepsReadableHeadersAndUnblocksRequests() = runBlocking<Unit> {
        val prefs = newDataStore()
        val origin = "https://a.example.com"
        val key = testKey()
        val cipher = ServerHeadersCipher { key }
        AccountStore(AccountPersistence(prefs)).remember(account("a", origin))
        writeLegacy(prefs, cipher, origin, listOf(accessId, accessSecret.copy(value = "old value")))
        val store = ServerHeadersStore(prefs, cipher)
        store.load()
        assertEquals(setOf(accessSecret.name), store.savedNames.first().getValue(origin).missing)
        store.removeHeader(origin, accessSecret.name.lowercase())
        assertTrue(store.problems.first().isEmpty())
        assertEquals(listOf(accessId), store.headersFor(origin))
        val reloaded = ServerHeadersStore(prefs, cipher)
        assertEquals(listOf(accessId), reloaded.headersFor(origin))
        assertTrue(reloaded.savedNames.first().getValue(origin).missing.isEmpty())
    }

    @Test
    fun legacyIpv6EntriesUseTheirOriginalAadButTheCanonicalWireOrigin() = runBlocking<Unit> {
        val prefs = newDataStore()
        val cipher = ServerHeadersCipher { testKeyForLegacyOrigin }
        val old = "https://[2001:0db8:0:0:0:0:0:1]:8443"
        val canonical = "https://[2001:db8::1]:8443"
        val store = ServerHeadersStore(prefs, cipher)
        val accounts = AccountStore(AccountPersistence(prefs, store))
        accounts.remember(account("a", canonical))
        writeLegacy(prefs, cipher, old, listOf(accessSecret))
        store.load()
        assertEquals(listOf(accessSecret), store.headersFor("$canonical/Items"))
        accounts.remember(account("a", canonical))
        assertEquals(listOf(accessSecret), ServerHeadersStore(prefs, cipher).headersFor(canonical))
    }

    @Test
    fun webSocketReadsCustomHeadersOffTheCallerThread() = withViewModels {
        val main = Thread.currentThread()
        val tls = HeaderTestTls()
        MockWebServer().use { server ->
            tls.secure(server)
            server.start()
            server.enqueue(MockResponse().setResponseCode(400))
            val lookupThread = CompletableDeferred<Thread>()
            val lookup = ServerHeadersLookup {
                lookupThread.complete(Thread.currentThread())
                listOf(accessSecret)
            }
            val closed = CountDownLatch(1)
            val socket = OkHttpRemoteSocketFactory(tls.okHttp().build(), lookup).open(
                "wss://${server.hostName}:${server.port}/socket",
                "MediaBrowser Token=\"t\"",
                socketEvents(closed)
            )
            try {
                assertTrue(lookupThread.await() !== main)
                assertEquals(accessSecret.value, server.takeRequest(2, TimeUnit.SECONDS)?.getHeader(accessSecret.name))
            } finally {
                socket.close()
            }
        }
    }

    @Test
    fun partialDraftsCannotReachPasswordOrQuickConnectAuthentication() = withViewModels { models ->
        val tls = HeaderTestTls()
        MockWebServer().use { server ->
            tls.secure(server)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = MockResponse().setBody("[]")
            }
            server.start()
            val target = account("srv1", server.url("/").toString().trimEnd('/'))
            val origin = target.server.url
            val prefs = newDataStore()
            val key = testKey()
            val cipher = ServerHeadersCipher { key }
            val store = ServerHeadersStore(prefs, cipher)
            val accounts = AccountStore(AccountPersistence(prefs, store))
            accounts.remember(target)
            writeLegacy(prefs, ServerHeadersCipher { testKeyForLegacyOrigin }, origin, listOf(accessId, accessSecret))
            store.load()
            val sealed = store.sealSignInHeaders(SignInHeaders(origin, listOf(accessSecret)))
            tls.api(store).use { http ->
                val service = PersistentIdentityService(http, DeviceIdentityStore(prefs), { "Test TV" }, tls::api)
                val handle = SavedStateHandle(mapOf(SIGN_IN_HEADERS to sealed))
                val login = LoginViewModel(target.server, service, accounts, store, handle)
                models.put("login", login)
                withTimeout(8_000) { login.state.first { !it.loading } }
                assertEquals(0, server.requestCount, "partial drafts must be rejected before any sign-in request")
                login.username("Viewer")
                login.password("password")
                login.signIn()
                val password = withTimeout(8_000) { login.state.first { it.error != null } }
                assertEquals(HeaderProblem.NEEDS_REENTRY.message, password.error)
                assertEquals("password", password.password)
                val quick = QuickConnectViewModel(target.server, service, accounts, handle, store)
                models.put("quick", quick)
                quick.start()
                assertEquals(HeaderProblem.NEEDS_REENTRY.message, withTimeout(8_000) { quick.state.first { it.error != null } }.error)
                assertEquals(0, server.requestCount)
                assertEquals(sealed, handle.get<String>(SIGN_IN_HEADERS))
            }
        }
    }

    @Test
    fun malformedIpv6WithDraftsShowsInvalidAddressAndKeepsTheDraft() = withViewModels { models ->
        val prefs = newDataStore()
        val store = ServerHeadersStore(prefs)
        createApiHttpClient(store).use { http ->
            val service = PersistentIdentityService(http, DeviceIdentityStore(prefs), { "Test TV" })
            val connect = ServerViewModel(service, noDiscovery, store)
            models.put("connect", connect)
            connect.addDraftHeader(accessSecret)
            for (address in listOf("[2001:db8::1::2]", "[1:2:3:4:5:6:7:8:9]", "[a:b]", "http://[a:b]")) {
                connect.address(address)
                connect.connect()
                assertEquals(app.pictureshow.core.ADDRESS_HELP, connect.state.value.error, address)
                assertEquals(listOf(accessSecret.name), connect.state.value.draftHeaderNames)
                assertNull(connect.consumeConnected())
            }
        }
    }

    @Test
    fun connectReloadsSavedHeadersAfterTheAutomaticRetryBudgetEnds() = withViewModels { models ->
        val tls = HeaderTestTls()
        MockWebServer().use { server ->
            tls.secure(server)
            server.start()
            val endpoint = server.url("/").toString().trimEnd('/')
            val prefs = newDataStore()
            val key = testKey()
            writeLegacy(prefs, ServerHeadersCipher { key }, endpoint, listOf(accessSecret))
            val unavailable = AtomicBoolean(true)
            val reads = AtomicInteger()
            val blockedPreferences = object : DataStore<Preferences> by prefs {
                override val data = flow {
                    reads.incrementAndGet()
                    if (unavailable.get()) throw IOException("preferences temporarily unavailable")
                    emitAll(prefs.data)
                }
            }
            val store = ServerHeadersStore(blockedPreferences, ServerHeadersCipher { key })
            tls.api(store).use { http ->
                val service = PersistentIdentityService(http, DeviceIdentityStore(prefs), { "Test TV" }, tls::api)
                val connect = ServerViewModel(service, noDiscovery, store)
                models.put("connect", connect)
                connect.address(endpoint)
                connect.connect()
                withTimeout(8_000) { connect.state.first { !it.connecting && it.error != null } }
                assertEquals(0, server.requestCount)
                withTimeout(6_000) { while (reads.get() < 4) delay(20) }

                unavailable.set(false)
                server.enqueue(publicInfo())
                connect.connect()
                val result = withTimeout(8_000) { connect.state.dropWhile { !it.connecting }.first { !it.connecting } }
                assertEquals(endpoint, result.connected?.url, result.error)
                assertEquals(accessSecret.value, server.takeRequest(2, TimeUnit.SECONDS)?.getHeader(accessSecret.name))
            }
        }
    }

    @Test
    fun passwordSignInOffersRetryAndReloadsSavedHeadersAfterTheBudgetEnds() = withViewModels { models ->
        val tls = HeaderTestTls()
        MockWebServer().use { server ->
            tls.secure(server)
            server.start()
            val target = account("srv1", server.url("/").toString().trimEnd('/'))
            val prefs = newDataStore()
            val key = testKey()
            writeLegacy(prefs, ServerHeadersCipher { key }, target.server.url, listOf(accessSecret))
            val unavailable = AtomicBoolean(false)
            val failedReads = AtomicInteger()
            val store = ServerHeadersStore(
                prefs,
                ServerHeadersCipher {
                    if (unavailable.get()) {
                        failedReads.incrementAndGet()
                        throw ProviderException("keystore busy")
                    }
                    key
                }
            )
            tls.api(store).use { http ->
                val service = PersistentIdentityService(http, DeviceIdentityStore(prefs), { "Test TV" }, tls::api)
                val accounts = AccountStore(AccountPersistence(prefs, store))
                server.enqueue(MockResponse().setBody("[]"))
                server.enqueue(MockResponse().setBody("false"))
                val login = LoginViewModel(target.server, service, accounts, store)
                models.put("login", login)
                assertFalse(withTimeout(8_000) { login.state.first { !it.loading } }.retryHeaders)
                repeat(2) { assertNotNull(server.takeRequest(2, TimeUnit.SECONDS)) }

                unavailable.set(true)
                store.load()
                login.username("Viewer")
                login.password("password")
                login.signIn()
                val blocked = withTimeout(8_000) { login.state.first { !it.busy && it.error != null } }
                assertEquals(HeaderProblem.RETRY.message, blocked.error)
                assertTrue(blocked.retryHeaders)
                assertEquals("password", blocked.password)
                assertEquals(2, server.requestCount)
                withTimeout(6_000) { while (failedReads.get() < 5) delay(20) }

                unavailable.set(false)
                server.enqueue(authenticated())
                login.signIn()
                val result = withTimeout(8_000) { login.state.dropWhile { !it.busy }.first { !it.busy } }
                assertTrue(result.signedIn, result.error)
                assertEquals(accessSecret.value, server.takeRequest(2, TimeUnit.SECONDS)?.getHeader(accessSecret.name))
            }
        }
    }

    @Test
    fun corruptHeaderJsonBlocksRequestsUntilClear() = runBlocking {
        val prefs = newDataStore()
        val target = account("srv1", "https://a.example.com")
        val store = ServerHeadersStore(prefs)
        val accounts = AccountStore(AccountPersistence(prefs, store))
        accounts.remember(target)
        val corrupt = """{"https://a.example.com":{"names":"""
        prefs.edit { it[SERVER_HEADERS_PREF] = corrupt }

        assertFailsWith<SerializationException> { store.load() }
        assertEquals(HeaderProblem.RETRY, assertFailsWith<HeaderRequestBlocked> { store.headersFor(target.server.url) }.problem)
        assertEquals(corrupt, prefs.data.first()[SERVER_HEADERS_PREF])

        store.clearHeaders(target.server.url)
        assertNull(prefs.data.first()[SERVER_HEADERS_PREF])
        assertEquals(target.key, accounts.load().currentAccount?.key)
        assertTrue(store.headersFor(target.server.url).isEmpty())
    }

    @Test
    fun corruptHeaderJsonCannotBlockSigningOutOrRemovingAServer() = runBlocking {
        val prefs = newDataStore()
        val target = account("srv1", "https://a.example.com")
        val store = ServerHeadersStore(prefs)
        val accounts = AccountStore(AccountPersistence(prefs, store))
        accounts.remember(target)
        suspend fun corruptHeaders() {
            prefs.edit {
                it[SERVER_HEADERS_PREF] = "{broken"
                it[SERVER_HEADERS_REENTRY_PREF] = setOf(target.server.url)
            }
            assertFailsWith<SerializationException> { store.load() }
            assertFailsWith<HeaderRequestBlocked> { store.headersFor(target.server.url) }
        }

        corruptHeaders()
        accounts.signOutKeepingAccount(target.key)
        assertTrue(accounts.snapshots.value.accounts.single().signedOut)
        assertNull(prefs.data.first()[SERVER_HEADERS_PREF])
        assertEquals(HeaderProblem.NEEDS_REENTRY, assertFailsWith<HeaderRequestBlocked> { store.headersFor(target.server.url) }.problem)

        corruptHeaders()
        accounts.removeServer(target.server)
        assertTrue(accounts.load().rememberedServers.isEmpty())
        assertNull(prefs.data.first()[SERVER_HEADERS_PREF])
        assertTrue(decodeReentryOrigins(prefs.data.first()).isEmpty())
        assertTrue(store.headersFor(target.server.url).isEmpty())
    }

    private val testKeyForLegacyOrigin by lazy { testKey() }

    private fun socketEvents(done: CountDownLatch) = object : RemoteSocketEvents {
        override fun opened() = done.countDown()
        override fun message(text: String) = Unit
        override fun closed() = done.countDown()
    }

    private fun account(id: String, url: String) = Account(Server(id, "Proxied", url, "10.11.0"), User("u1", "Viewer"), "token")

    private fun publicInfo() = MockResponse().setBody(
        """{"ProductName":"Jellyfin Server","Id":"srv1","ServerName":"Home","Version":"10.11.0"}"""
    )

    private fun authenticated() = MockResponse().setBody(
        """{"ServerId":"srv1","AccessToken":"token","User":{"Id":"u1","Name":"Viewer"}}"""
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun withViewModels(block: suspend (ViewModelStore) -> Unit) {
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { main ->
            Dispatchers.setMain(main)
            val models = ViewModelStore()
            try {
                runBlocking { withContext(main) { block(models) } }
            } finally {
                runBlocking { withContext(main) { models.clear() } }
                Dispatchers.resetMain()
            }
        }
    }

    private val noDiscovery = object : ServerDiscovery {
        override suspend fun discover(): List<DiscoveredServer> = emptyList()
    }

    private val accessId = CustomHeader("CF-Access-Client-Id", "cid-42")
    private val accessSecret = CustomHeader("CF-Access-Client-Secret", "csec-99")
}
