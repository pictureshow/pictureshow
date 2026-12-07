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
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** review-f1 #8: Shuffle on a Series page says why when it has nothing to play, instead of doing nothing. */
@OptIn(ExperimentalCoroutinesApi::class)
class SeriesShuffleTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake")
    private val series = MediaItem("series", "Invented show", "Series")
    private val service = CatalogModelsTest.FakeCatalog()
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

    private fun shuffle(page: ClientResult<ItemPage>): Pair<List<String>, List<String>> {
        service.detail = ClientResult.Success(series)
        val vm = CatalogDetailViewModel(account, series, session).also { store.put("detail", it) }
        service.pageBlock = { page }
        val played = mutableListOf<String>()
        val told = mutableListOf<String>()
        vm.shufflePlay(onReady = { played += it.id }, onNothing = { told += it })
        return played to told
    }

    @Test fun nothingPlayableIsSaid() = runTest(dispatcher) {
        val missing = MediaItem("e1", "Missing", "Episode", locationType = "Virtual")
        val (played, told) = shuffle(ClientResult.Success(ItemPage(listOf(missing))))
        advanceUntilIdle()
        assertEquals(emptyList(), played)
        assertEquals(listOf(SHUFFLE_NOTHING), told)
    }

    @Test fun aFailedReadIsSaid() = runTest(dispatcher) {
        val (played, told) = shuffle(ClientResult.Failure(ClientError(ErrorKind.NETWORK, "Connection failed")))
        advanceUntilIdle()
        assertEquals(emptyList(), played)
        assertEquals(listOf(SHUFFLE_FAILED), told)
    }

    @Test fun aPlayableEpisodePlays() = runTest(dispatcher) {
        val (played, told) = shuffle(ClientResult.Success(ItemPage(listOf(MediaItem("e2", "Pilot", "Episode")))))
        advanceUntilIdle()
        assertEquals(listOf("e2"), played)
        assertEquals(emptyList(), told)
    }
}
