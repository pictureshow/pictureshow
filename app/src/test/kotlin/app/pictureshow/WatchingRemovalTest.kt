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
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.Rule

/** HOME-32: what "Remove from Continue watching" does to the viewer's watch state, and that it can be undone. */
@OptIn(ExperimentalCoroutinesApi::class)
class WatchingRemovalTest {
    @get:Rule
    val timeLimit = PerTestTimeLimit(180)

    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake")
    private val json = Json { ignoreUnknownKeys = true }
    private fun item(text: String) = json.decodeFromString<MediaItem>(text)

    private val film = item(
        """{"Id":"film","Type":"Movie","Name":"Film","RunTimeTicks":9000,
        "UserData":{"LastPlayedDate":"2026-12-05T10:00:00Z","PlaybackPositionTicks":500,"PlayCount":2}}"""
    )
    private val episode = item(
        """{"Id":"e2","Type":"Episode","Name":"Two","SeriesId":"show","SeriesName":"Show","ParentIndexNumber":1,"IndexNumber":2,
        "RunTimeTicks":9000,"UserData":{"LastPlayedDate":"2026-12-06T10:00:00Z","PlaybackPositionTicks":700}}"""
    )
    private val following = item(
        """{"Id":"e3","Type":"Episode","Name":"Three","SeriesId":"show","SeriesName":"Show","ParentIndexNumber":1,"IndexNumber":3}"""
    )
    private val fake = CatalogModelsTest.FakeCatalog().apply {
        resumeItems = ClientResult.Success(ItemPage(listOf(episode, film)))
        pageBlock = { query ->
            ClientResult.Success(ItemPage(if (query.sortBy == "DatePlayed" && query.parentId == "show") listOf(episode) else emptyList()))
        }
    }
    private val accounts = AccountStore(NoPersistence)
    private val session = CatalogSession(fake, accounts)

    @BeforeTest fun setup() = Dispatchers.setMain(dispatcher)

    @AfterTest fun teardown() {
        store.clear()
        Dispatchers.resetMain()
    }

    private fun CatalogHomeViewModel.watching() = state.value.rows.firstOrNull { it.key == "watching" }?.items?.map { it.id }.orEmpty()

    @Test fun aFilmLosesOnlyItsPlaceAndGetsItBack() = runTest(dispatcher) {
        fake.detail = ClientResult.Success(film)
        val out = assertIs<ClientResult.Success<MediaItem>>(session.takeOutOfWatching(account, film)).value
        assertEquals(listOf("film" to 0L), fake.resumePoints)
        assertEquals(0, out.userData.playbackPositionTicks)
        assertTrue(fake.actions.isEmpty(), "Neither watched nor favorite is touched")
        assertTrue(session.homePreferences.saved(account).putAway.isEmpty())

        fake.detail = ClientResult.Success(out)
        session.putBackInWatching(account, out)
        assertEquals("film" to 500L, fake.resumePoints.last())
        assertTrue(session.takenOut.value.isEmpty())
    }

    @Test fun aNewerPlaceFromAnotherDeviceStays() = runTest(dispatcher) {
        fake.detail = ClientResult.Success(film)
        val out = assertIs<ClientResult.Success<MediaItem>>(session.takeOutOfWatching(account, film)).value
        fake.detail = ClientResult.Success(film.copy(userData = film.userData.copy(playbackPositionTicks = 2000)))
        val back = assertIs<ClientResult.Success<MediaItem>>(session.putBackInWatching(account, out)).value
        assertEquals(listOf("film" to 0L), fake.resumePoints, "The old place isn't written over the newer one")
        assertEquals(2000, back.userData.playbackPositionTicks)
        assertTrue(session.takenOut.value.isEmpty())
    }

    @Test fun aTitleFinishedOnAnotherDeviceStaysFinished() = runTest(dispatcher) {
        val marked = film.userData.copy(playbackPositionTicks = 0, played = true)
        for (now in listOf(marked, marked.copy(playCount = 3, lastPlayedDate = "2026-12-05T12:00:00Z"))) {
            fake.resumePoints.clear()
            fake.detail = ClientResult.Success(film)
            val out = assertIs<ClientResult.Success<MediaItem>>(session.takeOutOfWatching(account, film)).value
            fake.detail = ClientResult.Success(film.copy(userData = now))
            val back = assertIs<ClientResult.Success<MediaItem>>(session.putBackInWatching(account, out)).value
            assertEquals(listOf("film" to 0L), fake.resumePoints, "No old place over a finished title: $now")
            assertEquals(now, back.userData)
            assertTrue(session.takenOut.value.isEmpty())
        }
    }

