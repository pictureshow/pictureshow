/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.printToString
import androidx.compose.ui.unit.Density
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.CatalogService
import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientResult
import app.pictureshow.core.DiscoveredServer
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.ItemPage
import app.pictureshow.core.JellyfinService
import app.pictureshow.core.MediaItem
import app.pictureshow.core.QuickConnectState
import app.pictureshow.core.Server
import app.pictureshow.core.ServerDiscovery
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import kotlin.test.assertEquals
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

/** Sign-in messages, arrival/return focus, account removal and real navigation stack behavior. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class SignInAccountsTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val server = Server("server", "Screen room", "https://media.example.test", "12.0.0")
    private val account = Account(server, User("viewer-one", "Viewer one"), "fake-token")
    private val other = account.copy(user = User("viewer-two", "Viewer two"))
    private val library = MediaItem("library", "Invented Library", "CollectionFolder", isFolder = true)
    private val homeReady = CompletableDeferred<Unit>()
    private val quickAuthorized = CompletableDeferred<Account>()
    private val discovered = CompletableDeferred<List<DiscoveredServer>>()
    private val catalogUsers = mutableListOf<String>()
    private val catalogTokens = mutableListOf<String>()
    private val serviceEvents = mutableListOf<String>()
    private var probeResult: ClientResult<Server> = ClientResult.Success(server)
    private var probeReady: CompletableDeferred<Unit>? = null
    private var publicUsers = emptyList<User>()
    private var authResult: ClientResult<Account> = ClientResult.Success(account)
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
    private var textScale = 1f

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
                catalogTokens += account.accessToken
                if (account.user.id == gatedUser) homeReady.await()
                return ClientResult.Success(ItemPage(listOf(library)))
            }
        }
        val service = object : JellyfinService {
            override suspend fun probe(address: String): ClientResult<Server> {
                probeReady?.await()
                return probeResult
            }
            override suspend fun publicUsers(server: Server) = ClientResult.Success(publicUsers)
            override suspend fun quickConnectEnabled(server: Server) = ClientResult.Success(true)
            override suspend fun authenticate(server: Server, username: String, password: String): ClientResult<Account> {
                signedIn = username to password
                return authResult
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
            compose.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, textScale)) {
                    MaterialTheme(colorScheme = darkColorScheme()) { Pictureshow() }
                }
            }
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

    private fun waitForText(text: String) {
        waitFor("exactly one text node '$text'") { compose.onAllNodesWithText(text).fetchSemanticsNodes().size == 1 }
    }

    private fun click(text: String) {
        // Who's watching profiles (AUTH-20) are round avatars: their name is the spoken description, not text.
        val node = if (compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()) {
            compose.onNodeWithContentDescription(text)
        } else {
            compose.onNodeWithText(text)
        }
        node.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        key(Key.DirectionCenter)
    }

    private fun chooser(home: String = "Viewer one") {
        runBlocking { accounts.remember(account) }
        homeReady.complete(Unit)
        launch()
        waitForText(home)
        compose.switchUser()
        waitForText("Who's watching?")
    }

    /** A new viewer's sign-in opens on the code; the password is one press below it (AUTH-04). */
    private fun usePassword() {
        waitForText("123 456")
        click("Use a password")
        waitForText("Sign in to Screen room")
    }

    private fun manage() {
        click("Manage profiles")
        waitForText("Manage profiles")
    }

    private fun assertStatus(text: String) {
        compose.onNodeWithText(text).assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.onNodeWithText(text).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Focused))
        compose.onNodeWithText(text).onParent().assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
        compose.onNodeWithText(text).onParent().performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithText(text).onParent().assertIsFocused()
    }

    @Test
    fun emptyDiscoveryStatusIsLiveAndReachableByDpad() {
        discovered.complete(emptyList())
        launch()
        waitForText("No server found on this network")
        assertStatus("No server found on this network")
        compose.onNodeWithText("Type an address").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
    }

    @Test
    fun theLastServerHasTheFirstFocusAndAFoundOneDoesNotTakeIt() {
        val cabin = Server("cabin", "Cabin", "https://cabin.example.test", "12")
        runBlocking { accounts.remember(account.copy(server = cabin)) }
        chooser()
        click("Switch server")
        waitForText("Choose your server")
        compose.onNodeWithText("Screen room").assertIsFocused()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { discovered.complete(listOf(DiscoveredServer("http://192.0.2.9:8096", "attic", "Attic"))) }
        compose.mainClock.advanceTimeBy(1_500)
        compose.onNodeWithText("Attic").assertExists()
        compose.onNodeWithText("Screen room").assertIsFocused()
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun connectionErrorIsLiveAndReachableByDpad() {
        textScale = 1.3f
        val failure = "Could not reach the server. Check your connection and try again."
        discovered.complete(emptyList())
        probeResult = ClientResult.Failure(ClientError(ErrorKind.NETWORK, failure))
        launch()
        click("Type an address")
        click("Connect")
        waitForText(failure)
        assertStatus(failure)
        compose.onNodeWithText("Connect").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        key(Key.DirectionRight)
        compose.onNodeWithText("Custom headers").assertIsFocused()
        key(Key.DirectionUp)
        compose.onNodeWithText(failure).onParent().assertIsFocused()
        key(Key.DirectionUp)
        compose.onNodeWithContentDescription("Server address").assertIsFocused()
    }

    @Test
    fun refusedSignInIsLiveAndReachableAfterSignIn() {
        textScale = 1.3f
        val refusal = "Sign-in was refused. Check your username and password or sign in again."
        authResult = ClientResult.Failure(ClientError(ErrorKind.INVALID_CREDENTIALS, refusal))
        chooser()
        click("Add user")
        usePassword()
        compose.onNodeWithContentDescription("Username").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        key(Key.DirectionCenter)
        compose.onNodeWithContentDescription("Username").performTextInput("viewer")
        click("Sign in")
        waitForText(refusal)
        compose.onNodeWithText("Sign in").assertIsFocused()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
        assertStatus(refusal)
        click("Sign in")
        key(Key.DirectionUp)
        compose.onNodeWithText(refusal).onParent().assertIsFocused()
        key(Key.DirectionDown)
        compose.onNodeWithText("Sign in").assertIsFocused()
    }

    @Test
    fun aNewViewersCodeOffersThePassword() {
        chooser()
        click("Add user")
        waitForText("123 456")
        compose.onNodeWithContentDescription("Quick Connect code 1 2 3 4 5 6")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Focused))
        compose.onNodeWithText("Use a password").assertIsFocused()
    }

    @Test
    fun remoteFieldsExposeEditableSemanticsBeforeOpeningKeyboard() {
        launch()
        click("Type an address")
        compose.onNodeWithContentDescription("Server address")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.IsEditable, true))
        // Accessibility can set text without a hardware activation; keyboard remains an explicit action.
        compose.onNodeWithContentDescription("Server address").performSemanticsAction(SemanticsActions.SetText) {
            assertTrue(it(androidx.compose.ui.text.AnnotatedString(server.url)))
        }
        compose.onNodeWithContentDescription("Server address").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.EditableText,
                androidx.compose.ui.text.AnnotatedString(server.url)
            )
        )
        compose.onNodeWithContentDescription("Server address").assert(SemanticsMatcher.keyIsDefined(SemanticsActions.SetText))
        compose.onNodeWithContentDescription("Server address").performImeAction()
        usePassword()
        listOf("Username", "Password").forEach {
            compose.onNodeWithContentDescription(it).assert(SemanticsMatcher.expectValue(SemanticsProperties.IsEditable, true))
        }
        compose.onNodeWithContentDescription("Password").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
    }

    @Test
    fun backFromLoginRestoresTheEntryThatOpenedIt() {
        chooser()
        click("Add user")
        waitForText("123 456")
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitForText("Who's watching?")
        compose.onNodeWithContentDescription("Add user").assertIsFocused()
    }

    @Test
    fun rememberedAccountsReturnsToOneChooserAndDropsStaleServerPages() {
        chooser()
        repeat(3) {
            click("Switch server")
            waitForText("Choose your server")
            click("Type an address")
            compose.onNodeWithContentDescription("Server address").performTextInput("bad.example.test")
            compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
            click("Who's watching?")
            waitForText("Who's watching?")
        }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitForText("Viewer one")
        // A new Add a server is fresh, rather than a retained bad-address entry.
        compose.switchUser()
        click("Switch server")
        click("Type an address")
        compose.onNodeWithContentDescription("Server address").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.EditableText,
                androidx.compose.ui.text.AnnotatedString("")
            )
        )
    }

    @Test
    fun expiredCurrentAccountCanReturnToChooserRetryAndBeRemoved() {
        runBlocking { accounts.remember(account.copy(accessToken = "", expired = true)) }
        launch()
        waitForText("Sign in as Viewer one")
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitForText("Who's watching?")
        click("Viewer one on Screen room · Session ended · Sign in again")
        waitForText("Sign in as Viewer one")
        usePassword()
        compose.onNodeWithContentDescription("Username").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.EditableText,
                androidx.compose.ui.text.AnnotatedString(account.user.name)
            )
        )
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitForText("Who's watching?")
        manage()
        click("Remove Viewer one on Screen room")
        click("Remove account")
        waitForText("Choose your server")
        assertTrue(accounts.snapshots.value.accounts.isEmpty())
        assertEquals(listOf(server), accounts.snapshots.value.rememberedServers)
    }

    /** AUTH-04, AUTH-10: a remembered name needs no typing either, and its form is one press away with the name in it. */
    @Test
    fun aSignedOutNameGoesToItsCodeAndUseAPasswordKeepsTheName() {
        runBlocking {
            accounts.remember(account)
            accounts.signOutKeepingAccount(account.key)
        }
        launch()
        waitForText("Who's watching?")
        click("Viewer one on Screen room · Signed out · Sign in again")
        waitForText("Sign in as Viewer one")
        waitForText("123 456")
        compose.onNodeWithText("Your session ended. Sign in again.").assertDoesNotExist()
        compose.onNodeWithText("Use a password").assertIsFocused()
        usePassword()
        compose.onNodeWithContentDescription("Username").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.EditableText,
                androidx.compose.ui.text.AnnotatedString(account.user.name)
            )
        )
        compose.onNodeWithContentDescription("Password").assertIsFocused()
    }

    @Test
    fun failedPasswordAfterQuickConnectBackDoesNotPullFocusAwayFromSignIn() {
        runBlocking { accounts.remember(account.copy(accessToken = "", expired = true)) }
        authResult = ClientResult.Failure(ClientError(ErrorKind.INVALID_CREDENTIALS, "Sign-in refused."))
        launch()
        usePassword()
        click("Use a code")
        waitForText("123 456")
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        click("Sign in")
        waitForText("Sign-in refused.")
        compose.onNodeWithText("Sign in").assertIsFocused()
    }

    @Test
    fun everyRemovalReturnsToItsOpenerAfterCancelAndHardwareBack() {
        runBlocking { accounts.remember(other) }
        chooser()
        manage()
        for (opener in listOf("Remove Viewer two on Screen room", "Remove server Screen room")) {
            repeat(2) { attempt ->
                click(opener)
                compose.onNodeWithText("Cancel").assertIsFocused()
                if (attempt == 0) {
                    click("Cancel")
                } else {
                    compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
                    compose.waitForIdle()
                }
                compose.onNodeWithText(opener).assertIsFocused()
            }
        }
        assertEquals(2, accounts.snapshots.value.accounts.size)
    }

    @Test
    fun removalQuestionIsPartOfTheSafeChoiceRatherThanASeparateArrivalStop() {
        chooser()
        manage()
        click("Remove Viewer one on Screen room")
        compose.onNodeWithText("Cancel").assertIsFocused()
        compose.onNodeWithText("Cancel").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ContentDescription,
                listOf(
                    "Remove remembered account? This removes Viewer one on Screen room from this device. Other accounts stay signed in. " +
                        "You can add it again later. Downloads saved for it on this device are deleted."
                )
            )
        )
    }

    @Test
    fun accessibilityOffersCancelAndThenTheOpenerBeforeRevealingOtherActions() {
        val manager = compose.activity.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE)
            as android.view.accessibility.AccessibilityManager
        val shadow = org.robolectric.Shadows.shadowOf(manager)
        shadow.setScreenReader(true)
        try {
            chooser()
            manage()
            compose.mainClock.autoAdvance = false
            click("Remove Viewer one on Screen room")
            compose.mainClock.advanceTimeBy(300)
            compose.waitForIdle()
            compose.onNodeWithText("Cancel").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.HideFromAccessibility))
            compose.onNodeWithText("Remove account").assert(
                SemanticsMatcher.expectValue(SemanticsProperties.HideFromAccessibility, Unit)
            )
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1_600))
            compose.mainClock.advanceTimeBy(1_600)
            compose.waitForIdle()
            compose.onNodeWithText("Remove account").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.HideFromAccessibility))
            click("Cancel")
            compose.mainClock.advanceTimeBy(300)
            compose.waitForIdle()
            compose.onNodeWithText("Remove Viewer one on Screen room").assertIsFocused()
            compose.onNodeWithText("Remove Viewer one on Screen room").assert(
                SemanticsMatcher.keyNotDefined(SemanticsProperties.HideFromAccessibility)
            )
            compose.onNodeWithText("Remove server Screen room").assert(
                SemanticsMatcher.expectValue(SemanticsProperties.HideFromAccessibility, Unit)
            )
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1_600))
            compose.mainClock.advanceTimeBy(1_600)
            compose.waitForIdle()
            compose.onNodeWithText("Remove server Screen room").assert(
                SemanticsMatcher.keyNotDefined(SemanticsProperties.HideFromAccessibility)
            )
        } finally {
            compose.mainClock.autoAdvance = true
            shadow.setEnabled(false)
        }
    }

    @Test
    fun addressHasOneAccessibleLabel() {
        launch()
        click("Type an address")
        compose.onNodeWithText("Server address", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Server address").assertExists()
    }

    @Test
    fun statusTextHasInnerPadding() {
        discovered.complete(emptyList())
        launch()
        waitForText("No server found on this network")
        val status = compose.onNodeWithText("No server found on this network")
        // Positions, not bounds: those are cut at the edge of the scrolling column.
        val inner = status.fetchSemanticsNode().positionInRoot
        val outer = status.onParent().fetchSemanticsNode().positionInRoot
        assertTrue(inner.x - outer.x >= 24f, "Text needs padding inside the focus border")
    }

    @Test
    fun removeAccountRequiresConfirmationAndKeepsOtherAccounts() {
        runBlocking { accounts.remember(other) }
        chooser()
        manage()
        click("Remove Viewer two on Screen room")
        waitForText("Remove remembered account?")
        compose.onNodeWithText("Cancel").assertIsFocused()
        click("Cancel")
        compose.onNodeWithText("Remove Viewer two on Screen room").assertIsFocused()
        assertEquals(2, accounts.snapshots.value.accounts.size)
        click("Remove Viewer two on Screen room")
        click("Remove account")
        waitForText("Manage profiles")
        assertEquals(listOf(account), accounts.snapshots.value.accounts)
        compose.onNodeWithText("Remove Viewer two on Screen room").assertDoesNotExist()
    }

    @Test
    fun removeServerExplainsAllAccountsAndKeepsAnotherServer() {
        val elsewhere = other.copy(server = server.copy(id = "elsewhere", url = "https://other.example.test", name = "Other room"))
        runBlocking {
            accounts.remember(elsewhere)
            accounts.remember(other)
        }
        chooser()
        manage()
        click("Remove server Screen room")
        waitForText("Remove server?")
        compose.onNodeWithText("This removes Screen room and 2 remembered accounts from this device.").assertExists()
        click("Remove server")
        waitForText("Manage profiles")
        assertEquals(listOf(elsewhere), accounts.snapshots.value.accounts)
        assertEquals(listOf(elsewhere.server), accounts.snapshots.value.rememberedServers)
    }

    // The opener tells two same-named servers apart, so the confirmation has to as well.
    @Test
    fun removeServerConfirmsWhichOfTwoSameNamedServers() {
        val twin = other.copy(server = server.copy(id = "twin", url = "https://twin.example.test"))
        runBlocking { accounts.remember(twin) }
        chooser(home = "Viewer one")
        manage()
        // SHELL-01: a shared name adds the short host, never the whole address.
        click("Remove server Screen room · media")
        waitForText("Remove server?")
        compose.onNodeWithText("This removes Screen room · media", substring = true).assertExists()
    }

    @Test
    fun whosWatchingShowsShortHostForMachineIdServerBesideAnother() {
        val household = Account(
            Server("home-id", "3f9a1c0be472", "https://jellyfin.home.example.com", "12.0.0"),
            User("u-home", "Viewer one"),
            "token-home"
        )
        val demo = Account(
            Server("demo-id", "Demo", "https://demo.example.com", "12.0.0"),
            User("u-demo", "Viewer two"),
            "token-demo"
        )
        runBlocking {
            accounts.remember(household)
            accounts.remember(demo)
        }
        chooser()
        compose.onNodeWithContentDescription("Viewer one on jellyfin").assertExists()
        compose.onNodeWithContentDescription("3f9a1c0be472", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("jellyfin.home.example.com", substring = true).assertDoesNotExist()
    }

    @Test
    fun quickConnectAsCurrentAccountLeavesCodePageEvenWhenTokenIsUnchanged() = sameAccountQuickConnect(account)

    @Test
    fun quickConnectAsCurrentAccountWithNewTokenLeavesNoSignInBackStack() =
        sameAccountQuickConnect(account.copy(accessToken = "replacement-token"))

    @Test
    fun passwordAsCurrentAccountWithSameTokenCompletesSignIn() = passwordCompletion(account)

    @Test
    fun passwordAsCurrentAccountWithReplacementTokenCompletesSignIn() = passwordCompletion(account.copy(accessToken = "new-credential"))

    @Test
    fun passwordThroughAddServerAsCurrentAccountCompletesSignIn() = passwordCompletion(account, addServer = true)

    @Test
    fun passwordForDifferentViewerStillBootstrapsHome() = passwordCompletion(other)

    @Test
    fun passwordAfterExpiredSessionStillBootstrapsHome() = passwordCompletion(account, expired = true)

    // AUTH-20 / SHELL-01: a lone server named by its container id has no name to show, and its address never
    // stands in for one (rc45 repeated the URL four times on this page).
    @Test
    fun pickerShowsProfilesAndNeverTheServerAddress() {
        val machine = account.copy(server = server.copy(name = "3f9a1c0be472"))
        // The app refreshes a saved server's name from its probe, so the server must answer with the machine name too.
        probeResult = ClientResult.Success(machine.server)
        runBlocking { accounts.remember(machine) }
        homeReady.complete(Unit)
        launch()
        waitForText("Viewer one")
        compose.switchUser()
        waitForText("Who's watching?")
        waitFor("the current profile focused") {
            compose.onAllNodes(hasContentDescription("Viewer one") and isFocused()).fetchSemanticsNodes().size == 1
        }
        compose.onNodeWithContentDescription("Add user").assertExists()
        compose.onNodeWithText("Switch server").assertExists()
        compose.onNodeWithText("Manage profiles").assertExists()
        compose.onNodeWithText("Remove", substring = true).assertDoesNotExist()
        assertTrue(compose.onAllNodesWithText("example.test", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("3f9a1c0be472", substring = true).fetchSemanticsNodes().isEmpty())
        manage()
        compose.onNodeWithText("Remove Viewer one").assertExists()
        compose.onNodeWithText("Remove this server").assertExists()
        assertTrue(compose.onAllNodesWithText("example.test", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun selectingCurrentViewerReturnsToHomeWithoutChooserOnBack() {
        chooser()
        click("Viewer one on Screen room")
        waitForText("Viewer one")
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Who's watching?").assertDoesNotExist()
    }

    private fun passwordCompletion(authorized: Account, addServer: Boolean = false, expired: Boolean = false) {
        authResult = ClientResult.Success(authorized)
        if (expired) {
            runBlocking { accounts.remember(account.copy(accessToken = "", expired = true)) }
            homeReady.complete(Unit)
            launch()
            usePassword()
        } else {
            chooser()
            if (addServer) {
                click("Switch server")
                click("Type an address")
                click("Connect")
            } else {
                click("Add user")
            }
            usePassword()
        }
        waitForText("Sign in to Screen room")
        compose.onNodeWithContentDescription("Username").performSemanticsAction(SemanticsActions.SetText) {
            it(androidx.compose.ui.text.AnnotatedString(authorized.user.name))
        }
        compose.onNodeWithContentDescription("Password").performSemanticsAction(SemanticsActions.SetText) {
            it(androidx.compose.ui.text.AnnotatedString("test-password"))
        }
        click("Sign in")
        waitForText(authorized.user.name)
        assertEquals(authorized, accounts.snapshots.value.currentAccount)
        assertEquals(authorized.accessToken, catalogTokens.last(), "Home must use the completed credential")
        assertEquals(authorized.user.name to "test-password", signedIn)
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Sign in to Screen room").assertDoesNotExist()
        compose.onNodeWithText("Who's watching?").assertDoesNotExist()
        compose.onNodeWithText("Choose your server").assertDoesNotExist()
    }

    private fun sameAccountQuickConnect(authorized: Account) {
        chooser()
        click("Add user")
        waitForText("123 456")
        quickAuthorized.complete(authorized)
        waitForText("Viewer one")
        compose.onNodeWithText("123 456").assertDoesNotExist()
        assertEquals(authorized, accounts.snapshots.value.currentAccount)
        assertEquals(authorized.accessToken, catalogTokens.last(), "Home must load with the newly saved credential")
        // A completed sign-in installs Home as the root, so Back cannot reveal login or its code.
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Sign in to Screen room").assertDoesNotExist()
        compose.onNodeWithText("123 456").assertDoesNotExist()
    }
}
