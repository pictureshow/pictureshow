package app.pictureshow

import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.tv.material3.darkColorScheme
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.ClientResult
import app.pictureshow.core.HomeRow
import app.pictureshow.core.ItemPage
import app.pictureshow.core.JellyfinClient
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class CatalogFocusTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val account = Account(Server("s", "Screen room", "https://media.example.test", "12.0.0"), User("u", "Jamie"), "fake")
    private val movies = (0..89).map { MediaItem("film-$it", "Invented Film $it", "Movie") }
    private val home = CatalogHomeState(
        rows = listOf(
            HomeRow("resume", "Continue watching", movies.take(9), wide = true),
            HomeRow("nextup", "Next up", movies.take(9), wide = true),
            HomeRow("libraries", "Libraries", listOf(MediaItem("library", "Cinema", "CollectionFolder", isFolder = true))),
            HomeRow("latest:library", "Latest in Cinema", movies.take(9))
        ),
        loading = false
    )

    private val stores = mutableListOf<ViewModelStore>()

    @After
    fun clearViewModels() {
        compose.runOnIdle { stores.forEach { it.clear() } }
    }

    private fun refreshingHome(service: CatalogModelsTest.FakeCatalog, merged: Boolean = false): CatalogHomeViewModel {
        val accounts = AccountStore(object : TextPersistence {
            override suspend fun read(): String? = null
            override suspend fun write(value: String) = Unit
        })
        // These cases move between separate Continue watching and Next up rows (HOME-12's switch on).
        runBlocking {
            accounts.remember(account)
            accounts.saveHomePreferences(account.key, app.pictureshow.core.HomePreferences(mergeWatching = merged), pending = false)
        }
        lateinit var vm: CatalogHomeViewModel
        compose.runOnIdle {
            vm = CatalogHomeViewModel(account, CatalogSession(service, accounts))
            stores += ViewModelStore().also { it.put("home", vm) }
        }
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val nav = rememberNavController()
                NavHost(nav, startDestination = "home") {
                    composable("home") {
                        val screen by vm.state.collectAsStateWithLifecycle()
                        CatalogHome(
                            screen,
                            account,
                            { nav.navigate("detail") },
                            {},
                            {},
                            {},
                            onResume = vm::reload,
                            onWatchingInView = vm::watchingInView
                        )
                    }
                    composable("detail") {
                        CatalogDetail(CatalogDetailState(account, movies.first(), loading = false), {}, {}, {}, {}, {})
                    }
                }
            }
        }
        return vm
    }

    private fun key(key: Key) {
        if (key == Key.Back) {
            // Back is an Activity event. Compose's semantic-root injector only dispatches to its own View.
            compose.runOnIdle {
                compose.activity.dispatchKeyEvent(
                    android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_BACK)
                )
                compose.activity.dispatchKeyEvent(
                    android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_BACK)
                )
            }
        } else {
            compose.onRoot().performKeyInput { pressKey(key) }
        }
        compose.waitForIdle()
    }

    @Composable
    private fun Harness(start: String = "home", state: CatalogHomeState = home) {
        MaterialTheme(colorScheme = darkColorScheme()) {
            val nav = rememberNavController()
            NavHost(nav, startDestination = start) {
                composable("home") {
                    CatalogHome(
                        state,
                        account,
                        { nav.navigate(if (it.id == "library") "grid" else "detail") },
                        {},
                        {},
                        {},
                        onSettings = { nav.navigate("settings") }
                    )
                }
                composable("settings") {
                    TvSettings(SettingsEnv()) { nav.popBackStack() }
                }
                composable("grid") {
                    CatalogGrid(CatalogGridState(account, MediaItem("library", "Cinema"), movies, 90), {
                        nav.navigate("detail")
                    }, {}, { _, _ -> }, {})
                }
                composable("detail") {
                    CatalogDetail(CatalogDetailState(account, movies.first(), loading = false), {}, {}, {}, {}, {})
                }
            }
        }
    }

    @Test
    fun downFromTheTabsReachesTheTitlesEvenAfterSortHadFocus() {
        var requests by mutableStateOf(0)
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                androidx.compose.foundation.layout.Column {
                    Button(onClick = { requests++ }, modifier = androidx.compose.ui.Modifier.testTag("tab")) { Text("All") }
                    CatalogGrid(
                        CatalogGridState(account, MediaItem("library", "Cinema"), movies, 90),
                        {},
                        {},
                        { _, _ -> },
                        {},
                        cardRequests = requests
                    )
                }
            }
        }
        compose.waitForIdle()
        fun fromTheTab() {
            compose.onNodeWithTag("tab").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.waitForIdle()
        }
        fromTheTab()
        compose.onNodeWithTag("grid:${movies.first().id}").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithTag("grid:${movies[1].id}").assert(SemanticsMatcher.expectValue(SemanticsProperties.Focused, false))
        fromTheTab()
        compose.onNodeWithTag("grid:${movies[1].id}").assertIsFocused()
    }

    @Test
    fun seriesInitiallyFocusesHeaderBeforeItsSeasonsAndNextUp() {
        val seasons = listOf(MediaItem("season-1", "Season 1", "Season"))
        val next = MediaItem("next-episode", "An Invented Episode", "Episode")
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CatalogDetail(
                    CatalogDetailState(
                        account,
                        MediaItem("series", "An Invented Series", "Series"),
                        loading = false,
                        nextUp = listOf(next),
                        seasons = seasons,
                        selectedSeasonId = "season-1",
                        episodes = listOf(next)
                    ),
                    {},
                    {},
                    {},
                    {},
                    {}
                )
            }
        }
        compose.onNodeWithTag("detail:play").assertIsFocused().assertIsDisplayed()
        key(Key.DirectionDown)
        compose.onNodeWithTag("detail:seasons:season-1").assertIsFocused().assertIsDisplayed()
        compose.onNodeWithTag("detail:refresh").assertDoesNotExist()
    }

    @Test
    fun seriesFocusRestSelectsSeasonAfterDelayAndEpisodeBackRestoresFocus() {
        val seasons = (1..3).map { MediaItem("season-$it", "Season $it", "Season") }
        fun episode(season: String) = MediaItem("episode-$season", "An Invented Episode", "Episode")
        var state by mutableStateOf(
            CatalogDetailState(
                account,
                MediaItem("series", "An Invented Series", "Series"),
                loading = false,
                seasons = seasons,
                selectedSeasonId = "season-2",
                episodes = listOf(episode("season-2"))
            )
        )
        val played = mutableListOf<String>()
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val nav = rememberNavController()
                NavHost(nav, startDestination = "series") {
                    composable("series") {
                        CatalogDetail(
                            state,
                            { nav.navigate("episode") },
                            { season -> state = state.copy(selectedSeasonId = season.id, episodes = listOf(episode(season.id))) },
                            {},
                            {},
                            {},
                            onPlay = { item, _ -> played += item.id }
                        )
                    }
                    composable("episode") {
                        CatalogDetail(CatalogDetailState(account, episode("season-3"), loading = false), {}, {}, {}, {}, {})
                    }
                }
            }
        }
        compose.onNodeWithTag("detail:play").assertIsFocused()
        key(Key.DirectionDown)
        compose.onNodeWithTag("detail:seasons:season-2").assertIsFocused().assertIsSelected()
            .assertContentDescriptionEquals("Season 2")
        compose.onNodeWithText("Season 2 ✓").assertDoesNotExist()
        compose.mainClock.autoAdvance = false
        key(Key.DirectionRight)
        compose.onNodeWithTag("detail:seasons:season-3").assertIsFocused()
        compose.mainClock.advanceTimeBy(300)
        compose.runOnIdle { assertEquals("season-2", state.selectedSeasonId) }
        compose.mainClock.advanceTimeBy(100)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("season-3", state.selectedSeasonId) }
        compose.onNodeWithTag("detail:seasons:season-3").assertIsFocused().assertIsSelected()
        key(Key.DirectionDown)
        compose.onNodeWithTag("detail:episodes:episode-season-3").assertIsFocused()
        // CAT-06b: OK on a series' episode plays it; Info opens its page, and Back from there lands on it again.
        key(Key.DirectionCenter)
        compose.runOnIdle { assertEquals(listOf("episode-season-3"), played) }
        compose.onNodeWithTag("detail:episodes:episode-season-3").assertIsFocused()
        key(Key.Info)
        compose.onNodeWithTag("detail:play").assertIsFocused()
        key(Key.Back)
        compose.onNodeWithTag("detail:episodes:episode-season-3").assertIsFocused().assertIsDisplayed()
    }

    // Two presses closer together than one move: the second counted from the row still being left, and was lost.
    @Test
    fun twoQuickPressesMoveTwoShelvesAndKeepTheChosenSeason() {
        val seasons = (1..7).map { MediaItem("season-$it", "Season $it", "Season") }
        val selected = mutableListOf<String>()
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CatalogDetail(
                    CatalogDetailState(
                        account,
                        MediaItem(
                            "series",
                            "An Invented Series",
                            "Series",
                            people = listOf(app.pictureshow.core.MediaPerson("actor", "An Actor", "Actor", "Someone"))
                        ),
                        loading = false,
                        seasons = seasons,
                        selectedSeasonId = "season-3",
                        episodes = listOf(MediaItem("episode", "An Invented Episode", "Episode"))
                    ),
                    {},
                    { selected += it.id },
                    {},
                    {},
                    {}
                )
            }
        }
        fun twice(press: Key) {
            compose.mainClock.autoAdvance = false
            key(press)
            key(press)
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
        }
        compose.onNodeWithTag("detail:play").assertIsFocused()
        key(Key.DirectionDown)
        compose.onNodeWithTag("detail:seasons:season-3").assertIsFocused()
        twice(Key.DirectionDown)
        compose.onNodeWithTag("detail:people:actor").assertIsFocused()
        twice(Key.DirectionUp)
        compose.onNodeWithTag("detail:seasons:season-3").assertIsFocused()
        compose.runOnIdle { assertEquals(emptyList<String>(), selected.filter { it != "season-3" }) }
    }

    @Test
    fun seasonWithoutSeasonPickerInitiallyFocusesHeaderThenFirstEpisode() {
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CatalogDetail(
                    CatalogDetailState(
                        account,
                        MediaItem("season", "Season 1", "Season"),
                        loading = false,
                        episodes = listOf(MediaItem("episode", "An Invented Episode", "Episode"))
                    ),
                    {},
                    {},
                    {},
                    {},
                    {}
                )
            }
        }
        compose.onNodeWithTag("detail:play").assertIsFocused()
        key(Key.DirectionDown)
        compose.onNodeWithTag("detail:episodes:episode").assertIsFocused().assertIsDisplayed()
        compose.onNodeWithTag("detail:refresh").assertDoesNotExist()
    }

    @Test
    fun realCatalog401RoutesToServerSignInWithUsernameAndKeepsOtherAccounts() = runBlocking {
        val accounts = AccountStore(object : TextPersistence {
            var value: String? = null
            override suspend fun read() = value
            override suspend fun write(value: String) {
                this.value = value
            }
        })
        val other = account.copy(user = User("other", "Robin"))
        accounts.remember(other)
        accounts.remember(account)
        val http = HttpClient(MockEngine { respond("", HttpStatusCode.Unauthorized) })
        val session = CatalogSession(JellyfinClient(http, ClientIdentity("TV", "fake-device")), accounts)
        session.call(account) { views(account) }
        val snapshot = accounts.snapshots.value
        val route = accountDestination(snapshot)
        assertTrue(route.startsWith("login?"))
        val uri = Uri.parse("pictureshow://$route")
        assertEquals(account.user.name, uri.getQueryParameter("username"))
        assertTrue(uri.getQueryParameter("server")!!.contains(account.server.url))
        assertEquals(other, snapshot.accounts.first())
        assertEquals("home", accountDestination(snapshot.copy(accounts = listOf(account))))
        http.close()
    }

    @Test
    @Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
    // Native font metrics reproduce the TV header height; legacy graphics can hide this clipping.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun firstHomeRowKeepsWholeHeaderVisibleAfterStartupAndReturningFromLowerRows() {
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        compose.setContent { Harness() }
        fun settle() {
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
        }
        fun assertHeaderVisible() {
            val focused = compose.onAllNodes(isFocused()).fetchSemanticsNodes()
            assertEquals(1, focused.size)
            assertTrue(focused.single().config[SemanticsProperties.TestTag].startsWith("home:resume:"))
            val viewport = compose.onRoot().getUnclippedBoundsInRoot()
            listOf(
                compose.onNodeWithTag("home:search"),
                compose.onNodeWithTag("home:hero"),
                compose.onNodeWithTag("home:account"),
                compose.onNode(isFocused())
            ).forEach { node ->
                // Unclipped layout bounds catch a sliver that assertIsDisplayed would accept.
                val bounds = node.getUnclippedBoundsInRoot()
                assertTrue(bounds.left >= viewport.left && bounds.right <= viewport.right, "Header clipped horizontally: $bounds")
                assertTrue(bounds.top >= viewport.top, "Header clipped above viewport: $bounds")
                assertTrue(bounds.bottom <= viewport.bottom, "Header below viewport: $bounds")
            }
        }
        settle()
        assertHeaderVisible()
        key(Key.DirectionDown)
        settle()
        key(Key.DirectionDown)
        settle()
        compose.onNodeWithTag("home:libraries:library").assertIsFocused().assertIsDisplayed()
        // The rail and hero stay in place while the shelves scroll under them (HOME-24, HOME-25).
        compose.onNodeWithTag("home:search").assertIsDisplayed()
        key(Key.DirectionUp)
        settle()
        key(Key.DirectionUp)
        settle()
        assertHeaderVisible()
        key(Key.DirectionRight)
        settle()
        assertHeaderVisible()
        key(Key.DirectionCenter)
        settle()
        compose.onNodeWithTag("detail:play").assertIsFocused()
        key(Key.Back)
        settle()
        assertHeaderVisible()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun tvHomeKeepsLowerShelfSelectionWhenItDetachesWhileMovingUpAndDown() {
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        val folders = (0..2).map { MediaItem("folder-$it", "Folder $it", "CollectionFolder", isFolder = true) }
        val stable = home.copy(
            rows = listOf(
                home.rows[0].copy(items = movies.take(1)),
                home.rows[2].copy(items = folders),
                home.rows[3],
                HomeRow("shows", "Latest in Shows", listOf(MediaItem("series", "A Show", "Series")))
            )
        )
        compose.setContent { Harness(state = stable) }
        fun move(direction: Key) {
            key(direction)
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
        }
        move(Key.DirectionDown)
        move(Key.DirectionDown)
        compose.onNodeWithTag("home:latest:library:film-0").assertIsFocused()
        repeat(5) { move(Key.DirectionRight) }
        compose.onNodeWithTag("home:latest:library:film-5").assertIsFocused()
        move(Key.DirectionUp)
        move(Key.DirectionUp)
        compose.onNodeWithTag("home:resume:film-0").assertIsFocused()
        move(Key.DirectionDown)
        move(Key.DirectionDown)
        compose.onNodeWithTag("home:latest:library:film-5").assertIsFocused()
        // No refresh or reorder: the same immutable items back both visits.
        assertEquals(movies.take(9), stable.rows[2].items)
    }

    @Test
    fun homeInitiallyFocusesFirstCardAndDpadMovesBetweenRows() {
        compose.setContent { Harness() }
        compose.onNodeWithTag("home:resume:film-0").assertIsFocused().assertIsDisplayed()
        key(Key.DirectionRight)
        compose.onNodeWithTag("home:resume:film-1").assertIsFocused()
        key(Key.DirectionDown)
        compose.onNodeWithTag("home:nextup:film-0").assertIsFocused().assertIsDisplayed()
        key(Key.DirectionUp)
        compose.onNodeWithTag("home:resume:film-1").assertIsFocused().assertIsDisplayed()
    }

    @Test
    fun openingDetailAndPressingBackRestoresSameHomeCardAndScroll() {
        compose.setContent { Harness() }
        repeat(5) { key(Key.DirectionRight) }
        compose.onNodeWithTag("home:resume:film-5").assertIsFocused().assertIsDisplayed()
        key(Key.DirectionCenter)
        compose.onNodeWithTag("detail:play").assertIsFocused()
        key(Key.Back)
        compose.onNodeWithTag("home:resume:film-5").assertIsFocused().assertIsDisplayed()
        key(Key.DirectionLeft)
        compose.onNodeWithTag("home:resume:film-4").assertIsFocused()
    }

    @Test
    fun returningHomeRefreshesServerRowsAndKeepsTheCardWhenItsPositionChanges() {
        val service = CatalogModelsTest.FakeCatalog().apply {
            resumeItems = ClientResult.Success(ItemPage(movies.take(9)))
            nextItems = ClientResult.Success(ItemPage(listOf(movies[10])))
        }
        refreshingHome(service)
        repeat(5) { key(Key.DirectionRight) }
        compose.onNodeWithTag("home:resume:film-5").assertIsFocused()
        key(Key.DirectionCenter)
        compose.onNodeWithTag("detail:play").assertIsFocused()
        var before = 0
        compose.runOnIdle {
            before = service.resumeCalls
            service.resumeItems = ClientResult.Success(ItemPage(listOf(movies[0], movies[5], movies[1], movies[2])))
            service.nextItems = ClientResult.Success(ItemPage(listOf(movies[20])))
        }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(before, service.resumeCalls) }
        key(Key.Back)
        compose.runOnIdle { assertTrue(service.resumeCalls > before) }
        compose.onNodeWithTag("home:resume:film-5").assertIsFocused().assertIsDisplayed()
        key(Key.DirectionDown)
        compose.onNodeWithTag("home:nextup:film-20").assertIsFocused().assertIsDisplayed()
    }

    // HOME-30, rc66 play-through #1: the next episode of what was just watched is first in Continue watching; Back to Home
    // puts the focus (and the hero) on it, at the row's start, not on whatever took the old card's position.
    @Test
    fun returningHomeAfterWatchingFocusesWhatIsNowFirstInContinueWatching() {
        val service = CatalogModelsTest.FakeCatalog().apply {
            resumeItems = ClientResult.Success(ItemPage(movies.take(9)))
            nextItems = ClientResult.Success(ItemPage(listOf(movies[10])))
        }
        refreshingHome(service)
        repeat(5) { key(Key.DirectionRight) }
        compose.onNodeWithTag("home:resume:film-5").assertIsFocused()
        key(Key.DirectionCenter)
        compose.onNodeWithTag("detail:play").assertIsFocused()
        compose.runOnIdle {
            service.resumeItems = ClientResult.Success(ItemPage(listOf(movies[30]) + movies.take(9).filterNot { it.id == "film-5" }))
        }
        key(Key.Back)
        compose.onNodeWithTag("home:resume:film-30").assertIsFocused().assertIsDisplayed()
        key(Key.DirectionRight)
        compose.onNodeWithTag("home:resume:film-0").assertIsFocused()
    }

    // HOME-30: the same when Home already read the change while it was behind the player (a server watch-state message), so
    // the row is new from the first frame back and keeps its old first card in place unless told otherwise.
    @Test
    fun returningHomeAfterAChangeReadWhileAwayFocusesWhatIsNowFirst() {
        val service = CatalogModelsTest.FakeCatalog().apply {
            resumeItems = ClientResult.Success(ItemPage(movies.take(9)))
            nextItems = ClientResult.Success(ItemPage(listOf(movies[10])))
        }
        val vm = refreshingHome(service)
        key(Key.DirectionRight)
        key(Key.DirectionLeft)
        compose.onNodeWithTag("home:resume:film-0").assertIsFocused()
        key(Key.DirectionCenter)
        compose.onNodeWithTag("detail:play").assertIsFocused()
        compose.runOnIdle { service.resumeItems = ClientResult.Success(ItemPage(listOf(movies[30]) + movies.take(9))) }
        compose.runOnIdle { vm.reload() }
        compose.waitForIdle()
        key(Key.Back)
        compose.onNodeWithTag("home:resume:film-30").assertIsFocused().assertIsDisplayed()
    }

    // HOME-30, rc66 play-through #14: a change found while Home is in front (another device played something) shows at once
    // unless the viewer is along the row; then it waits until they leave it.
    @Test
    fun continueWatchingChangesWhileHomeIsShowingUnlessTheViewerIsAlongIt() {
        val service = CatalogModelsTest.FakeCatalog().apply {
            resumeItems = ClientResult.Success(ItemPage(movies.take(9)))
            nextItems = ClientResult.Success(ItemPage())
        }
        val vm = refreshingHome(service, merged = true)
        compose.onNodeWithTag("home:watching:film-0").assertIsFocused()
        key(Key.DirectionRight)
        key(Key.DirectionLeft)
        compose.onNodeWithTag("home:watching:film-0").assertIsFocused()
        compose.runOnIdle { service.resumeItems = ClientResult.Success(ItemPage(listOf(movies[30]) + movies.take(9))) }
        compose.runOnIdle { vm.reload() }
        compose.onNodeWithTag("home:watching:film-30").assertIsFocused().assertIsDisplayed()

        repeat(2) { key(Key.DirectionRight) }
        compose.onNodeWithTag("home:watching:film-1").assertIsFocused()
        compose.runOnIdle { service.resumeItems = ClientResult.Success(ItemPage(listOf(movies[31], movies[30]) + movies.take(9))) }
        compose.runOnIdle { vm.reload() }
        compose.waitForIdle()
        compose.onNodeWithTag("home:watching:film-31").assertDoesNotExist()
        compose.onNodeWithTag("home:watching:film-1").assertIsFocused()
        key(Key.DirectionUp)
        compose.waitForIdle()
        compose.onNodeWithTag("home:watching:film-31").assertExists()
    }

    // HOME-30: the title under the remote leaves Continue watching while Home is in front (finished in another room). The
    // remote goes to what is first now; the side menu used to open on the account by itself and stay open.
    @Test
    fun aCardThatLeavesWhileHomeIsShowingHandsTheRemoteToTheNextOne() {
        val service = CatalogModelsTest.FakeCatalog().apply {
            resumeItems = ClientResult.Success(ItemPage(movies.take(9)))
            nextItems = ClientResult.Success(ItemPage())
        }
        val vm = refreshingHome(service, merged = true)
        compose.onNodeWithTag("home:watching:film-0").assertIsFocused()
        compose.runOnIdle { service.resumeItems = ClientResult.Success(ItemPage(listOf(movies[30]) + movies.take(9).drop(1))) }
        compose.runOnIdle { vm.reload() }
        compose.waitForIdle()
        compose.onNodeWithTag("home:watching:film-0").assertDoesNotExist()
        compose.onNodeWithTag("home:watching:film-30").assertIsFocused().assertIsDisplayed()

        // A viewer in the side menu stays in it, and finds the new first title when they come back.
        key(Key.DirectionLeft)
        compose.onNodeWithTag("home:home").assertIsFocused()
        compose.runOnIdle { service.resumeItems = ClientResult.Success(ItemPage(listOf(movies[31]) + movies.take(9).drop(1))) }
        compose.runOnIdle { vm.reload() }
        compose.waitForIdle()
        compose.onNodeWithTag("home:watching:film-30").assertDoesNotExist()
        compose.onNodeWithTag("home:home").assertIsFocused()
        key(Key.DirectionRight)
        compose.onNodeWithTag("home:watching:film-31").assertIsFocused().assertIsDisplayed()
    }

    @Test
    fun returningHomeAfterServerRemovesFocusedCardKeepsItsPositionInTheRow() {
        val service = CatalogModelsTest.FakeCatalog().apply {
            resumeItems = ClientResult.Success(ItemPage(movies.take(9)))
            nextItems = ClientResult.Success(ItemPage(listOf(movies[10])))
        }
        refreshingHome(service)
        repeat(5) { key(Key.DirectionRight) }
        compose.onNodeWithTag("home:resume:film-5").assertIsFocused()
        key(Key.DirectionCenter)
        compose.onNodeWithTag("detail:play").assertIsFocused()
        compose.runOnIdle {
            service.resumeItems = ClientResult.Success(ItemPage(movies.take(9).filterNot { it.id == "film-5" }))
            service.nextItems = ClientResult.Success(ItemPage(listOf(movies[21])))
        }
        key(Key.Back)
        compose.onNodeWithTag("home:resume:film-5").assertDoesNotExist()
        assertEquals(
            listOf("home:resume:film-6"),
            compose.onAllNodes(isFocused()).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }
        )
        compose.onNodeWithTag("home:resume:film-6").assertIsFocused().assertIsDisplayed()
        key(Key.DirectionDown)
        compose.onNodeWithTag("home:nextup:film-21").assertIsFocused().assertIsDisplayed()
    }

    @Test
    fun gridRestoresFocusedCardAfterDetailBack() {
        compose.setContent { Harness(start = "grid") }
        compose.onNodeWithTag("grid:film-0").assertIsFocused()
        repeat(4) { key(Key.DirectionDown) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitForIdle()
        // A 960dp window fits six columns after padding and gaps (leg 194); four Down presses reach index 24.
        val selected = "film-25"
        compose.onNodeWithTag("grid:$selected").assertIsFocused().assertIsDisplayed()
        key(Key.DirectionCenter)
        compose.onNodeWithTag("detail:play").assertIsFocused()
        key(Key.Back)
        compose.onNodeWithTag("grid:$selected").assertIsFocused().assertIsDisplayed()
    }

    @Test
    fun removedResumeCardRestoresAnExistingVisibleCard() {
        var state by mutableStateOf(home)
        compose.setContent { Harness(state = state) }
        key(Key.DirectionRight)
        compose.onNodeWithTag("home:resume:film-1").assertIsFocused()
        compose.runOnIdle { state = home.copy(rows = home.rows.map { if (it.key == "resume") it.copy(items = listOf(movies[0])) else it }) }
        compose.onNodeWithTag("home:resume:film-0").assertIsFocused().assertIsDisplayed()
    }

    // A reader's Left and Right prefer the next node in line and otherwise accept any node further that way (FocusFinder's
    // rules, which TalkBack copies over node bounds). A preview key handler never runs under TalkBack on a TV, so these
    // bounds are what holds the row; real TalkBack on an emulator is in the leg's result.
    private val shelves = SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange) and !hasTestTag(HOME_ACTIONS_TAG)

    private fun shelfBounds(index: Int = 0) = compose.onAllNodes(shelves)[index].getUnclippedBoundsInRoot()

    @Test
    fun aReaderRightAtAShelfEndStopsAfterItsLastCard() {
        compose.setContent { Harness() }
        compose.onNodeWithContentDescription("End of Continue watching").assertDoesNotExist()
        repeat(8) { key(Key.DirectionRight) }
        val last = compose.onNodeWithTag("home:resume:film-8").assertIsFocused().getUnclippedBoundsInRoot()
        val stop = compose.onNodeWithContentDescription("End of Continue watching").getUnclippedBoundsInRoot()
        assertEquals(last.right.value, stop.left.value, 1f, "the stop starts where the last card ends")
        assertEquals(shelfBounds().right.value, stop.right.value, 1f, "nothing in this shelf lies beyond the stop")
        assertTrue(stop.top > last.top, "no nearer than the card to a reader moving Down from the heading")
    }

    @Test
    fun aReaderLeftAtAShelfStartStopsBeforeItsFirstCard() {
        compose.setContent { Harness() }
        val first = compose.onNodeWithTag("home:resume:film-0").assertIsFocused().getUnclippedBoundsInRoot()
        val stop = compose.onNodeWithContentDescription("Start of Continue watching").getUnclippedBoundsInRoot()
        assertEquals(first.left.value, stop.right.value, 1f, "the stop ends where the first card starts")
        assertEquals(shelfBounds().left.value, stop.left.value, 1f, "nothing in this shelf lies before the stop")
        assertTrue(stop.top > first.top, "no nearer than the card to a reader moving Down from the heading")
        val heading = compose.onNodeWithText("Continue watching").getUnclippedBoundsInRoot()
        assertTrue(stop.left <= heading.left, "a heading starting further left is a candidate from the stop")
        key(Key.DirectionRight)
        compose.onNodeWithContentDescription("Start of Continue watching").assertDoesNotExist()
    }

    @Test
    fun aRightToLeftShelfMirrorsItsStops() {
        compose.setContent { CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { Harness() } }
        val first = compose.onNodeWithTag("home:resume:film-0").assertIsFocused().getUnclippedBoundsInRoot()
        val stop = compose.onNodeWithContentDescription("Start of Continue watching").getUnclippedBoundsInRoot()
        assertEquals(first.right.value, stop.left.value, 1f)
        assertEquals(shelfBounds().right.value, stop.right.value, 1f)
    }

    @Test
    fun aShortShelfHasBothStopsAndTheyLeaveWithFocus() {
        compose.setContent { Harness(state = home.copy(rows = home.rows.drop(2))) }
        val card = compose.onNodeWithTag("home:libraries:library").assertIsFocused().getUnclippedBoundsInRoot()
        val stop = compose.onNodeWithContentDescription("End of Libraries").getUnclippedBoundsInRoot()
        assertEquals(card.right.value, stop.left.value, 1f)
        compose.onNodeWithContentDescription("Start of Libraries").assertExists()
        assertTrue(stop.right >= shelfBounds(0).right, "Right from the stop has no candidate in the next row")
        // Nothing to activate or to take input focus: OK on a stop can't open anything.
        val noClick = SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick)
        val inert = noClick and SemanticsMatcher.keyNotDefined(SemanticsActions.RequestFocus)
        compose.onNodeWithContentDescription("End of Libraries").assert(inert)
        compose.onNodeWithContentDescription("Start of Libraries").assert(inert)
        // The stops never take input focus: the card keeps it and the keys behave as they do without a reader.
        key(Key.DirectionRight)
        compose.onNodeWithTag("home:libraries:library").assertIsFocused()
        // Left at a shelf's start opens the rail (HOME-24); Right comes back to the card.
        key(Key.DirectionLeft)
        compose.onNodeWithTag("home:home").assertIsFocused()
        key(Key.DirectionRight)
        compose.onNodeWithTag("home:libraries:library").assertIsFocused()
        key(Key.DirectionDown)
        compose.onNodeWithTag("home:latest:library:film-0").assertIsFocused()
        compose.onNodeWithContentDescription("End of Libraries").assertDoesNotExist()
        compose.onNodeWithContentDescription("Start of Libraries").assertDoesNotExist()
    }

    @Test
    fun aStopLeavesWithTheShelfEvenIfItsCardStoppedBeingLast() {
        fun resume(count: Int) = home.copy(rows = home.rows.map { if (it.key == "resume") it.copy(items = movies.take(count)) else it })
        var state by mutableStateOf(resume(2))
        compose.setContent { Harness(state = state) }
        key(Key.DirectionRight)
        compose.onNodeWithTag("home:resume:film-1").assertIsFocused()
        compose.onNodeWithContentDescription("End of Continue watching").assertExists()
        compose.runOnIdle { state = resume(3) }
        compose.waitForIdle()
        compose.onNodeWithTag("home:resume:film-2").assertIsDisplayed()
        compose.onNodeWithTag("home:resume:film-1").assertIsFocused()
        compose.onNodeWithContentDescription("End of Continue watching").assertDoesNotExist()
        key(Key.DirectionRight)
        compose.onNodeWithContentDescription("End of Continue watching").assertExists()
        key(Key.DirectionDown)
        compose.onNodeWithContentDescription("End of Continue watching").assertDoesNotExist()
    }

    @Test
    fun aDetailShelfHoldsAReaderAtBothEnds() {
        val episodes = movies.take(3).map { it.copy(type = "Episode", seriesName = "A Series", indexNumber = 1, parentIndexNumber = 1) }
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CatalogDetail(
                    CatalogDetailState(account, MediaItem("season", "A Season", "Season"), loading = false, episodes = episodes),
                    {},
                    {},
                    {},
                    {},
                    {}
                )
            }
        }
        val first = compose.onNodeWithTag("detail:episodes:film-0")
        first.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.waitForIdle()
        val start = compose.onNodeWithContentDescription("Start of Episodes").getUnclippedBoundsInRoot()
        assertEquals(first.getUnclippedBoundsInRoot().left.value, start.right.value, 1f)
        key(Key.DirectionRight)
        key(Key.DirectionRight)
        val last = compose.onNodeWithTag("detail:episodes:film-2").assertIsFocused().getUnclippedBoundsInRoot()
        val stop = compose.onNodeWithContentDescription("End of Episodes").getUnclippedBoundsInRoot()
        assertEquals(last.right.value, stop.left.value, 1f)
    }

    @Test
    fun coldHomeFocusesTheOrderedRowBeforeThePendingShelvesAnswer() {
        var page by mutableStateOf(CatalogHomeState())
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val nav = rememberNavController()
                NavHost(
                    nav,
                    startDestination = "waiting",
                    enterTransition = { catalogEnterTransition(false, initialState.destination.route, targetState.destination.route) },
                    exitTransition = { catalogExitTransition(false, initialState.destination.route, targetState.destination.route) }
                ) {
                    composable("waiting") {
                        LaunchedEffect(Unit) { nav.navigate("home") }
                    }
                    composable("home") { CatalogHome(page, account, {}, {}, {}, {}) }
                }
            }
        }
        compose.mainClock.advanceTimeBy(64)
        compose.runOnIdle {
            page = home.copy(rows = home.rows.take(1), settling = true)
        }
        // Six frames after publishing. The lower rows are still pending and the old 700 ms transition is still running
        // if it was accidentally left in this route.
        compose.mainClock.advanceTimeBy(96)
        compose.onNodeWithTag("home:resume:film-0").assertIsDisplayed().assertIsFocused()
        assertTrue(page.settling)
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun focusedWatchingCardKeepsItsSlotAndCaptionThroughLaterRowsAndMerge() {
        fun episode(id: String, season: Int, lastPlayedDate: String) = kotlinx.serialization.json.Json {
            ignoreUnknownKeys = true
        }.decodeFromString<MediaItem>(
            """{"Id":"$id","Type":"Episode","Name":"Episode","SeriesId":"$id-series","SeriesName":"Show",
                "ParentIndexNumber":$season,"IndexNumber":1,"UserData":{"LastPlayedDate":"$lastPlayedDate","PlaybackPositionTicks":1000}}"""
        )
        val first = episode("newer", 2, "2026-12-06T12:00:00Z")
        val selected = episode("older", 1, "2026-12-01T10:00:00Z")
        val library = MediaItem("drama", "Drama", "CollectionFolder", collectionType = "tvshows")
        val laterRows = CompletableDeferred<Unit>()
        val merge = CompletableDeferred<Unit>()
        val delivered = CompletableDeferred<Unit>()
        val fake = CatalogModelsTest.FakeCatalog().apply {
            libraryViews = ClientResult.Success(ItemPage(listOf(library)))
            resumeItems = ClientResult.Success(ItemPage(listOf(selected)))
            nextItems = ClientResult.Success(ItemPage(listOf(first)))
            latestItems = mapOf(library.id to ClientResult.Success(movies.take(1)))
            pageBlock = { query ->
                if (query.ids.isEmpty()) {
                    ClientResult.Success(ItemPage())
                } else {
                    merge.await()
                    val series = query.ids.map { MediaItem(it, "Show", "Series", providerIds = mapOf("Tvdb" to "1234")) }
                    delivered.complete(Unit)
                    ClientResult.Success(ItemPage(series))
                }
            }
        }
        val service = object : app.pictureshow.core.CatalogService by fake {
            override suspend fun latest(account: Account, parentId: String): ClientResult<List<MediaItem>> {
                laterRows.await()
                return fake.latest(account, parentId)
            }
        }
        val accounts = AccountStore(object : TextPersistence {
            override suspend fun read(): String? = null
            override suspend fun write(value: String) = Unit
        })
        lateinit var vm: CatalogHomeViewModel
        compose.runOnIdle {
            vm = CatalogHomeViewModel(account, CatalogSession(service, accounts))
            stores += ViewModelStore().also { it.put("home", vm) }
        }
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val screen by vm.state.collectAsStateWithLifecycle()
                CatalogHome(
                    screen,
                    account,
                    {},
                    {},
                    {},
                    {},
                    onWatchingInView = vm::watchingInView,
                    onRowsInView = vm::rowsInView
                )
            }
        }
        compose.onNodeWithTag("home:watching:newer").assertIsFocused()
        key(Key.DirectionRight)
        val card = compose.onNodeWithTag("home:watching:older").assertIsFocused()
        val bounds = card.getUnclippedBoundsInRoot()
        val caption = vm.state.value.rows.first().captions[selected.id]
        laterRows.complete(Unit)
        compose.waitUntil { !vm.state.value.settling }
        merge.complete(Unit)
        compose.waitUntil { delivered.isCompleted }
        compose.waitForIdle()
        assertEquals(1, vm.state.value.rows.first().items.indexOfFirst { it.id == selected.id })
        assertEquals(caption, vm.state.value.rows.first().captions[selected.id])
        assertEquals(bounds, card.assertIsFocused().getUnclippedBoundsInRoot())
    }

    @Test
    fun backFromSettingsKeepsTheLastShelfsOriginalTop() {
        val lastShelf = HomeRow("final-wide", "One last shelf", movies.take(4), wide = true)
        compose.setContent { Harness(state = home.copy(rows = home.rows.dropLast(1) + lastShelf)) }
        repeat(3) { key(Key.DirectionDown) }
        val anchor = compose.onNodeWithTag("home:final-wide:film-0").assertIsFocused()
        val before = anchor.getUnclippedBoundsInRoot()
        compose.onNodeWithTag("home:settings").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        key(Key.DirectionCenter)
        compose.onNodeWithTag("settings:group:Account").assertIsFocused()
        key(Key.Back)
        compose.onNodeWithTag("home:settings").assertIsFocused()
        assertEquals(before.top.value, anchor.assertIsDisplayed().getUnclippedBoundsInRoot().top.value, 1f)
    }

    @Test
    fun backFromARailDestinationLeavesHomeWhereItWasScrolled() {
        compose.setContent { Harness() }
        repeat(8) { key(Key.DirectionDown) }
        val last = "home:latest:library:film-0"
        val left = compose.onNodeWithTag(last).assertIsFocused().assertIsDisplayed().getUnclippedBoundsInRoot()
        compose.onNodeWithTag("home:settings").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        key(Key.DirectionCenter)
        compose.onNodeWithTag("settings:group:Account").assertIsFocused()
        key(Key.Back)
        compose.onNodeWithTag("home:settings").assertIsFocused()
        // The rail entry takes the remote back; the shelves stay where the viewer left them rather than jumping to the
        // top (it used to scroll Home to its header first, a visible jump on every return from Settings).
        val back = compose.onNodeWithTag(last).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(left.top.value, back.top.value, 1f)
    }

    @Test
    fun returningFromRequestsFocusesSearchWhenSeerrWasDisconnected() {
        var connected by mutableStateOf(true)
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val nav = rememberNavController()
                NavHost(nav, startDestination = "home") {
                    composable("home") {
                        val openRequests: (() -> Unit)? = if (connected) ({ nav.navigate("requests") }) else null
                        CatalogHome(home, account, {}, {}, {}, {}, onRequests = openRequests)
                    }
                    composable("requests") {
                        Button(onClick = {
                            connected = false
                            nav.popBackStack()
                        }) { Text("Disconnect") }
                    }
                }
            }
        }
        compose.onNodeWithTag("home:requests").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithTag("home:requests").assertIsFocused()
        key(Key.DirectionCenter)
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Disconnect").performSemanticsAction(SemanticsActions.OnClick)
        // Allow the return transition to finish, before the stale requester's 1.5 s retry can time out.
        compose.mainClock.advanceTimeBy(800)
        compose.onNodeWithTag("home:requests").assertDoesNotExist()
        compose.onNodeWithTag("home:search").assertIsFocused()
    }

    @Test
    fun settingsIsReachedInTheRailAndBackRestoresItsButton() {
        compose.setContent { Harness(state = home.copy(rows = home.rows.drop(2))) }
        // Settings moved from beside Sign out to beside Search (usability report, leg 26), then into the rail (HOME-24).
        key(Key.DirectionUp)
        compose.onNodeWithTag("home:search").assertIsFocused()
        repeat(12) {
            if (compose.onNodeWithTag("home:settings").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) != true) {
                key(Key.DirectionDown)
            }
        }
        compose.onNodeWithTag("home:settings").assertIsFocused()
        key(Key.DirectionCenter)
        compose.onNodeWithTag("settings:group:Account").assertIsFocused()
        key(Key.Back)
        compose.onNodeWithTag("home:settings").assertIsFocused().assertIsDisplayed()
    }

    /** Up from the top of the side menu is Settings at its foot, and Down from there the account again. */
    @Test
    fun freshAccountCanReachProfileAndSignOutWithOnlyDpad() {
        compose.setContent { Harness(state = home.copy(rows = home.rows.drop(2))) }
        compose.onNodeWithTag("home:libraries:library").assertIsFocused()
        key(Key.DirectionLeft)
        repeat(6) {
            if (compose.onNodeWithTag("home:account").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) != true) {
                key(Key.DirectionUp)
            }
        }
        compose.onNodeWithTag("home:account").assertIsFocused()
        key(Key.DirectionUp)
        compose.onNodeWithTag("home:settings").assertIsFocused().assertIsDisplayed()
        key(Key.DirectionDown)
        compose.onNodeWithTag("home:account").assertIsFocused()
        key(Key.DirectionCenter)
        compose.onNodeWithTag("home:account:sign-out").assertExists()
    }

    /** review-f1 #11: back up to the first shelf, a refresh error above it stays on screen. */
    @Test
    fun theRefreshErrorStaysAboveTheFirstShelfOnTheWayBackUp() {
        compose.setContent { Harness(state = home.copy(error = "Couldn't refresh your home.")) }
        compose.onNodeWithTag("home:resume:film-0").assertIsFocused()
        key(Key.DirectionDown)
        compose.onNodeWithTag("home:nextup:film-0").assertIsFocused()
        key(Key.DirectionDown)
        key(Key.DirectionUp)
        key(Key.DirectionUp)
        compose.onNodeWithTag("home:resume:film-0").assertIsFocused()
        compose.onNodeWithText("Couldn't refresh your home.").assertIsDisplayed()
    }
}
