/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.lifecycle.ViewModelStore
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ClientResult
import app.pictureshow.core.HomePreferences
import app.pictureshow.core.ItemPage
import app.pictureshow.core.MediaItem
import app.pictureshow.core.NextUpRule
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import app.pictureshow.core.homePreferencesDocument
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import org.junit.Rule

/** HOME-14: Home shows its top rows while slower rows below them are still being read. */
@OptIn(ExperimentalCoroutinesApi::class)
class CatalogHomeProgressiveTest {
    @get:Rule
    val timeLimit = PerTestTimeLimit(180)

    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake")
    private val film = MediaItem("film", "Invented film", "Movie")
    private val newest = MediaItem("newest", "Invented newest", "Movie")
    private val movies = MediaItem("movies", "Movies", "CollectionFolder", collectionType = "movies")
    private val fake = CatalogModelsTest.FakeCatalog().apply {
        libraryViews = ClientResult.Success(ItemPage(listOf(movies)))
        resumeItems = ClientResult.Success(ItemPage(listOf(film)))
        latestItems = mapOf("movies" to ClientResult.Success(listOf(newest)))
    }
    private val heldLatest = CompletableDeferred<Unit>()
    private val heldResume = CompletableDeferred<Unit>()
    private var holdLatest = true
    private var holdResume = false
    private val heldLatestFor = mutableMapOf<String, CompletableDeferred<Unit>>()
    private val heldAncestors = CompletableDeferred<Unit>()
    private val service = object : app.pictureshow.core.CatalogService by fake, app.pictureshow.core.SearchService {
        override suspend fun latest(account: Account, parentId: String): ClientResult<List<MediaItem>> {
            if (holdLatest) heldLatest.await()
            heldLatestFor[parentId]?.await()
            return fake.latest(account, parentId)
        }

        // HOME-13's library names: the one read Home makes after every row has answered.
        override suspend fun searchAncestors(account: Account, itemId: String): ClientResult<List<MediaItem>> {
            heldAncestors.await()
            return ClientResult.Success(listOf(movies))
        }

        override suspend fun search(account: Account, query: String, kind: app.pictureshow.core.SearchKind): ClientResult<ItemPage> =
            ClientResult.Success(ItemPage())

        override suspend fun personItems(account: Account, personId: String, startIndex: Int, limit: Int): ClientResult<ItemPage> =
            ClientResult.Success(ItemPage())

        override suspend fun resume(account: Account): ClientResult<ItemPage> {
            if (holdResume) heldResume.await()
            return fake.resume(account)
        }
    }
    private val session = CatalogSession(service, AccountStore(NoPersistence))

    @BeforeTest fun setup() = Dispatchers.setMain(dispatcher)

    @AfterTest fun teardown() {
        store.clear()
        Dispatchers.resetMain()
    }

    @Test fun theTopRowShowsWhileALaterRowIsStillBeingRead() = runTest(dispatcher) {
        val vm = CatalogHomeViewModel(account, session).also { store.put("home", it) }
        runCurrent()
        val early = vm.state.value
        assertEquals(listOf("watching"), early.rows.map { it.key }, "Continue watching paints before Latest answers")
        assertFalse(early.loading)
        assertTrue(early.settling)
        assertFalse(early.preferencesReady, "The editor and landing wait for the settled page")
        heldLatest.complete(Unit)
        runCurrent()
        val settled = vm.state.value
        assertEquals(listOf("watching", "latest:movies", "libraries"), settled.rows.map { it.key })
        assertFalse(settled.settling)
        assertTrue(settled.preferencesReady)
    }

    @Test fun aSlowRowAboveHoldsBackTheRowsBelowIt() = runTest(dispatcher) {
        holdLatest = false
        holdResume = true
        val vm = CatalogHomeViewModel(account, session).also { store.put("home", it) }
        runCurrent()
        assertTrue(vm.state.value.rows.isEmpty(), "Latest must not paint above where Continue watching will land")
        assertTrue(vm.state.value.loading)
        heldResume.complete(Unit)
        runCurrent()
        assertEquals(listOf("watching", "latest:movies", "libraries"), vm.state.value.rows.map { it.key })
    }

    @Test fun latestStartsAtViewsButPublishesInPreferenceOrder() = runTest(dispatcher) {
        holdLatest = false
        val latestStarted = CompletableDeferred<Unit>()
        val preferences = CompletableDeferred<Unit>()
        val orderedService = object : app.pictureshow.core.CatalogService by service {
            override suspend fun latest(account: Account, parentId: String): ClientResult<List<MediaItem>> {
                latestStarted.complete(Unit)
                return fake.latest(account, parentId)
            }

            override suspend fun displayPreferences(account: Account): ClientResult<JsonObject> {
                preferences.await()
                val layout = HomePreferences(order = listOf("latest:movies", "watching"))
                return ClientResult.Success(homePreferencesDocument(JsonObject(emptyMap()), layout))
            }
        }
        val vm = CatalogHomeViewModel(account, CatalogSession(orderedService, AccountStore(NoPersistence))).also { store.put("home", it) }
        runCurrent()
        assertTrue(latestStarted.isCompleted)
        assertTrue(vm.state.value.rows.isEmpty())
        preferences.complete(Unit)
        runCurrent()
        assertEquals(listOf("latest:movies", "watching", "libraries"), vm.state.value.rows.map { it.key })
    }

