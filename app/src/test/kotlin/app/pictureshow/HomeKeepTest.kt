/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.lifecycle.ViewModelStore
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.HomePreferences
import app.pictureshow.core.HomeRow
import app.pictureshow.core.ItemPage
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import app.pictureshow.core.Words
import app.pictureshow.core.homePreferencesDocument
import app.pictureshow.core.keptHome
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.rules.TemporaryFolder

/** HOME-31: Home opens on what it showed last, for the viewer it was shown to and nobody else. */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeKeepTest {
    @get:Rule
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule
    val folder = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val server = Server("s", "Test", "https://example.test", "12")
    private val account = Account(server, User("u", "Viewer"), "secret-token")
    private val other = Account(server, User("child", "Child"), "other-token")
    private val film = MediaItem("film", "Invented film", "Movie", userData = ItemUserData(playbackPositionTicks = 1_000))
    private val newest = MediaItem("newest", "Invented newest", "Movie")
    private val movies = MediaItem("movies", "Movies", "CollectionFolder", collectionType = "movies")
    private val accounts = AccountStore(MemoryPersistence())
    private var gate: CompletableDeferred<Unit>? = null
    private var playing = false
    private var layout = HomePreferences()
    private val fake = CatalogModelsTest.FakeCatalog().apply {
        libraryViews = ClientResult.Success(ItemPage(listOf(movies)))
        resumeItems = ClientResult.Success(ItemPage(listOf(film)))
        latestItems = mapOf("movies" to ClientResult.Success(listOf(newest)))
    }
    private val service = object : app.pictureshow.core.CatalogService by fake {
        override suspend fun resume(account: Account): ClientResult<ItemPage> {
            gate?.await()
            return fake.resume(account)
        }

        override suspend fun displayPreferences(account: Account): ClientResult<JsonObject> =
            ClientResult.Success(homePreferencesDocument(JsonObject(emptyMap()), layout))
    }

    @BeforeTest fun setup() = Dispatchers.setMain(dispatcher)

    @AfterTest fun teardown() {
        store.clear()
        Dispatchers.resetMain()
        LiveTvOfferCache.clear()
    }

    private val directory get() = File(folder.root, "home")
    private val kept get() = directory.listFiles().orEmpty().toList()

    /** One start of the app: nothing in memory from the one before. */
    private fun TestScope.launchApp() =
        HomeKeep(directory, accounts, CoroutineScope(backgroundScope.coroutineContext), dispatcher, { playing }).also { it.start() }

    private var opened = 0

    private fun home(keep: HomeKeep, viewer: Account = account) =
        CatalogHomeViewModel(viewer, CatalogSession(service, accounts), keep).also { store.put("home${opened++}", it) }

    private fun CatalogHomeViewModel.cards() = state.value.rows.associate { row -> row.key to row.items.map { it.id } }

    @Test fun aHomeInAnotherLanguageIsNotOpenedOn() = runTest(dispatcher) {
        accounts.remember(account)
        val keep = launchApp()
        home(keep)
        runCurrent()
        assertNotNull(keep.held(account))
        try {
            Words.use(Words.TEST)
            assertNull(keep.held(account), "Still in memory, with its rows named in English")
            assertNull(keep.read(account))
        } finally {
            Words.use(Words.ENGLISH)
        }
        assertNotNull(keep.held(account))
    }

    @Test fun aLaunchOpensOnTheLastHomeAndTheFreshOneReplacesItInPlace() = runTest(dispatcher) {
        accounts.remember(account)
        val first = home(launchApp())
        runCurrent()
        val shown = first.state.value
        assertFalse(shown.kept)
        assertEquals(1, kept.size)

        // Watched on another device, and a new film, since then.
        fake.resumeItems = ClientResult.Success(ItemPage(listOf(film.copy(userData = ItemUserData(playbackPositionTicks = 9_000)))))
        fake.latestItems = mapOf("movies" to ClientResult.Success(listOf(MediaItem("added", "Added", "Movie"), newest)))
        gate = CompletableDeferred()
        val keep = launchApp()
        runCurrent()
        val second = home(keep)
        assertEquals(shown.rows, second.state.value.rows, "There before anything ran: the first frame has it")
        assertTrue(second.state.value.kept)
        assertFalse(second.state.value.loading)
        assertEquals(listOf("movies"), second.state.value.railLibraries?.map { it.id })
        runCurrent()
        assertEquals(shown.rows, second.state.value.rows, "The server hasn't answered and nothing on the page changed")
        assertFalse(second.state.value.preferencesReady, "The editor waits for the read")

        gate?.complete(Unit)
        runCurrent()
        val fresh = second.state.value
        assertFalse(fresh.kept)
        assertEquals(9_000, fresh.rows.first().items.single().userData.playbackPositionTicks)
        assertEquals(listOf("added", "newest"), second.cards()["latest:movies"])
        assertEquals(second.state.value.rows, launchApp().read(account)?.rows, "And that is what the next launch opens on")
    }

    @Test fun aHomeStillBeingReadFromDiskShowsBeforeTheServerAnswers() = runTest(dispatcher) {
        accounts.remember(account)
        home(launchApp())
        runCurrent()
        gate = CompletableDeferred()
        // Not started: the page is there first and asks for the file itself.
        val keep = HomeKeep(directory, accounts, backgroundScope, dispatcher)
        val vm = home(keep)
        assertTrue(vm.state.value.loading)
        runCurrent()
        assertEquals(listOf("watching", "latest:movies", "libraries"), vm.state.value.rows.map { it.key })
        assertTrue(vm.state.value.kept)
    }

    @Test fun anotherViewerNeverSeesIt() = runTest(dispatcher) {
        accounts.remember(other)
        accounts.remember(account)
        val keep = launchApp()
        home(keep)
        runCurrent()
        gate = CompletableDeferred()
        accounts.select(other.key)
        val theirs = home(keep, other)
        assertTrue(theirs.state.value.rows.isEmpty())
        runCurrent()
        assertTrue(theirs.state.value.rows.isEmpty(), "Nothing until this viewer's own first shelf is read")
        // Not even from a file that sits under their name.
        val mine = kept.single()
        gate?.complete(Unit)
        runCurrent()
        kept.single { it != mine }.writeText(mine.readText())
        assertNull(launchApp().read(other))
    }

    @Test fun signingOutRemovingTheViewerAndRemovingTheServerDeleteIt() = runTest(dispatcher) {
        val endings: List<suspend () -> Unit> = listOf(
            { accounts.signOutKeepingAccount(account.key) },
            { accounts.removeAccount(account.key) },
            { accounts.removeServer(server) }
        )
        for (end in endings) {
            accounts.remember(account)
            val keep = launchApp()
            home(keep)
            runCurrent()
            assertEquals(1, kept.size)
            end()
            // A Home read that outlives the session keeps nothing.
            keep.keep(account, homeOf(film))
            runCurrent()
            assertTrue(kept.isEmpty())
            assertNull(keep.held(account))
            assertNull(keep.read(account))
        }
    }

    /** The app was killed between the sign-out and the delete. */
    @Test fun aLaunchDeletesWhatASignedOutViewerLeft() = runTest(dispatcher) {
        accounts.remember(account)
        home(launchApp())
        runCurrent()
        val left = kept.single().readText()
        accounts.signOutKeepingAccount(account.key)
        runCurrent()
        directory.mkdirs()
        File(directory, "left").writeText(left)
        launchApp()
        runCurrent()
        assertTrue(kept.isEmpty())
    }

    @Test fun theFileHoldsNoTokenAndNamesNobody() = runTest(dispatcher) {
        accounts.remember(account)
        home(launchApp())
        runCurrent()
        val file = kept.single()
        assertFalse("secret-token" in file.readText())
        assertTrue(file.name.matches(Regex("[0-9a-f]{64}")))
    }

    @Test fun anOldFormatIsIgnoredOnceThenReplaced() = runTest(dispatcher) {
        accounts.remember(account)
        home(launchApp())
        runCurrent()
        val file = kept.single()
        file.writeText("0\n" + file.readText().substringAfter('\n'))
        val keep = launchApp()
        runCurrent()
        val vm = home(keep)
        assertTrue(vm.state.value.loading)
        runCurrent()
        assertFalse(vm.state.value.loading)
        assertNotNull(launchApp().read(account))
    }

    @Test fun aServerOutOfReachKeepsItAndSaysSo() = runTest(dispatcher) {
        accounts.remember(account)
        home(launchApp())
        runCurrent()
        val before = kept.single().readText()
        val gone = ClientResult.Failure(ClientError(ErrorKind.NETWORK, "Could not reach the server."))
        fake.libraryViews = gone
        fake.resumeItems = gone
        fake.nextItems = gone
        val vm = home(launchApp())
        runCurrent()
        val state = vm.state.value
        assertEquals(listOf("watching", "latest:movies", "libraries"), state.rows.map { it.key })
        assertTrue(state.unreachable)
        assertNotNull(state.error)
        assertEquals(before, kept.single().readText())
    }

    @Test fun nothingIsWrittenWhileSomethingPlays() = runTest(dispatcher) {
        accounts.remember(account)
        playing = true
        home(launchApp())
        runCurrent()
        advanceTimeBy(60_000)
        assertTrue(kept.isEmpty())
        playing = false
        advanceTimeBy(6_000)
        assertEquals(1, kept.size)
    }

    @Test fun anEmptyHomeLeavesNothingToOpenOn() = runTest(dispatcher) {
        accounts.remember(account)
        home(launchApp())
        runCurrent()
        fake.libraryViews = ClientResult.Success(ItemPage())
        fake.resumeItems = ClientResult.Success(ItemPage())
        val vm = home(launchApp())
        runCurrent()
        assertTrue(vm.state.value.rows.isEmpty())
        assertTrue(kept.isEmpty())
    }

    @Test fun theKeptHomeKnowsWhereToOpen() = runTest(dispatcher) {
        accounts.remember(account)
        layout = HomePreferences(landing = "libraries")
        home(launchApp())
        runCurrent()
        val keep = launchApp()
        runCurrent()
        val state = home(keep).state.value
        assertTrue(state.kept)
        assertEquals("libraries", state.preferences.landing)
        assertEquals(listOf("movies"), state.libraries.map { it.id })
    }

    /** The kept row holds fewer cards than the full one: the viewer along it gets the rest without leaving it. */
    @Test fun moreCardsAfterTheKeptOnesJoinARowTheViewerIsOn() = runTest(dispatcher) {
        accounts.remember(account)
        home(launchApp())
        runCurrent()
        gate = CompletableDeferred()
        val keep = launchApp()
        runCurrent()
        val vm = home(keep)
        vm.watchingInView(true)
        fake.resumeItems = ClientResult.Success(ItemPage(listOf(film, MediaItem("second", "Second", "Movie"))))
        gate?.complete(Unit)
        runCurrent()
        assertEquals(listOf("film", "second"), vm.cards()["watching"])
        // A row that changed in front of them still waits.
        fake.resumeItems = ClientResult.Success(ItemPage(listOf(MediaItem("third", "Third", "Movie"), film)))
        vm.reload()
        runCurrent()
        assertEquals(listOf("film", "second"), vm.cards()["watching"])
    }

    private fun homeOf(vararg items: MediaItem) = keptHome(
        account,
        listOf(HomeRow("watching", "Continue watching", items.toList())),
        emptyList(),
        emptyList(),
        "home",
        app.pictureshow.core.HomeWatchingEvidence(),
        null
    )

    private class MemoryPersistence : TextPersistence {
        private var value: String? = null
        override suspend fun read() = value
        override suspend fun write(value: String) {
            this.value = value
        }
    }
}
