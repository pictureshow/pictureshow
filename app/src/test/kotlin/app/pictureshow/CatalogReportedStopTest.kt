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
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.ReportedStop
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

/**
 * A Detail page the viewer returns to shows where the player just stopped from its first frame, and gives way to the
 * server's answer once the stop report has landed. Display only: no report or write comes from here.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CatalogReportedStopTest {
    @get:Rule
    val timeLimit = PerTestTimeLimit(180)

    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake")
    private val minute = 600_000_000L
    private val film = MediaItem(
        "film",
        "Invented film",
        "Movie",
        runTimeTicks = 20 * minute,
        userData = ItemUserData(playbackPositionTicks = 12 * minute, isFavorite = true)
    )
    private val service = CatalogModelsTest.FakeCatalog()
    private val accounts = AccountStore(object : TextPersistence {
        override suspend fun read(): String? = null
        override suspend fun write(value: String) {}
    })
    private val session = CatalogSession(service, accounts)

    @BeforeTest fun setup() = Dispatchers.setMain(dispatcher)

    @AfterTest fun teardown() {
        store.clear()
        Dispatchers.resetMain()
    }

    @Test fun showsTheReportedStopPositionBeforeTheServerAnswers() = runTest(dispatcher) {
        service.detail = ClientResult.Success(film)
        val vm = CatalogDetailViewModel(account, film, session).also { store.put("detail", it) }
        runCurrent()
        // The server still holds the old position, and its read is slow.
        val held = CompletableDeferred<ClientResult<MediaItem>>()
        service.detailBlock = { held.await() }
        session.playbackPending(film.id, "report", stop = ReportedStop(15 * minute + 550_000_000L, ended = false))
        runCurrent()
        assertEquals(15 * minute + 550_000_000L, vm.state.value.item!!.userData.playbackPositionTicks)
        assertEquals("Resume from 15:55", app.pictureshow.core.detailPrimaryLabel(vm.state.value.item!!, vm.state.value.item, false))
        assertTrue(vm.state.value.item!!.userData.isFavorite, "Only the stop is presented; the rest is the server's")
        // A read that lands while the report is still on its way predates it: the reported stop stays.
        vm.resumed()
        vm.resumed()
        held.complete(ClientResult.Success(film))
        runCurrent()
        assertEquals(15 * minute + 550_000_000L, vm.state.value.item!!.userData.playbackPositionTicks)
        assertTrue(service.actions.isEmpty(), "Display only: nothing is written")
    }

    @Test fun theServersAnswerWinsOnceTheReportHasLanded() = runTest(dispatcher) {
        service.detail = ClientResult.Success(film)
        val vm = CatalogDetailViewModel(account, film, session).also { store.put("detail", it) }
        runCurrent()
        session.playbackPending(film.id, "report", stop = ReportedStop(15 * minute, ended = false))
        runCurrent()
        assertEquals(15 * minute, vm.state.value.item!!.userData.playbackPositionTicks)
        // The server disagrees (say it marked the item watched under its minimum-resume rule): its answer is shown.
        val answered = film.copy(userData = ItemUserData(played = true, playCount = 1, isFavorite = true))
        service.detail = ClientResult.Success(answered)
        session.refresh(film.id, "report")
        runCurrent()
        assertEquals(answered.userData, vm.state.value.item!!.userData)
        assertTrue(film.id !in session.changes.value.reported, "The hint ends with its report")
    }

    @Test fun aReportThatNeverLandsKeepsTheStopAndEndsTheWait() = runTest(dispatcher) {
        service.detail = ClientResult.Success(film)
        val vm = CatalogDetailViewModel(account, film, session).also { store.put("detail", it) }
        runCurrent()
        session.playbackPending(film.id, "report", stop = ReportedStop(15 * minute, ended = false))
        runCurrent()
        // The stop report failed (or only reached a download's local outbox): the server still has 12:00.
        session.refresh(film.id, "report", acknowledged = false)
        runCurrent()
        assertFalse(vm.state.value.playbackPending, "No acknowledgement is coming; held actions must not wait for one")
        assertFalse(session.playbackUnresolved(film.id))
        assertEquals(15 * minute, vm.state.value.item!!.userData.playbackPositionTicks, "The server's older read must not win")
        // The server saying something newer about the item ends the local hint.
        session.userDataChanged(mapOf(film.id to ItemUserData(playbackPositionTicks = 3 * minute)))
        runCurrent()
        assertEquals(3 * minute, vm.state.value.item!!.userData.playbackPositionTicks)
    }

    @Test fun aFailedReadAfterTheReportEndsTheWaitAndRecoversOnTheNextRead() = runTest(dispatcher) {
        service.detail = ClientResult.Success(film)
        val vm = CatalogDetailViewModel(account, film, session).also { store.put("detail", it) }
        runCurrent()
        session.playbackPending(film.id, "report", stop = ReportedStop(15 * minute, ended = false))
        runCurrent()
        service.detail = ClientResult.Failure(ClientError(ErrorKind.NETWORK, "Connection failed"))
        session.refresh(film.id, "report")
        runCurrent()
        assertFalse(vm.state.value.playbackPending, "A failed read must still end the wait")
        assertFalse(session.playbackUnresolved(film.id))
        val answered = film.copy(userData = ItemUserData(playbackPositionTicks = 15 * minute, isFavorite = true))
        service.detail = ClientResult.Success(answered)
        vm.reload()
        runCurrent()
        assertEquals(answered.userData, vm.state.value.item!!.userData)
        assertFalse(vm.state.value.readFailed)
    }
}