    @Test fun aPageThatShowsRowsIsReplacedOnceWhenEveryReadHasAnswered() = runTest(dispatcher) {
        holdLatest = false
        val vm = CatalogHomeViewModel(account, session).also { store.put("home", it) }
        runCurrent()
        val before = vm.state.value.rows
        assertEquals(listOf("watching", "latest:movies", "libraries"), before.map { it.key })
        holdLatest = true
        fake.resumeItems = ClientResult.Success(ItemPage())
        vm.reload()
        runCurrent()
        assertEquals(before, vm.state.value.rows, "A reload keeps the page whole until it settles")
        assertFalse(vm.state.value.settling)
        heldLatest.complete(Unit)
        runCurrent()
        assertEquals(listOf("latest:movies", "libraries"), vm.state.value.rows.map { it.key })
    }

    @Test fun theLastRowsShowBeforeTheLibraryNamesAreRead() = runTest(dispatcher) {
        // The same film in another library makes Continue watching name its library (HOME-13), which takes a read.
        fake.latestItems = mapOf("movies" to ClientResult.Success(listOf(MediaItem("film-4k", film.name, "Movie"))))
        val vm = CatalogHomeViewModel(account, session).also { store.put("home", it) }
        runCurrent()
        assertEquals(listOf("watching"), vm.state.value.rows.map { it.key })
        heldLatest.complete(Unit)
        runCurrent()
        val filled = vm.state.value
        assertEquals(listOf("watching", "latest:movies", "libraries"), filled.rows.map { it.key }, "Latest waits for no names")
        assertTrue(filled.settling)
        heldAncestors.complete(Unit)
        runCurrent()
        val settled = vm.state.value
        assertFalse(settled.settling)
        assertEquals(mapOf("film" to "Movies"), settled.rows.first { it.key == "watching" }.libraryNames)
    }

    @Test fun aReloadWhileThePageFillsInKeepsFillingItIn() = runTest(dispatcher) {
        val shows = MediaItem("shows", "Shows", "CollectionFolder", collectionType = "tvshows")
        fake.libraryViews = ClientResult.Success(ItemPage(listOf(movies, shows)))
        fake.latestItems = mapOf(
            "movies" to ClientResult.Success(listOf(newest)),
            "shows" to ClientResult.Success(listOf(MediaItem("series", "Invented series", "Series")))
        )
        holdLatest = false
        val moviesRead = CompletableDeferred<Unit>().also { heldLatestFor["movies"] = it }
        val showsRead = CompletableDeferred<Unit>().also { heldLatestFor["shows"] = it }
        val vm = CatalogHomeViewModel(account, session).also { store.put("home", it) }
        runCurrent()
        assertEquals(listOf("watching"), vm.state.value.rows.map { it.key })
        vm.reload() // a change arriving during a cold start
        runCurrent()
        assertEquals(listOf("watching"), vm.state.value.rows.map { it.key }, "The reload takes no row off the screen")
        moviesRead.complete(Unit)
        runCurrent()
        assertEquals(
            listOf("watching", "latest:movies"),
            vm.state.value.rows.map { it.key },
            "A row the reload completes shows while a row below it is still being read"
        )
        assertTrue(vm.state.value.settling)
        showsRead.complete(Unit)
        runCurrent()
        assertEquals(listOf("watching", "latest:movies", "latest:shows", "libraries"), vm.state.value.rows.map { it.key })
        assertFalse(vm.state.value.settling)
    }

    /** The rule changed on another device: this Home shows Next up by the rule it just loaded, not by the one it had. */
    @Test fun nextUpFollowsTheRuleHomeJustLoaded() = runTest(dispatcher) {
        holdLatest = false
        val asked = mutableListOf<NextUpRule>()
        val rule = NextUpRule(30, true)
        val other = object : app.pictureshow.core.CatalogService by service {
            override suspend fun nextUpRow(account: Account, rule: NextUpRule, parentId: String): ClientResult<ItemPage> {
                asked += rule
                val name = if (rule.rewatches) "again" else "stale"
                return ClientResult.Success(ItemPage(listOf(MediaItem(name, name, "Episode", seriesId = "series-$name"))))
            }

            override suspend fun displayPreferences(account: Account): ClientResult<JsonObject> =
                ClientResult.Success(homePreferencesDocument(JsonObject(emptyMap()), HomePreferences(nextUp = rule)))
        }
        val vm = CatalogHomeViewModel(account, CatalogSession(other, AccountStore(NoPersistence))).also { store.put("home", it) }
        runCurrent()
        assertEquals(listOf(NextUpRule(), rule), asked)
        val shown = vm.state.value.rows.flatMap { it.items }.map { it.id }
        assertTrue("again" in shown && "stale" !in shown, shown.toString())
    }

    private object NoPersistence : TextPersistence {
        override suspend fun read(): String? = null
        override suspend fun write(value: String) {}
    }
}
