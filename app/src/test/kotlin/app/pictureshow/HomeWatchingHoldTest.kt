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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.Rule

/**
 * Home publishes first and reads series evidence after (F2b), which can change Continue watching once the viewer can
 * already see it. The change waits while the row is on screen, and a return to Home starts from what was learnt.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeWatchingHoldTest {
    @get:Rule
    val timeLimit = PerTestTimeLimit(180)

    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake")
    private val json = Json { ignoreUnknownKeys = true }
    private fun item(text: String) = json.decodeFromString<MediaItem>(text)

    // The same show in two libraries (spec home-merge-trusted-cross-library-series): one card once the evidence is read.
    private val copyA = item(
        """{"Id":"copy-a","Type":"Episode","Name":"copy-a","SeriesId":"copy-a-series","SeriesName":"Show","ParentIndexNumber":1,
        "IndexNumber":1,"UserData":{"LastPlayedDate":"2026-12-01T10:00:00Z","PlaybackPositionTicks":1000}}"""
    )
    private val copyB = item(
        """{"Id":"copy-b","Type":"Episode","Name":"copy-b","SeriesId":"copy-b-series","SeriesName":"Show","ParentIndexNumber":2,
        "IndexNumber":2,"UserData":{"LastPlayedDate":"2026-12-06T12:00:00Z","PlaybackPositionTicks":2000}}"""
    )
    private val series = listOf(
        item("""{"Id":"copy-a-series","Type":"Series","Name":"Show","ProviderIds":{"Tvdb":"1234"}}"""),
        item("""{"Id":"copy-b-series","Type":"Series","Name":"Show","ProviderIds":{"tvdb":"1234"}}""")
    )
    private val fake = CatalogModelsTest.FakeCatalog().apply {
        resumeItems = ClientResult.Success(ItemPage(listOf(copyA)))
        nextItems = ClientResult.Success(ItemPage(listOf(copyB)))
        pageBlock = { query -> ClientResult.Success(ItemPage(if (query.ids.isNotEmpty()) series else emptyList())) }
    }
    private val session = CatalogSession(fake, AccountStore(NoPersistence))

    @BeforeTest fun setup() = Dispatchers.setMain(dispatcher)

    @AfterTest fun teardown() {
        store.clear()
        Dispatchers.resetMain()
    }

    private fun CatalogHomeViewModel.watching() = state.value.rows.firstOrNull { it.key == "watching" }?.items?.map { it.id }

    @Test fun theEvidenceMergeWaitsWhileContinueWatchingIsOnScreen() = runTest(dispatcher) {
        val vm = CatalogHomeViewModel(account, session).also { store.put("home", it) }
        vm.watchingInView(true)
        runCurrent()
        assertEquals(listOf("copy-b", "copy-a"), vm.watching(), "The row the viewer is looking at doesn't change under them")
        vm.watchingInView(false)
        runCurrent()
        assertEquals(listOf("copy-b"), vm.watching(), "Off screen, the merge lands")

        // Back to Home: the reload starts from the evidence it already has, so the row never shows both copies again.
        val seen = mutableListOf<List<String>?>()
        val watch = backgroundScope.launch { vm.state.collect { seen += vm.watching() } }
        vm.watchingInView(true)
        vm.reload()
        runCurrent()
        watch.cancel()
        assertEquals(listOf(listOf("copy-b")), seen.distinct())
    }

    @Test fun onScreenReloadHoldsCachedEvidenceUntilWatchingLeavesView() = runTest(dispatcher) {
        val vm = CatalogHomeViewModel(account, session).also { store.put("home", it) }
        vm.watchingInView(true)
        vm.rowsInView(setOf("watching"))
        runCurrent()
        val visible = listOf("copy-b", "copy-a")
        assertEquals(visible, vm.watching())

        fake.nextItems = ClientResult.Success(ItemPage(listOf(copyB.copy(id = "copy-c"))))
        val seen = mutableListOf<List<String>?>()
        val observer = backgroundScope.launch { vm.state.collect { seen += vm.watching() } }
        vm.reload()
        runCurrent()
        assertEquals(listOf(visible), seen.distinct(), "The settled reload must preserve the row already in view")
        assertEquals(visible, vm.watching())

        vm.watchingInView(false)
        vm.rowsInView(emptySet())
        assertEquals(listOf("copy-c"), vm.watching(), "Leaving the row applies the newer reload, not the original hold")
        observer.cancel()

        vm.watchingInView(true)
        vm.rowsInView(setOf("watching"))
        fake.resumeItems = ClientResult.Success(ItemPage())
        fake.nextItems = ClientResult.Success(ItemPage())
        vm.reload()
        runCurrent()
        assertEquals(listOf("copy-c"), vm.watching(), "An empty result also waits while the row is visible")
        vm.watchingInView(false)
        vm.rowsInView(emptySet())
        assertEquals(null, vm.watching())
    }

    private object NoPersistence : TextPersistence {
        override suspend fun read(): String? = null
        override suspend fun write(value: String) {}
    }
}
