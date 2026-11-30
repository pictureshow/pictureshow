/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.lifecycle.ViewModelStore
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.BrowseQuery
import app.pictureshow.core.CatalogService
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ItemPage
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/** BROWSE-08 on TV: moving along the library's tabs shows each tab's cards while focus stays on the tab. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-television-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class TabbedLibraryTest {
    @get:Rule(order = 0)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val account = Account(Server("s", "Screen room", "https://media.example.test", "12.0.0"), User("u", "Jamie"), "fake")
    private val library = MediaItem("library", "Movies", "CollectionFolder", collectionType = "movies")
    private val stores = mutableListOf<ViewModelStore>()

    private class Catalog : CatalogService by CatalogModelsTest.FakeCatalog() {
        override suspend fun items(account: Account, query: BrowseQuery): ClientResult<ItemPage> {
            val all = if (query.includeItemTypes == "BoxSet") {
                listOf(MediaItem("set", "Halloween Collection", "BoxSet"))
            } else {
                (1..12).map { MediaItem("film-$it", "Film $it", "Movie", productionYear = 2000 + it) }
            }
            return ClientResult.Success(ItemPage(all.drop(query.startIndex).take(query.limit), all.size))
        }

        override suspend fun namedItems(account: Account, kind: String, parentId: String, term: String, startIndex: Int) =
            ClientResult.Success(ItemPage(listOf(MediaItem("drama", "Drama", "Genre"), MediaItem("horror", "Horror", "Genre")), 2))
    }

    @After fun cleanup() = stores.forEach(ViewModelStore::clear)

    private fun settle() {
        repeat(4) {
            compose.mainClock.advanceTimeBy(500)
            compose.waitForIdle()
        }
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        settle()
    }

    private fun shows(text: String) =
        compose.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() ||
            compose.onAllNodes(hasContentDescription(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun focusedTag(): String = compose.onAllNodes(isFocused()).fetchSemanticsNodes().single().config[SemanticsProperties.TestTag]

    @Test fun movingAlongTheTabsShowsEachTabAndFocusStaysOnTheTab() {
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        val accounts = AccountStore(object : TextPersistence {
            override suspend fun read(): String? = null
            override suspend fun write(value: String) = Unit
        })
        val session = CatalogSession(Catalog(), accounts)
        val titles = CatalogGridViewModel(account, library, session)
        val collections = CatalogGridViewModel(account, library, session, GridScope("library:collections", boxSets = true))
        val genres = GenreGridViewModel(account, library, session)
        stores += ViewModelStore().apply {
            put("titles", titles)
            put("collections", collections)
            put("genres", genres)
        }
        val genresOpened = mutableListOf<String>()
        compose.setContent {
            PictureshowTheme {
                TabbedLibrary(library, titles, collections, genres, Catalog(), { _, _ -> }, { genresOpened += it.name })
            }
        }
        settle()
        compose.onNodeWithTag("grid:tab:library").performSemanticsAction(SemanticsActions.RequestFocus)
        settle()
        assertEquals("grid:tab:library", focusedTag())
        assertTrue(shows("Film 1"))

        press(Key.DirectionRight)
        assertEquals("grid:tab:collections", focusedTag())
        assertTrue(shows("Halloween Collection"))

        press(Key.DirectionRight)
        assertEquals("grid:tab:genres", focusedTag())
        assertTrue(shows("Horror"))

        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        assertEquals(1, genresOpened.size, "OK on a genre card opens that genre")
    }
}
