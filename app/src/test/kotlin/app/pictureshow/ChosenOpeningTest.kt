/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PlayChoices
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** PLAY-65: the file and tracks picked on a title's page are the ones the player opens, or it plays as usual. Never a third thing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = android.app.Application::class)
class ChosenOpeningTest {
    @get:Rule val folder = TemporaryFolder()
    private val disk = CoroutineScope(Dispatchers.IO + Job())
    private val store by lazy {
        PlayChoiceStore(PreferenceDataStoreFactory.create(scope = disk) { File(folder.root, "choices.preferences_pb") })
    }
    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake")
    private val service = CatalogModelsTest.FakeCatalog()
    private val catalog = CatalogSession(
        service,
        AccountStore(object : TextPersistence {
            override suspend fun read(): String? = null
            override suspend fun write(value: String) = Unit
        })
    )

    @After fun close() = disk.cancel()

    private fun version(id: String, vararg audio: String) = MediaSourceInfo(
        id = id,
        mediaStreams = audio.mapIndexed { i, language -> MediaStream(MediaStreamType.Audio, i + 1, "aac", language = language) }
    )
    private fun film(vararg versions: MediaSourceInfo) = MediaItem("film", "Film", "Movie", mediaSources = versions.toList())
    private fun open(item: MediaItem, viewer: Account = account) = runBlocking { chosenOpening(viewer, catalog, item, store)?.tracks }

    @Test fun theChosenVersionAndTrackAreWhatOpens() = runBlocking {
        val shown = film(version("hd", "eng", "jpn"), version("uhd", "eng", "jpn"))
        service.detail = ClientResult.Success(shown)
        assertNull(open(shown), "nothing picked plays as usual")
        store.save(account, "film", PlayChoices.of(shown.mediaSources[1], 2, -1))
        assertEquals(PlaybackStartTracks("uhd", 2, -1), open(shown))
        // The household's other viewer has their own choices.
        assertNull(open(shown, account.copy(user = User("other", "Other"))))

        // The file was replaced and its tracks renumbered: Japanese is still what plays.
        service.detail = ClientResult.Success(film(version("hd", "eng"), version("uhd", "jpn", "eng")))
        assertEquals(PlaybackStartTracks("uhd", 1, -1), open(shown))

        // A check that can't be made leaves the choice standing.
        service.detail = ClientResult.Failure(ClientError(ErrorKind.NETWORK, "Offline"))
        assertEquals(PlaybackStartTracks("uhd", 2, -1), open(shown))

        // The version was deleted: the page shows the usual one and so does the player.
        service.detail = ClientResult.Success(film(version("hd", "eng", "jpn")))
        assertNull(open(shown))
        store.save(account, "film", null)
        assertNull(store.read(account, "film"))
    }
}