    // A start alone moves the date and the count. The old place used to be forgotten then, and nothing came back.
    @Test fun aTitleStoppedInItsFirstMomentsGetsItsOldPlaceBack() = runTest(dispatcher) {
        fake.detail = ClientResult.Success(film)
        val out = assertIs<ClientResult.Success<MediaItem>>(session.takeOutOfWatching(account, film)).value
        val started = film.userData.copy(playbackPositionTicks = 0, playCount = 3, lastPlayedDate = "2026-12-05T12:00:00Z")
        fake.detail = ClientResult.Success(film.copy(userData = started))
        session.putBackInWatching(account, out)
        assertEquals("film" to 500L, fake.resumePoints.last())
        assertTrue(session.takenOut.value.isEmpty())
    }

    @Test fun nothingIsPutBackWhileTheServerCannotSayWhereTheTitleStands() = runTest(dispatcher) {
        fake.detail = ClientResult.Success(film)
        val out = assertIs<ClientResult.Success<MediaItem>>(session.takeOutOfWatching(account, film)).value
        fake.detail = ClientResult.Failure(ClientError(ErrorKind.NETWORK, "Away"))
        assertIs<ClientResult.Failure>(session.putBackInWatching(account, out))
        assertEquals(listOf("film" to 0L), fake.resumePoints)
        assertEquals(setOf(account.key to "film"), session.takenOut.value.keys, "It can still be put back")
    }

    @Test fun anotherViewerIsNotGivenThisOnesPlace() = runTest(dispatcher) {
        val other = account.copy(user = User("v", "Other"))
        fake.detail = ClientResult.Success(film)
        val out = assertIs<ClientResult.Success<MediaItem>>(session.takeOutOfWatching(account, film)).value
        fake.detail = ClientResult.Success(out)
        assertTrue((other.key to "film") !in session.takenOut.value)
        session.putBackInWatching(other, out)
        assertEquals(listOf("film" to 0L), fake.resumePoints)
        assertEquals(setOf(account.key to "film"), session.takenOut.value.keys)
    }

    @Test fun anEpisodeTakesItsShowOutUntilItIsWatchedAgain() = runTest(dispatcher) {
        accounts.remember(account)
        fake.detail = ClientResult.Success(episode)
        val vm = CatalogHomeViewModel(account, session).also { store.put("home", it) }
        vm.watchingInView(true)
        vm.rowsInView(setOf("watching"))
        runCurrent()
        assertEquals(setOf("e2", "film"), vm.watching().toSet())

        val out = assertIs<ClientResult.Success<MediaItem>>(session.takeOutOfWatching(account, episode)).value
        assertEquals("2026-12-06T10:00:00Z", session.homePreferences.saved(account).putAway["show"])
        // The server now offers the next episode; the card goes at once, though the viewer is on the row.
        fake.resumeItems = ClientResult.Success(ItemPage(listOf(film)))
        fake.nextItems = ClientResult.Success(ItemPage(listOf(following)))
        session.watchingChanged(out, out = true)
        runCurrent()
        assertEquals(listOf("film"), vm.watching())
        vm.reload()
        runCurrent()
        assertEquals(listOf("film"), vm.watching(), "The show's next episode doesn't take the place")

        // Watched in another app since: it is an ordinary show again.
        val again = episode.copy(userData = episode.userData.copy(lastPlayedDate = "2026-12-08T10:00:00Z"))
        fake.resumeItems = ClientResult.Success(ItemPage(listOf(again, film)))
        fake.nextItems = ClientResult.Success(ItemPage())
        vm.watchingInView(false)
        vm.rowsInView(emptySet())
        vm.reload()
        runCurrent()
        assertEquals(setOf("e2", "film"), vm.watching().toSet())
        assertTrue(session.homePreferences.saved(account).putAway.isEmpty())
    }

    @Test fun nothingChangesWhenTheShowCannotBeKeptOut() = runTest(dispatcher) {
        // An account this device doesn't keep has nowhere to save the choice.
        fake.detail = ClientResult.Success(episode)
        assertIs<ClientResult.Failure>(session.takeOutOfWatching(account, episode))
        assertTrue(fake.resumePoints.isEmpty())
        assertTrue(session.takenOut.value.isEmpty())
    }

    @Test fun nothingChangesWhenTheServerCannotSayWhenTheShowWasWatched() = runTest(dispatcher) {
        fake.detail = ClientResult.Success(episode)
        fake.pageBlock = { ClientResult.Failure(ClientError(ErrorKind.NETWORK, "Away")) }
        assertIs<ClientResult.Failure>(session.takeOutOfWatching(account, episode))
        assertTrue(fake.resumePoints.isEmpty())
        assertTrue(session.homePreferences.saved(account).putAway.isEmpty())
        assertTrue(session.takenOut.value.isEmpty())
    }

    private object NoPersistence : TextPersistence {
        override suspend fun read(): String? = null
        override suspend fun write(value: String) {}
    }
}
