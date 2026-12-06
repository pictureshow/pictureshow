/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.lifecycle.ViewModelStore
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ItemPage
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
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
    private val service = object : app.pictureshow.core.CatalogService by fake {
        override suspend fun latest(account: Account, parentId: String): ClientResult<List<MediaItem>> {
            if (holdLatest) heldLatest.await()
            return fake.latest(account, parentId)
        }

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

    private object NoPersistence : TextPersistence {
        override suspend fun read(): String? = null
        override suspend fun write(value: String) {}
    }
}
