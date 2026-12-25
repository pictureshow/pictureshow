/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.printToString
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.CatalogService
import app.pictureshow.core.ClientResult
import app.pictureshow.core.DiscoveredServer
import app.pictureshow.core.ItemPage
import app.pictureshow.core.JellyfinService
import app.pictureshow.core.MediaItem
import app.pictureshow.core.QuickConnectState
import app.pictureshow.core.Server
import app.pictureshow.core.ServerDiscovery
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** Actual sign-in graph, Koin ViewModels, account persistence signals and delayed production home loading. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class SignInFocusTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val server = Server("server", "Screen room", "https://media.example.test", "12.0.0")
    private val account = Account(server, User("sam", "Sam"), "fake-token")
    private val other = account.copy(user = User("robin", "Robin"))
    private val library = MediaItem("library", "Invented Library", "CollectionFolder", isFolder = true)
    private val homeReady = CompletableDeferred<Unit>()
    private val quickAuthorized = CompletableDeferred<Account>()
    private val discovered = CompletableDeferred<List<DiscoveredServer>>()
    private val catalogUsers = mutableListOf<String>()
    private val serviceEvents = mutableListOf<String>()
    private var probeResult: ClientResult<Server> = ClientResult.Success(server)
    private var probeReady: CompletableDeferred<Unit>? = null
    private var quickOffered = true
    private var publicUsers = emptyList<User>()
    private var signedIn: Pair<String, String>? = null
    private var gatedUser = account.user.id
    private var savedAccounts: String? = null
    private val persistence = object : TextPersistence {
        override suspend fun read() = savedAccounts
        override suspend fun write(value: String) {
            savedAccounts = value
        }
    }
    private val accounts = AccountStore(persistence)
    private var koinStarted = false

    @After
    fun tearDown() {
        compose.mainClock.autoAdvance = true
        compose.runOnIdle { compose.activity.viewModelStore.clear() }
        if (koinStarted) stopKoin()
    }

    private val recreationContent: @androidx.compose.runtime.Composable () -> Unit = {
        MaterialTheme(colorScheme = darkColorScheme()) { Pictureshow() }
    }

    private fun launch(forRecreation: Boolean = false) {
        val catalog = object : CatalogService by CatalogModelsTest.FakeCatalog() {
            override suspend fun views(account: Account): ClientResult<ItemPage> {
                catalogUsers += account.user.id
                if (account.user.id == gatedUser) homeReady.await()
                return ClientResult.Success(ItemPage(listOf(library)))
            }
        }
        val service = object : JellyfinService {
            override suspend fun probe(address: String): ClientResult<Server> {
                serviceEvents += "probe"
                probeReady?.await()
                return probeResult
            }
            override suspend fun publicUsers(server: Server) = ClientResult.Success(publicUsers)
            override suspend fun quickConnectEnabled(server: Server) = ClientResult.Success(quickOffered)
            override suspend fun authenticate(server: Server, username: String, password: String): ClientResult<Account> {
                signedIn = username to password
                return ClientResult.Success(account)
            }
            override fun quickConnect(server: Server): Flow<QuickConnectState> = flow {
                serviceEvents += "quick:start"
                emit(QuickConnectState.Code("123456"))
                serviceEvents += "quick:code-emitted"
                val authorized = quickAuthorized.await()
                serviceEvents += "quick:authorization-released"
                emit(QuickConnectState.Authorized(authorized))
                awaitCancellation()
            }
            override suspend fun me(account: Account) = ClientResult.Success(account.user)
            override suspend fun logout(account: Account) = ClientResult.Success(Unit)
        }
        startKoin {
            modules(
                module {
                    syncPlayFixture()
                    single { inertRemoteTarget() }
                    single { inertMusicHost(get()) }
                    single { inertRemoteController() }
                    single { inertPlaybackPreferences() }
                    single { accounts }
                    single<JellyfinService> { service }
                    single<CatalogService> { catalog }
                    single<ServerDiscovery> {
                        object : ServerDiscovery {
                            override suspend fun discover() = discovered.await()
                        }
                    }
                    viewModel { SessionViewModel(get(), get()) }
                    viewModel { ServerViewModel(get(), get()) }
                    viewModel { (server: Server) -> LoginViewModel(server, get(), get()) }
                    viewModel { (server: Server) -> QuickConnectViewModel(server, get(), get()) }
                    viewModel { AccountsViewModel(get()) }
                    viewModel { (account: Account) -> HomeViewModel(account, get(), get()) }
                    viewModel { (account: Account, session: CatalogSession) -> CatalogHomeViewModel(account, session) }
                }
            )
        }
        koinStarted = true
        if (forRecreation) {
            compose.setContent(recreationContent)
        } else {
            compose.setContent { MaterialTheme(colorScheme = darkColorScheme()) { Pictureshow() } }
        }
        compose.waitForIdle()
    }

    private fun key(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun waitFor(description: String, condition: () -> Boolean) {
        try {
            compose.waitUntil(timeoutMillis = 5_000, condition = condition)
        } catch (failure: Throwable) {
            val tree = runCatching { compose.onRoot(useUnmergedTree = true).printToString() }
                .getOrElse { "Could not collect tree: ${it.message}" }
            throw AssertionError(
                "Waiting for $description failed.\n" +
                    "accounts=${accounts.snapshots.value}\n" +
                    "catalogUsers=$catalogUsers; serviceEvents=$serviceEvents; " +
                    "homeReleased=${homeReady.isCompleted}; quickReleased=${quickAuthorized.isCompleted}; " +
                    "activityLifecycle=${compose.activity.lifecycle.currentState}; clockMs=${compose.mainClock.currentTime}\n$tree",
                failure
            )
        }
    }

    private fun waitForProfile(name: String) {
        waitFor("exactly one profile '$name'") { compose.onAllNodesWithContentDescription(name).fetchSemanticsNodes().size == 1 }
    }

    private fun waitForText(text: String) {
        waitFor("exactly one text node '$text'") { compose.onAllNodesWithText(text).fetchSemanticsNodes().size == 1 }
    }

    private fun assertFirstHomeCardAfterDelayedLoad(expectedUser: String = account.user.id) {
        // The focused profile row can scroll the lazy header out of composition. Identify this destination
        // by its root and the real gated request, rather than requiring offscreen loading-label semantics.
        waitFor("home and suspended catalog for $expectedUser") {
            expectedUser in catalogUsers && compose.onAllNodesWithTag("home").fetchSemanticsNodes().size == 1
        }
        compose.runOnIdle { assertFalse(homeReady.isCompleted) }
        // Finish the navigation transition while the external catalog request remains suspended.
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onNodeWithTag("home").assertExists()
        // Android can automatically focus the only attached target as navigation replaces the sign-in screen.
        // This is not a D-pad choice. Reproduce it deterministically while the real catalog request is suspended.
        compose.onNodeWithTag("home:switch-user").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithTag("home:switch-user").assertIsFocused()
        compose.runOnIdle { homeReady.complete(Unit) }
        waitFor("first home library card focus for $expectedUser") {
            compose.onAllNodesWithTag("home:libraries:library").fetchSemanticsNodes().singleOrNull()
                ?.config?.getOrNull(SemanticsProperties.Focused) == true
        }
        compose.onNodeWithTag("home:libraries:library").assertIsFocused()
    }

    @Test
    fun backgroundServerRenameReachesExistingHomeChooserAndPersistenceWithoutBlockingHome() {
        val renamed = server.copy(name = "Renamed Cinema", version = "12.1.0")
        probeResult = ClientResult.Success(renamed)
        probeReady = CompletableDeferred()
        runBlocking {
            accounts.remember(other)
            accounts.remember(account)
        }
        homeReady.complete(Unit)
        launch()
        waitForText("Sam")
        compose.onNodeWithTag("home:libraries:library").assertIsFocused()
        // The public-info request is still suspended, but the saved account and home are usable.
        assertFalse(probeReady!!.isCompleted)
        compose.runOnIdle { probeReady!!.complete(Unit) }
        // Home's rail names the viewer only; the rename reaches the account menu and the store.
        waitFor("the renamed server in the account store") {
            accounts.snapshots.value.accounts.all { it.server.name == "Renamed Cinema" }
        }
        compose.onNodeWithTag("home:libraries:library").assertIsFocused()
        val expected = listOf(other.copy(server = renamed), account.copy(server = renamed))
        assertEquals(expected, accounts.snapshots.value.accounts)
        assertEquals(account.key, accounts.snapshots.value.currentKey)
        assertEquals(expected, runBlocking { AccountStore(persistence).load() }.accounts)
        compose.switchUser()
        waitForProfile("Sam on Renamed Cinema")
        waitForProfile("Robin on Renamed Cinema")
        compose.onNodeWithText("Switch server").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        key(Key.DirectionCenter)
        waitForText("Renamed Cinema")
    }

    /** The code comes first (AUTH-04); these start from the form behind it. */
    private fun usePassword() {
        waitForText("123 456")
        compose.onNodeWithText("Use a password").performSemanticsAction(SemanticsActions.OnClick) { it() }
        waitForText("Sign in to Screen room")
        compose.waitForIdle()
    }

    @Test
    fun remoteUpDownTraversesBothLoginFieldsAndEverySignInOption() {
        publicUsers = listOf(User("guest1", "Guest one"), User("guest2", "Guest two"))
        runBlocking { accounts.remember(account.copy(accessToken = "", expired = true)) }
        launch()
        usePassword()
        waitForText("Guest two")
        compose.onNodeWithContentDescription("Password").assertIsFocused()
        key(Key.DirectionDown)
        compose.onNodeWithText("Sign in").assertIsFocused()
        key(Key.DirectionRight)
        compose.onNodeWithText("Use a code").assertIsFocused()
        key(Key.DirectionLeft)
        compose.onNodeWithText("Sign in").assertIsFocused()
        key(Key.DirectionUp)
        compose.onNodeWithContentDescription("Password").assertIsFocused()
        key(Key.DirectionUp)
        compose.onNodeWithContentDescription("Username").assertIsFocused()
        // Whom the server names stand beside the form; picking one fills the name.
        key(Key.DirectionRight)
        compose.onNodeWithText("Guest one").assertIsFocused()
        key(Key.DirectionDown)
        compose.onNodeWithText("Guest two").assertIsFocused()
        key(Key.DirectionLeft)
        compose.onNode(androidx.compose.ui.test.isFocused()).assertExists()
        compose.onNodeWithContentDescription("Username").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        key(Key.DirectionUp)
        compose.onNodeWithText("Your session ended. Sign in again.").onParent().assertIsFocused()
        // A boundary Up must not trap subsequent Down or clear the username.
        key(Key.DirectionUp)
        key(Key.DirectionDown)
        compose.onNodeWithContentDescription("Username").assertIsFocused()
        assertEquals(null, signedIn)
    }

    @Test
    fun usernameDoneAdvancesToPasswordAndHiddenKeyboardArrowsStillLeaveEditedFields() {
        runBlocking { accounts.remember(account.copy(accessToken = "", expired = true)) }
        launch()
        usePassword()
        key(Key.DirectionUp)
        key(Key.DirectionCenter)
        compose.onNodeWithContentDescription("Username").performTextInput("suffix")
        compose.onNodeWithContentDescription("Username").performImeAction()
        compose.onNodeWithContentDescription("Password").assertIsFocused()
        key(Key.DirectionCenter)
        compose.onNodeWithContentDescription("Password").performTextInput("invented-password")
        // Robolectric has no visible IME. The editing flag remains true, just as after Back hides it on TV.
        key(Key.DirectionUp)
        compose.onNodeWithContentDescription("Username").assertIsFocused()
        key(Key.DirectionDown)
        compose.onNodeWithContentDescription("Password").assertIsFocused()
        key(Key.DirectionDown)
        compose.onNodeWithText("Sign in").assertIsFocused()
        assertEquals(null, signedIn)
    }

    @Test
    fun typeAnAddressOpensTheFieldReadyToTypeAndDoneConnects() {
        launch()
        compose.onNodeWithText("Type an address").assertIsFocused()
        compose.onNodeWithContentDescription("Server address").assertDoesNotExist()
        key(Key.DirectionCenter)
        compose.onNodeWithContentDescription("Server address").assertIsFocused().performTextInput(server.url)
        key(Key.DirectionDown)
        compose.onNodeWithText("Connect").assertIsFocused()
        key(Key.DirectionUp)
        compose.onNodeWithContentDescription("Server address").assertIsFocused()
        // Back puts the remote on the button it came from.
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText("Type an address").assertIsFocused()
        key(Key.DirectionCenter)
        compose.onNodeWithContentDescription("Server address").performImeAction()
        waitForText("123 456")
    }

    private fun connectAsANewViewer() {
        launch()
        key(Key.DirectionCenter)
        compose.onNodeWithContentDescription("Server address").performTextInput(server.url)
        compose.onNodeWithContentDescription("Server address").performImeAction()
        compose.waitForIdle()
    }

    /** AUTH-04: a new viewer needn't type a password with a remote. */
    @Test
    fun aNewViewerLandsOnTheCodeAndCanStillUseAPassword() {
        connectAsANewViewer()
        waitForText("123 456")
        compose.onNodeWithText("Use a password").assertIsFocused()
        key(Key.DirectionCenter)
        waitForText("Sign in to Screen room")
        compose.onNodeWithContentDescription("Username").assertIsFocused()
        // The form stays where the viewer asked for it, and the code is beside Sign in with the same attempt.
        repeat(2) { key(Key.DirectionDown) }
        key(Key.DirectionRight)
        compose.onNodeWithText("Use a code").assertIsFocused()
        key(Key.DirectionCenter)
        waitForText("123 456")
        compose.runOnIdle { assertEquals(1, serviceEvents.count { it == "quick:start" }) }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitForText("Sign in to Screen room")
        compose.onNodeWithText("Use a code").assertIsFocused()
    }

    @Test
    fun backFromTheCodeThatOpenedByItselfReturnsToTheServerPage() {
        connectAsANewViewer()
        waitForText("123 456")
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitForText("Type an address")
        compose.runOnIdle { assertFalse(compose.activity.isFinishing) }
    }

    @Test
    fun aServerWithoutQuickConnectGoesToThePasswordForm() {
        quickOffered = false
        connectAsANewViewer()
        waitForText("Sign in to Screen room")
        compose.onNodeWithContentDescription("Username").assertIsFocused()
        compose.onNodeWithText("Use a code").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, serviceEvents.count { it == "quick:start" }) }
    }

    @Test
    fun passwordSignInFocusesFirstHomeCardAfterItsAsynchronousLoad() {
        runBlocking { accounts.remember(account.copy(accessToken = "", expired = true)) }
        launch()
        usePassword()
        // The regression concerns destination focus after authentication. Target the production password
        // field directly rather than depending on BasicTextField's cursor/navigation key ordering.
        compose.onNodeWithContentDescription("Password").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithContentDescription("Password").assertIsFocused()
        key(Key.DirectionCenter)
        compose.onNodeWithContentDescription("Password").performTextInput("invented-password")
        compose.onNodeWithContentDescription("Password").performImeAction()
        compose.waitForIdle()
        assertFirstHomeCardAfterDelayedLoad()
        compose.runOnIdle { assertEquals("Sam" to "invented-password", signedIn) }
    }

    @Test
    fun quickConnectSignInFocusesFirstHomeCardAfterItsAsynchronousLoad() {
        runBlocking { accounts.remember(account.copy(accessToken = "", expired = true)) }
        launch()
        usePassword()
        compose.onNodeWithText("Use a code").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithText("Use a code").assertIsFocused()
        key(Key.DirectionCenter)
        waitForText("123 456")
        compose.runOnIdle { quickAuthorized.complete(account) }
        compose.waitForIdle()
        assertFirstHomeCardAfterDelayedLoad()
    }

    @Test
    fun quickConnectKeepsItsFlowAcrossBackgroundAndForegroundAndAcceptsOriginalApproval() {
        runBlocking { accounts.remember(account.copy(accessToken = "", expired = true)) }
        launch()
        usePassword()
        compose.onNodeWithText("Use a code").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        key(Key.DirectionCenter)
        waitForText("123 456")
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        compose.waitForIdle()
        compose.onNodeWithText("123 456").assertExists()
        compose.runOnIdle { assertEquals(1, serviceEvents.count { it == "quick:start" }) }
        compose.runOnIdle { quickAuthorized.complete(account) }
        assertFirstHomeCardAfterDelayedLoad()
    }

    @Test
    fun quickConnectKeepsItsFlowAcrossActivityRecreation() {
        runBlocking { accounts.remember(account.copy(accessToken = "", expired = true)) }
        launch(forRecreation = true)
        usePassword()
        compose.onNodeWithText("Use a code").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        key(Key.DirectionCenter)
        waitForText("123 456")
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<Application>()
        val callback = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: android.app.Activity, state: android.os.Bundle?) {
                if (activity is ComponentActivity) activity.setContent(content = recreationContent)
            }
            override fun onActivityStarted(activity: android.app.Activity) = Unit
            override fun onActivityResumed(activity: android.app.Activity) = Unit
            override fun onActivityPaused(activity: android.app.Activity) = Unit
            override fun onActivityStopped(activity: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(activity: android.app.Activity, state: android.os.Bundle) = Unit
            override fun onActivityDestroyed(activity: android.app.Activity) = Unit
        }
        app.registerActivityLifecycleCallbacks(callback)
        try {
            compose.activityRule.scenario.recreate()
            waitForText("123 456")
            compose.runOnIdle { assertEquals(1, serviceEvents.count { it == "quick:start" }) }
            compose.runOnIdle { quickAuthorized.complete(account) }
            assertFirstHomeCardAfterDelayedLoad()
        } finally {
            app.unregisterActivityLifecycleCallbacks(callback)
        }
    }

    @Test
    fun backKeepsQuickConnectAndApprovalFromLoginSignsIn() {
        runBlocking { accounts.remember(account.copy(accessToken = "", expired = true)) }
        launch()
        usePassword()
        compose.onNodeWithText("Use a code").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        key(Key.DirectionCenter)
        waitForText("123 456")
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        waitForText("Use a code")
        compose.onNodeWithText("Use a code").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        key(Key.DirectionCenter)
        waitForText("123 456")
        compose.runOnIdle { assertEquals(1, serviceEvents.count { it == "quick:start" }) }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.runOnIdle { quickAuthorized.complete(account) }
        compose.waitForIdle()
        assertFirstHomeCardAfterDelayedLoad()
        assertEquals(account, accounts.snapshots.value.currentAccount)
    }

    @Test
    fun switchingAccountFocusesFirstHomeCardAfterTheNewAccountLoad() {
        gatedUser = other.user.id
        runBlocking {
            accounts.remember(other)
            accounts.remember(account)
        }
        launch()
        compose.onNodeWithTag("home:libraries:library").assertIsFocused()
        compose.switchUser()
        waitForProfile("Robin on Screen room")
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Robin on Screen room").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithContentDescription("Robin on Screen room").assertIsFocused()
        key(Key.DirectionCenter)
        assertFirstHomeCardAfterDelayedLoad(other.user.id)
    }

    @Test
    fun switcherInitiallyFocusesCurrentAccountOnAnotherServerAndOkKeepsIt() {
        homeReady.complete(Unit)
        val first = other.copy(server = server.copy(id = "other-server", name = "Other room"))
        runBlocking {
            accounts.remember(first)
            accounts.remember(account)
        }
        launch()
        compose.switchUser()
        waitForText("Who's watching?")
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Sam on Screen room").assertIsFocused()
        key(Key.DirectionCenter)
        waitFor("home after reflex OK on the current account") {
            compose.onAllNodesWithTag("home").fetchSemanticsNodes().size == 1
        }
        assertEquals(account, accounts.snapshots.value.currentAccount)
    }

    @Test
    fun chooserWithoutCurrentAccountInitiallyFocusesFirstEntry() {
        runBlocking {
            accounts.remember(other)
            accounts.remember(account)
            accounts.select(null)
        }
        launch()
        waitForText("Who's watching?")
        compose.onNodeWithContentDescription("Robin on Screen room").assertIsFocused()
    }

    @Test
    fun backCancelsSwitcherPreservesAccountAndRestoresTheAccountsFocus() {
        homeReady.complete(Unit)
        runBlocking {
            accounts.remember(other)
            accounts.remember(account)
        }
        launch()
        compose.switchUser()
        waitForText("Who's watching?")
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitFor("return to home on the same account") {
            compose.onAllNodesWithTag("home").fetchSemanticsNodes().size == 1
        }
        compose.onNodeWithTag("home:account").assertIsFocused()
        compose.runOnIdle { assertFalse(compose.activity.isFinishing) }
        runBlocking {
            assertEquals(account, accounts.snapshots.value.currentAccount)
            assertEquals(account, AccountStore(persistence).load().currentAccount)
        }
        // Cold bootstrap uses persisted selection, rather than this composition's navigation state.
        runBlocking { assertEquals("home", accountDestination(AccountStore(persistence).load())) }
    }

    @Test
    fun choosingTheCurrentAccountClosesSwitcherWithoutChangingSelection() {
        homeReady.complete(Unit)
        runBlocking { accounts.remember(account) }
        launch()
        compose.switchUser()
        waitForText("Who's watching?")
        assertEquals(account.key, accounts.snapshots.value.currentKey)
        compose.onNodeWithContentDescription("Sam on Screen room").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        key(Key.DirectionCenter)
        waitFor("home after choosing the already-selected account") {
            compose.onAllNodesWithTag("home").fetchSemanticsNodes().size == 1
        }
        assertTrue(accounts.snapshots.value.currentAccount == account)
    }

    /** AUTH-02: a server that was only found is not asked for anything until the viewer knows its address. */
    @Test
    fun aFoundServerIsOnlyReachedOnceTheViewerSaysItIsTheirs() {
        launch()
        compose.runOnIdle { discovered.complete(listOf(DiscoveredServer(server.url, server.id, server.name))) }
        waitForText("Screen room")
        compose.mainClock.advanceTimeBy(1_500)
        compose.onNodeWithText("Screen room").assertIsFocused()
        key(Key.DirectionCenter)
        waitForText("Is this yours?")
        compose.onNodeWithText(server.url).assertExists()
        compose.runOnIdle { assertEquals(0, serviceEvents.count { it == "probe" }) }
        compose.onNodeWithText("Yes, that's mine").assertIsFocused()
        key(Key.DirectionCenter)
        waitForText("123 456")
    }

    @Test
    fun firstDiscoveredServerGetsFocusAfterASecondWhenTheUserHasNotMoved() {
        launch()
        compose.onNodeWithText("Type an address").assertIsFocused()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { discovered.complete(listOf(DiscoveredServer(server.url, server.id, server.name))) }
        compose.mainClock.advanceTimeBy(200)
        compose.onNodeWithText("Type an address").assertIsFocused()
        compose.mainClock.advanceTimeBy(900)
        compose.onNodeWithText("Screen room").assertIsFocused()
    }

    @Test
    fun discoveryDoesNotTakeFocusAfterTheUserMoves() {
        launch()
        key(Key.DirectionDown)
        compose.onNodeWithText("Type an address").assertIsFocused()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { discovered.complete(listOf(DiscoveredServer(server.url, server.id, server.name))) }
        compose.mainClock.advanceTimeBy(1_200)
        compose.onNodeWithText("Type an address").assertIsFocused()
    }

    @Test
    fun discoveryDoesNotTakeFocusWhenTheUserMovesDuringItsGracePeriod() {
        launch()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { discovered.complete(listOf(DiscoveredServer(server.url, server.id, server.name))) }
        compose.mainClock.advanceTimeBy(200)
        key(Key.DirectionDown)
        compose.onNodeWithText("Search again").assertIsFocused()
        compose.mainClock.advanceTimeBy(1_200)
        compose.onNodeWithText("Search again").assertIsFocused()
    }
}
