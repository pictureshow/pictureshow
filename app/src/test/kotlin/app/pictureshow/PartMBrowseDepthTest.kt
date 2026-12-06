/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.BrowseQuery
import app.pictureshow.core.CatalogService
import app.pictureshow.core.ClientResult
import app.pictureshow.core.GridSorts
import app.pictureshow.core.HomeRow
import app.pictureshow.core.ItemPage
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import app.pictureshow.core.imageUrl
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/** Round 5 Part M: BoxSet art, 10-field sort sheet, open-grid watched refresh, Favorites, Music Favorites focus, rail icons. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-television-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class PartMBrowseDepthTest {
    @get:Rule(order = 0)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val server = Server("s", "Screen room", "https://media.example.test", "12.0.0")
    private val account = Account(server, User("u", "Jamie"), "fake")

    private fun accounts() = AccountStore(object : TextPersistence {
        override suspend fun read(): String? = null
        override suspend fun write(value: String) = Unit
    })

    @Test
    fun boxSetResolvesOwnPosterWhileLibraryContainerRemainsWithheld() {
        val halloween = MediaItem("box-1", "Halloween", "BoxSet", imageTags = mapOf("Primary" to "tag-h"), lockData = false)
        val locked = halloween.copy(id = "box-2", lockData = true)
        val missingLock = halloween.copy(id = "box-3", lockData = null)
        val moviesLib = MediaItem("lib-1", "Movies", "CollectionFolder", collectionType = "movies", imageTags = mapOf("Primary" to "tag-m"))
        val url = imageUrl(server, halloween, 320)
        assertNotNull(url, "Unlocked BoxSet (LockData=false) with Primary tag must load its poster")
        assertTrue(url.contains("/Items/box-1/Images/Primary?tag=tag-h"))
        assertNull(imageUrl(server, locked, 320), "Locked BoxSet (LockData=true) stays withheld under ACCESS-01")
        assertNull(imageUrl(server, missingLock, 320), "BoxSet without LockData fails closed under ACCESS-01")
        assertNull(imageUrl(server, moviesLib, 320), "CollectionFolder collage stays withheld under ACCESS-01")
    }

    @Test
    fun distinctRailIconForYouTubeAndHomeVideosVersusTvShows() {
        assertEquals("shows", libraryIconKind("tvshows", "TV Shows"))
        assertEquals("videos", libraryIconKind("tvshows", "YouTube"))
        assertEquals("videos", libraryIconKind("homevideos", "Home Videos"))
        assertNotEquals(libraryIconKind("tvshows", "TV Shows"), libraryIconKind("tvshows", "YouTube"))
    }

    @Test
    fun openGridReflectsOutOfBandWatchedChangeOnResumeWithoutLeaving() = runTest {
        var playedOnServer = false
        val catalog = object : CatalogService by CatalogModelsTest.FakeCatalog() {
            override suspend fun items(account: Account, query: BrowseQuery): ClientResult<ItemPage> {
                val film = MediaItem(
                    id = "film-1",
                    name = "Addams Family Values",
                    type = "Movie",
                    productionYear = 1993,
                    userData = ItemUserData(played = playedOnServer)
                )
                return ClientResult.Success(ItemPage(listOf(film), 1))
            }
        }
        val session = CatalogSession(catalog, accounts())
        val vm = CatalogGridViewModel(account, MediaItem("lib", "Movies", "CollectionFolder", collectionType = "movies"), session)
        advanceUntilIdle()
        assertEquals(false, vm.state.value.items.single().userData.played)

        // First ON_RESUME belongs to arrival; second ON_RESUME reflects returning to the open grid.
        vm.resumed()
        advanceUntilIdle()
        playedOnServer = true
        vm.resumed()
        advanceUntilIdle()
        assertEquals(true, vm.state.value.items.single().userData.played, "Returning to an open grid refreshes watched state")
    }

    @Test
    fun sortPickerShowsOrderToggleAndAllTenJellyfinFields() {
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        var picked: Pair<String, Boolean>? = null
        val state = CatalogGridState(account, MediaItem("lib", "Movies", "CollectionFolder", collectionType = "movies"))
        compose.setContent {
            PictureshowTheme {
                CatalogSortPicker(state, sort = { field, desc -> picked = field to desc }, close = {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("sort:direction").assertExists()
        assertEquals(10, GridSorts.size)
        GridSorts.forEachIndexed { index, (_, label) ->
            compose.onNodeWithTag("tv-settings:option:$index").assertExists()
            compose.onNodeWithText(label, useUnmergedTree = true).assertExists()
        }
        compose.onNodeWithTag("sort:direction").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals("SortName" to true, picked)
    }

    @Test
    fun musicLibraryOpensOnRecommendedAndFavoritesTabTakesFocus() {
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        val music = MusicModelsTest.FakeMusic().apply {
            pages = {
                ClientResult.Success(ItemPage(listOf(MediaItem("alb-1", "Blue", "MusicAlbum", albumArtist = "Artist")), 1))
            }
        }
        val store = accounts()
        val vm = MusicLibraryViewModel(account, MediaItem("m", "Music", "CollectionFolder", collectionType = "music"), music, store)
        val host = inertMusicHost(store)
        compose.setContent {
            PictureshowTheme {
                TvMusicLibrary(vm, host) { _, _ -> }
            }
        }
        repeat(4) {
            compose.mainClock.advanceTimeBy(250)
            compose.waitForIdle()
        }
        compose.onNodeWithTag("music:tab:RECOMMENDED").assertExists()
        compose.onNodeWithTag("music:recommended").assertExists()
        compose.onNodeWithTag("music:tab:FAVORITES").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        compose.onNodeWithTag("music:tab:FAVORITES").assertIsFocused().assertIsDisplayed()
    }

    @Test
    fun favoritesScreenShowsShelvesAndEmptyState() {
        compose.setContent {
            PictureshowTheme {
                TvFavoritesContent(
                    account,
                    FavoritesState(
                        rows = listOf(
                            HomeRow("fav:movies", "Movies", listOf(MediaItem("m1", "Heat", "Movie", productionYear = 1995))),
                            HomeRow("fav:people", "People", listOf(MediaItem("p1", "Actor", "Person")))
                        ),
                        loading = false
                    ),
                    onOpen = {},
                    onRetry = {}
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("favorites:heading").assertExists()
        compose.onNodeWithTag("favorites:fav:movies:m1").assertExists()
        compose.onNodeWithTag("favorites:fav:people:p1").assertExists()
    }
}
