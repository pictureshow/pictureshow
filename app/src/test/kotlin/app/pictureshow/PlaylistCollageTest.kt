/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.User
import app.pictureshow.core.music.MusicService
import kotlin.test.assertEquals
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinIsolatedContext
import org.koin.core.KoinApplication
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** BROWSE-09 on the phone grid, and the collage read's cache (review-f1 #6, #7). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w411dp-h891dp-port-xxhdpi")
class PlaylistCollageTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(120)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake")
    private val playlist = MediaItem("pl-touch", "Road trip", "Playlist")
    private val music = MusicModelsTest.FakeMusic().apply {
        playlist += MediaItem("m1", "One", "Movie", imageTags = mapOf("Primary" to "t1"))
        playlist += MediaItem("m2", "Two", "Movie", imageTags = mapOf("Primary" to "t2"))
    }

    private lateinit var koin: KoinApplication

    @Before fun koin() {
        app.pictureshow.ui.CollageCache.forgetAccount(account.key)
        koin = startKoin { modules(module { single<MusicService> { music } }) }
    }

    @After fun stop() {
        stopKoin()
        app.pictureshow.ui.CollageCache.forgetAccount(account.key)
    }

    @Test fun thePhoneGridDrawsAPlaylistFromItsEntries() {
        compose.setContent {
            // Pinned to this test's container: in the full suite the composition otherwise found another test's.
            KoinIsolatedContext(koin) {
                PictureshowTheme { TouchCatalogArtwork(playlist, account, wide = false, modifier = Modifier.size(120.dp, 180.dp)) }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("card:playlist-collage:2", useUnmergedTree = true).assertExists()
        assertEquals("Playlists/pl-touch/Items", music.requests.single().path)
        assertEquals(app.pictureshow.ui.CollageCache.get(account.key, playlist.id)?.size, 2)
    }

    @Test fun anEditOrSignOutForgetsTheCollage() {
        app.pictureshow.ui.CollageCache.put(account.key, playlist.id, emptyList())
        app.pictureshow.ui.CollageCache.forget(account.key, playlist.id)
        assertEquals(null, app.pictureshow.ui.CollageCache.get(account.key, playlist.id))
        app.pictureshow.ui.CollageCache.put(account.key, playlist.id, emptyList())
        app.pictureshow.ui.CollageCache.put("other", playlist.id, emptyList())
        app.pictureshow.ui.CollageCache.forgetAccount(account.key)
        assertEquals(null, app.pictureshow.ui.CollageCache.get(account.key, playlist.id))
        assertEquals(emptyList(), app.pictureshow.ui.CollageCache.get("other", playlist.id))
        app.pictureshow.ui.CollageCache.forgetAccount("other")
    }
}
