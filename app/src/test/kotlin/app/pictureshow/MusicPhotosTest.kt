/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.Account
import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.ImageRef
import app.pictureshow.core.ItemPage
import app.pictureshow.core.MediaItem
import app.pictureshow.core.NamedItem
import app.pictureshow.core.Server
import app.pictureshow.core.User
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** MUS-12: which picture stands behind a song, and what happens when the server won't say. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = android.app.Application::class)
class MusicPhotosTest {
    private val account = Account(Server("s", "Test", "https://media.example.test/", "12"), User("v", "Viewer"), "token")
    private val served = mutableMapOf<String, MediaItem>()
    private var down = false
    private val asked = mutableListOf<String>()
    private val finder = MusicPhotoFinder(
        MusicModelsTest.FakeMusic().apply {
            pages = { request ->
                asked += request.parameters.getValue("ids")
                if (down) {
                    ClientResult.Failure(ClientError(ErrorKind.NETWORK, "down"))
                } else {
                    ClientResult.Success(ItemPage(request.parameters.getValue("ids").split(',').mapNotNull(served::get)))
                }
            }
        }
    )

    private fun artist(id: String, photo: Boolean) {
        served[id] = MediaItem(id = id, type = "MusicArtist", backdropImageTags = if (photo) listOf("tag-$id") else emptyList())
    }

    private fun song(albumArtist: String?, artist: String?) =
        MusicTrack("song", "Song", artUrl = "cover", artistId = artist, albumArtistId = albumArtist).photoSource()

    private fun find(source: MusicPhotoSource) = runBlocking { finder.find(account, source) }

    @Test fun aCompilationsSongUsesItsOwnArtist() {
        artist("various", photo = false)
        artist("singer", photo = true)
        assertEquals(ImageRef("singer", "Backdrop", "tag-singer"), assertIs<MusicPhoto.Artist>(find(song("various", "singer"))).ref)
        // Known now, so the next screen has it at once and asks nothing.
        assertIs<MusicPhoto.Artist>(finder.known(account, song("various", "singer")))
        assertEquals(1, asked.size)
    }

    /** ACCESS-01: the server leaves out an artist this viewer can't open, and its picture isn't guessed at. */
    @Test fun anArtistTheViewerCannotOpenGivesTheCover() {
        assertEquals(MusicPhoto.Cover("cover", null), find(song("hidden", null)))
    }

    /** A dropped connection shows the cover for now; the next look asks again. */
    @Test fun aFailedReadIsNotRememberedAsNoPhoto() {
        artist("band", photo = true)
        down = true
        assertIs<MusicPhoto.Cover>(find(song("band", null)))
        assertIs<MusicPhoto.Looking>(finder.known(account, song("band", null)))
        down = false
        assertIs<MusicPhoto.Artist>(find(song("band", null)))
    }

    /** A queue saved before songs knew their artist finds it through the song. */
    @Test fun anOldSavedSongAsksForItsArtist() {
        artist("band", photo = true)
        served["song"] = MediaItem(id = "song", type = "Audio", albumArtists = listOf(NamedItem("band", "Band")))
        assertIs<MusicPhoto.Artist>(find(song(null, null)))
        assertEquals(listOf("song", "band"), asked)
        assertIs<MusicPhoto.Artist>(finder.known(account, song(null, null)))
    }
}
