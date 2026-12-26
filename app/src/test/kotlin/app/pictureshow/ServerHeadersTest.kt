/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.pictureshow.core.Account
import app.pictureshow.core.AccountSnapshot
import app.pictureshow.core.AccountStore
import app.pictureshow.core.CustomHeader
import app.pictureshow.core.JellyfinService
import app.pictureshow.core.Server
import app.pictureshow.core.SignInHeaders
import app.pictureshow.core.User
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import java.io.File
import java.security.ProviderException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.androidx.compose.koinViewModel
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.viewModel
import org.koin.core.parameter.parametersOf
import org.koin.dsl.module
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
        reloaded.writeAccounts(emptySnapshot, null) {}
        assertNull(prefs.data.first()[SERVER_HEADERS_PREF])
        assertTrue(reloaded.headersFor("https://media.example.com/Items").isEmpty())
    }

    @Test
    fun savedHeadersDialogShowsRetryAndNeedsReentry() {
        val prefs = newDataStore()
        val originalKey = testKey()
        val replacementKey = testKey()
        val unavailable = AtomicBoolean(true)
        val server = Server("s1", "Home", "https://media.example.com", "12.0.0")
        val store = ServerHeadersStore(
            prefs,
            ServerHeadersCipher {
                if (unavailable.get()) throw ProviderException("temporary outage")
                replacementKey
            }
        )
        runBlocking {
            AccountStore(AccountPersistence(prefs)).remember(Account(server, User("u1", "Viewer"), "token"))
            val original = ServerHeadersStore(prefs, ServerHeadersCipher { originalKey })
            original.saveForServer(server.url, listOf(CustomHeader("CF-Access-Client-Secret", "secret-val")))
            store.load()
        }
        compose.setContent { SavedServerHeadersDialog(store, server, serverTitle = "Home", tv = true, onDismiss = {}) }
        compose.onNodeWithText(HeaderProblem.RETRY.message).assertIsDisplayed()
        unavailable.set(false)
        compose.onNodeWithText("Try again").performSemanticsAction(SemanticsActions.OnClick)
        runBlocking {
            withTimeout(5_000) { store.problems.first { it[server.url] == HeaderProblem.NEEDS_REENTRY } }
        }
        compose.waitForIdle()
        compose.onNodeWithText(HeaderProblem.NEEDS_REENTRY.message).assertIsDisplayed()
        compose.onNodeWithText("CF-Access-Client-Secret").assertIsDisplayed()
        compose.onNodeWithText("Needs re-entry").assertIsDisplayed()
        compose.onNodeWithText("secret-val").assertDoesNotExist()
        compose.onNodeWithTag("server-headers:remove:CF-Access-Client-Secret").performSemanticsAction(SemanticsActions.OnClick)
        runBlocking { withTimeout(5_000) { store.problems.first { it.isEmpty() } } }
        compose.onNodeWithText("CF-Access-Client-Secret").assertDoesNotExist()
    }

    @Test
    fun clearSavedHeadersConfirmsAndResetsLocalErrorWithoutForgettingTheAccount() {
        val prefs = newDataStore()
        val key = testKey()
        val account = Account(Server("s1", "Home", "https://media.example.com", "12.0.0"), User("u1", "Viewer"), "token")
        val store = ServerHeadersStore(prefs, ServerHeadersCipher { throw ProviderException("busy") })
        runBlocking {
            AccountStore(AccountPersistence(prefs)).remember(account)
            ServerHeadersStore(prefs, ServerHeadersCipher { key }).saveForServer(
                account.server.url,
                listOf(CustomHeader("X-Access", "secret-val"))
            )
            store.load()
        }
        compose.setContent { MaterialTheme { SavedServerHeadersDialog(store, account.server, "Home", tv = true) {} } }
        compose.onNodeWithTag("server-headers:add").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Enter a header name.").assertIsDisplayed()
        fun clickClear() {
            compose.onNodeWithText("Clear saved headers").performSemanticsAction(SemanticsActions.OnClick)
        }
        clickClear()
        compose.onNodeWithText("Clear saved headers?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performSemanticsAction(SemanticsActions.OnClick)
        runBlocking { assertNotNull(prefs.data.first()[SERVER_HEADERS_PREF]) }
        clickClear()
        compose.onNodeWithText("Clear headers").performSemanticsAction(SemanticsActions.OnClick)
        runBlocking {
            withTimeout(5_000) { store.problems.first { it.isEmpty() } }
            assertNull(prefs.data.first()[SERVER_HEADERS_PREF])
            assertEquals(account.key, AccountStore(AccountPersistence(prefs)).load().currentAccount?.key)
            assertTrue(store.headersFor(account.server.url).isEmpty())
        }
        compose.onNodeWithText("Enter a header name.").assertDoesNotExist()
    }

    @Test
    fun homeHeaderProblemOpensRecoveryAndManageProfilesLabelsTheSameState() {
        val prefs = newDataStore()
        val key = testKey()
        val origin = "https://media.example.com"
        val viewer = Account(Server("s1", "Home", origin, "12.0.0"), User("u1", "Viewer"), "token")
        val store = ServerHeadersStore(prefs, ServerHeadersCipher { throw ProviderException("busy") })
        runBlocking {
            ServerHeadersStore(prefs, ServerHeadersCipher { key }).saveForServer(origin, listOf(CustomHeader("X-Access", "secret-val")))
            store.load()
            assertEquals("Custom headers · unavailable", customHeadersLabel(1, store.issues.first().forDialog(origin)))
            assertEquals("Custom headers · needs re-entry", customHeadersLabel(1, HeaderProblem.NEEDS_REENTRY))
        }
        startKoin { modules(module { single { store } }) }
        try {
            compose.setContent {
                MaterialTheme {
                    val recovery = homeHeaderRecovery(viewer.server, "Home", tv = true) {}
                    TouchCatalogHome(
                        CatalogHomeState(loading = false, error = recovery?.message),
                        viewer,
                        {},
                        {},
                        onHeaderSettings = recovery?.open
                    )
                }
            }
            compose.onNodeWithText(HeaderProblem.RETRY.message).assertIsDisplayed()
            compose.onNodeWithText("Custom headers").performSemanticsAction(SemanticsActions.OnClick)
            compose.onNodeWithText("Custom headers for Home").assertIsDisplayed()
        } finally {
            stopKoin()
        }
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
        store.writeAccounts(snapshot, null) {}

        assertEquals(listOf(CustomHeader("X-Keep", "k1")), store.headersFor("https://keep.example.com/System/Info"))
        assertTrue(store.headersFor("https://gone.example.com/System/Info").isEmpty())
    }

    @Test
    fun interceptorSendsHeadersOnlyToMatchingOriginAndNeverAcrossRedirects() = runBlocking<Unit> {
        val targetServer = MockWebServer()
        val otherServer = MockWebServer()
        val tls = HeaderTestTls()
        tls.secure(targetServer)
        tls.secure(otherServer)
        targetServer.start()
        otherServer.start()
        try {
            val targetOrigin = "https://${targetServer.hostName}:${targetServer.port}"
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
            val client = tls.okHttp()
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
                "wss://${targetServer.hostName}:${targetServer.port}/socket",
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

    /** Verifies Koin's LoginViewModel and QuickConnectViewModel definitions bind encrypted staged headers to SavedState. */
    @Test
    fun navigationAndKoinShareOneEncryptedSignInSlot() {
        val prefs = newDataStore()
        val key = testKey()
        val store = ServerHeadersStore(prefs, ServerHeadersCipher { key })
        val server = Server("s1", "Proxied", "https://proxied.example.com", "10.11.0")
        val sealed = store.sealSignInHeaders(SignInHeaders(server.url, listOf(CustomHeader("CF-Access-Client-Secret", "top-secret"))))
        val mockHttp = HttpClient(MockEngine { respond("[]") })
        val service =
            PersistentIdentityService(mockHttp, DeviceIdentityStore(prefs), { "Test TV" }) { HttpClient(MockEngine { respond("[]") }) }
        startKoin {
            modules(
                module {
                    single { store }
                    single { AccountStore(AccountPersistence(prefs, store)) }
                    single<JellyfinService> { service }
                    viewModel { (s: Server, saved: androidx.lifecycle.SavedStateHandle) -> LoginViewModel(s, get(), get(), get(), saved) }
                    viewModel { (s: Server, saved: androidx.lifecycle.SavedStateHandle) ->
                        QuickConnectViewModel(s, get(), get(), saved, get())
                    }
                }
            )
        }
        try {
            var loginEntry: androidx.navigation.NavBackStackEntry? = null
            compose.setContent {
                val nav = rememberNavController()
                NavHost(navController = nav, startDestination = "servers") {
                    composable("servers") { entry ->
                        androidx.compose.runtime.LaunchedEffect(Unit) {
                            val connected = ConnectedServer(server, sealed)
                            nav.navigate("other")
                            navigateToSignIn(nav, entry, connected)
                            assertEquals("other", nav.currentDestination?.route)
                            assertTrue(nav.popBackStack())
                            navigateToSignIn(nav, entry, connected)
                        }
                    }
                    composable("other") {}
                    composable("login?server={server}", listOf(navArgument("server") { type = NavType.StringType })) { entry ->
                        loginEntry = entry
                        val login: LoginViewModel = koinViewModel(parameters = { parametersOf(server, entry.savedStateHandle) })
                        assertEquals(server, login.server)
                        val quick: QuickConnectViewModel = koinViewModel(
                            viewModelStoreOwner = entry,
                            parameters = { parametersOf(server, entry.savedStateHandle) }
                        )
                        assertEquals(server, quick.server)
                    }
                }
            }
            compose.waitForIdle()
            val entry = assertNotNull(loginEntry)
            val provider =
                assertNotNull(entry.savedStateRegistry.getSavedStateProvider("androidx.lifecycle.internal.SavedStateHandlesProvider"))
            val slots = mutableListOf<String>()
            fun collect(bundle: android.os.Bundle) {
                bundle.getString(SIGN_IN_HEADERS)?.let(slots::add)
                bundle.keySet().forEach { key ->
                    @Suppress("DEPRECATION")
                    (bundle.get(key) as? android.os.Bundle)?.let(::collect)
                }
            }
            collect(provider.saveState())
            assertEquals(listOf(sealed), slots)
            assertFalse(slots.single().contains("top-secret"))
        } finally {
            mockHttp.close()
            stopKoin()
        }
    }
}
