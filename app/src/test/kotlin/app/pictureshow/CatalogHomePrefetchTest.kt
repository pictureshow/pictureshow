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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Rule

/**
 * A cold start opens Home ~0.4-0.6 s after the app knows the viewer is going there (projector, rc47). The app starts
 * Home's first server reads at that moment and Home's first load takes them, once, for the same viewer and only while
 * nothing has changed since.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CatalogHomePrefetchTest {
    @get:Rule
    val timeLimit = PerTestTimeLimit(180)

    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake")
    private val other = Account(Server("s", "Test", "https://example.test", "12"), User("u2", "Other viewer"), "fake2")
    private val film = MediaItem("film", "Invented film", "Movie")
    private val movies = MediaItem("movies", "Movies", "CollectionFolder", collectionType = "movies")
    private val service = CatalogModelsTest.FakeCatalog().apply {
        libraryViews = ClientResult.Success(ItemPage(listOf(movies)))
        resumeItems = ClientResult.Success(ItemPage(listOf(film)))
    }
    private val session = CatalogSession(
        service,
        AccountStore(object : TextPersistence {
            override suspend fun read(): String? = null
            override suspend fun write(value: String) {}
        })
    )

    @BeforeTest fun setup() = Dispatchers.setMain(dispatcher)

    @AfterTest fun teardown() {
        store.clear()
        Dispatchers.resetMain()
    }

    private fun home(viewer: Account = account) = CatalogHomeViewModel(viewer, session).also { store.put(viewer.key, it) }

    @Test fun homeTakesTheReadsAlreadyStarted() = runTest(dispatcher) {
        session.prefetchHome(account, backgroundScope)
        runCurrent()
        assertEquals(1, service.resumeCalls)
        val vm = home()
        runCurrent()
        assertEquals(1, service.resumeCalls, "Home doesn't ask again for what was already asked")
        assertEquals(1, service.nextSeries.size)
        assertEquals(listOf(film), vm.state.value.rows.first { it.key == "watching" }.items)
        assertEquals(listOf(movies), vm.state.value.libraries)
    }

    @Test fun anotherViewerReadsTheirOwn() = runTest(dispatcher) {
        session.prefetchHome(account, backgroundScope)
        runCurrent()
        home(other)
        runCurrent()
        assertEquals(2, service.resumeCalls)
    }

    @Test fun onlyTheFirstLoadTakesThem() = runTest(dispatcher) {
        session.prefetchHome(account, backgroundScope)
        val vm = home()
        runCurrent()
        assertEquals(1, service.resumeCalls)
        vm.reload()
        runCurrent()
        assertEquals(2, service.resumeCalls, "A later reload reads afresh")
        home(other)
        runCurrent()
        assertEquals(3, service.resumeCalls)
    }

    @Test fun aChangeAfterThePrefetchMakesHomeReadAgain() = runTest(dispatcher) {
        session.prefetchHome(account, backgroundScope)
        runCurrent()
        session.changed(film.copy(name = "Invented film, watched"))
        home()
        runCurrent()
        assertEquals(2, service.resumeCalls, "Reads started before a change can be out of date")
    }

    @Test fun aCancelledPrefetchLeavesHomeToReadItself() = runTest(dispatcher) {
        val scope = CoroutineScope(dispatcher + Job())
        session.prefetchHome(account, scope)
        scope.coroutineContext[Job]!!.cancel()
        val vm = home()
        runCurrent()
        assertEquals(1, service.resumeCalls)
        assertEquals(listOf(film), vm.state.value.rows.first { it.key == "watching" }.items)
        assertTrue(vm.state.value.error == null)
    }

    @Test fun anOldPrefetchIsDropped() = runTest(dispatcher) {
        session.prefetchHome(account, backgroundScope, nowMillis = 1_000)
        assertNull(session.takeHomePrefetch(account, nowMillis = 1_000 + HOME_PREFETCH_MAX_AGE_MILLIS + 1))
        session.prefetchHome(account, backgroundScope, nowMillis = 1_000)
        assertNull(session.takeHomePrefetch(other, nowMillis = 1_000))
        assertNotNull(session.takeHomePrefetch(account, nowMillis = 2_000))
        assertNull(session.takeHomePrefetch(account, nowMillis = 2_000), "Taken once")
    }
}
