/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.CatalogService
import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PlayChoice
import app.pictureshow.core.playback.PlayChoices
import java.io.File
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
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

    /** Items the server answers for beside the title itself; null is a read that fails. */
    private val versions = mutableMapOf<String, MediaItem?>()
    private val catalog = CatalogSession(
        object : CatalogService by service {
            override suspend fun item(account: Account, id: String): ClientResult<MediaItem> = if (id in versions) {
                versions[id]?.let { ClientResult.Success(it) } ?: ClientResult.Failure(ClientError(ErrorKind.NETWORK, "Slow"))
            } else {
                service.item(account, id)
            }
        },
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

    /** As a choice saved before rows were marked: it plays, and is nobody's preference. */
    private fun tracks(id: String, audio: Int, subtitle: Int) =
        PlaybackStartTracks(id, audio, subtitle, audioChosen = false, subtitleChosen = false)
    private fun film(vararg versions: MediaSourceInfo) = MediaItem("film", "Film", "Movie", mediaSources = versions.toList())
    private fun open(item: MediaItem, viewer: Account = account) =
        runBlocking { chosenOpening(viewer, catalog, item, store, 0, resumes = false) { null }?.tracks }
    private suspend fun resume(item: MediaItem, pageMs: Long, opens: String? = null) =
        chosenOpening(account, catalog, item, store, pageMs, resumes = true) { opens }

    @Test fun theChosenVersionAndTrackAreWhatOpens() = runBlocking {
        val shown = film(version("hd", "eng", "jpn"), version("uhd", "eng", "jpn"))
        service.detail = ClientResult.Success(shown)
        assertNull(open(shown), "nothing picked plays as usual")
        store.save(account, "film", PlayChoices.of(shown.mediaSources[1], 2, -1))
        assertEquals(tracks("uhd", 2, -1), open(shown))
        // The household's other viewer has their own choices.
        assertNull(open(shown, account.copy(user = User("other", "Other"))))

        // The file was replaced and its tracks renumbered: Japanese is still what plays.
        service.detail = ClientResult.Success(film(version("hd", "eng"), version("uhd", "jpn", "eng")))
        assertEquals(tracks("uhd", 1, -1), open(shown))

        // A check that can't be made leaves the choice standing.
        service.detail = ClientResult.Failure(ClientError(ErrorKind.NETWORK, "Offline"))
        assertEquals(tracks("uhd", 2, -1), open(shown))

        // The version was deleted: the page shows the usual one and so does the player.
        service.detail = ClientResult.Success(film(version("hd", "eng", "jpn")))
        assertNull(open(shown))
        store.save(account, "film", null)
        assertNull(store.read(account, "film"))
    }

    private val twoPlaces = film(version("film", "eng"), version("uhd", "eng"))
        .copy(userData = ItemUserData(playbackPositionTicks = 65 * MINUTE_TICKS, lastPlayedDate = "2026-01-02"))
    private val uhdPlace =
        MediaItem("uhd", userData = ItemUserData(playbackPositionTicks = 20 * MINUTE_TICKS, lastPlayedDate = "2026-01-01"))

    /** The page said "Resume from 20:00" for the version this device gets, and the film opened at 65. */
    @Test fun aResumeStartsAtThePlaceOfTheVersionThatPlays() = runBlocking {
        service.detail = ClientResult.Success(twoPlaces)
        versions["uhd"] = uhdPlace
        val automatic = resume(twoPlaces, 20 * MINUTE_MS, opens = "uhd")!!
        assertEquals(20 * MINUTE_MS, automatic.startMs)
        assertEquals(PlaybackStartTracks("uhd", null, null), automatic.tracks, "the file whose place it is")
        assertNull(automatic.saved)
        // The title's own file: its place is read at the press as ever.
        assertNull(resume(twoPlaces, 65 * MINUTE_MS, opens = "film")!!.startMs)

        // The version's place can't be read in time, or nobody knows which one plays: the page's stands.
        versions["uhd"] = null
        assertEquals(20 * MINUTE_MS, resume(twoPlaces, 20 * MINUTE_MS, opens = "uhd")!!.startMs)
        assertEquals(20 * MINUTE_MS, resume(twoPlaces, 20 * MINUTE_MS, opens = null)!!.startMs)
        store.save(account, "film", PlayChoices.of(twoPlaces.mediaSources[1], 1, -1, versionPicked = true))
        assertEquals(20 * MINUTE_MS, resume(twoPlaces, 20 * MINUTE_MS)!!.startMs)
        versions["uhd"] = uhdPlace.copy(userData = uhdPlace.userData.copy(playbackPositionTicks = 30 * MINUTE_TICKS))
        assertEquals(30 * MINUTE_MS, resume(twoPlaces, 20 * MINUTE_MS)!!.startMs, "watched further on another device")
    }

    private fun page(sources: List<MediaSourceInfo>, current: PlayChoice, picks: MutableList<PlayChoice>) =
        runBlocking { preparePlayChoiceMenus(sources, PlayerTrackLanguages()) }
            .let { menus -> PlayChoiceState(current, sources, null, menus[current.sourceId], Locale.US) { picks += it } }

    @Test fun onlyTheRowPickedOnThePageOpensAsTheViewersOwn() = runBlocking {
        val shown = film(version("hd", "eng", "jpn"))
        service.detail = ClientResult.Success(shown)
        val picks = mutableListOf<PlayChoice>()
        val page = page(shown.mediaSources, PlayChoices.of(shown.mediaSources[0], 1, -1), picks)
        page.choose(page.groups.first { it.tag == "audio" }, "1")
        assertTrue(picks.isEmpty(), "nothing was changed")
        page.choose(page.groups.first { it.tag == "audio" }, "2")
        store.save(account, "film", picks.single())
        assertEquals(PlaybackStartTracks("hd", 2, -1, audioChosen = true, subtitleChosen = false), open(shown))
    }

    @Test fun aVersionTheServerGivesNoIdIsNotOfferedAndCannotCrashThePage() {
        val sources = PlayChoices.choosable(listOf(version("hd", "eng"), version("hd", "eng").copy(id = null), version("uhd", "eng")))
        val picks = mutableListOf<PlayChoice>()
        val page = page(sources, PlayChoices.of(sources[0], 1, -1), picks)
        val versions = page.groups.first { it.tag == "version" }
        versions.rows.forEach { (key, _) -> page.choose(versions, key) }
        assertEquals(listOf("uhd"), picks.map { it.sourceId })
    }

    /** The line shows at once; the long lists are made elsewhere, and the sheet waits for them. */
    @Test fun theListsAreNotPreparedOnTheMainThread() = runBlocking {
        val caller = Thread.currentThread()
        val readers = mutableSetOf<Thread>()
        val streams = version("hd", "eng", "jpn").mediaStreams
        val watched = object : AbstractList<MediaStream>() {
            override val size get() = streams.size
            override fun get(index: Int): MediaStream {
                readers += Thread.currentThread()
                return streams[index]
            }
        }
        val source = MediaSourceInfo(id = "hd", mediaStreams = watched)
        val menus = preparePlayChoiceMenus(listOf(source), PlayerTrackLanguages())
        assertTrue(readers.isNotEmpty())
        assertFalse(caller in readers)
        val current = PlayChoices.of(source, 2, -1)
        val waiting = PlayChoiceState(current, listOf(source), null, null, Locale.US) {}
        val ready = PlayChoiceState(current, listOf(source), null, menus["hd"], Locale.US) {}
        assertFalse(waiting.ready)
        assertTrue(ready.ready)
        assertEquals(ready.line, waiting.line)
    }

    private companion object {
        const val MINUTE_MS = 60_000L
        const val MINUTE_TICKS = 600_000_000L
    }
}
