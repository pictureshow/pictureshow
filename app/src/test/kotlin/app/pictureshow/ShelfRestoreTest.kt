/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.HomeRow
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.User
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Back to a shelf page (library Recommended, Favorites) from a page scrolled well down: a card is always focused and in
 * view, the one the viewer left while it still exists, else the one now in its place, even when the tab bar took focus
 * while the page rebuilt or the saved card's shelf arrives after the first ones.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class ShelfRestoreTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(120)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake")
    private val library = MediaItem("lib", "Movies", "CollectionFolder", collectionType = "movies")
    private fun shelf(row: Int) = HomeRow("r$row", "Shelf $row", List(20) { MediaItem("r${row}i$it", "Film $row-$it", "Movie") })
    private val shelves = List(5) { shelf(it) }

    /** [shelves] with the card at [item] of shelf [row] gone (watched to the end, or unfavorited, on its detail page). */
    private fun without(row: Int, item: Int) =
        shelves.mapIndexed { index, it -> if (index == row) it.copy(items = it.items.filterIndexed { i, _ -> i != item }) else it }

    private var recommended by mutableStateOf(RecommendedLibraryState(rows = shelves, loading = false))
    private var favorites by mutableStateOf(FavoritesState(rows = shelves, loading = false))
    private var onPage by mutableStateOf(true)
    private var tabBarHasFocus by mutableStateOf(false)
    private var pages = 0

    /**
     * Library Recommended under a tab bar, kept the way navigation keeps a page behind a detail page: gone while
     * [onPage] is false, its saved state restored when it comes back. Coming back, the tab bar takes focus first.
     */
    private fun showRecommended() = compose.setContent {
        val holder = rememberSaveableStateHolder()
        PictureshowTheme {
            if (onPage) {
                holder.SaveableStateProvider("recommended") {
                    val tabs = remember { FocusRequester() }
                    val rebuilt = remember { ++pages } > 1
                    Column {
                        Box(Modifier.size(40.dp).focusRequester(tabs).onFocusChanged { tabBarHasFocus = it.hasFocus }.focusable())
                        RecommendedLibraryContent(account, library, recommended, tabBarHasFocus, {}, {}, {})
                    }
                    LaunchedEffect(Unit) { if (rebuilt) tabs.requestFocus() }
                }
            }
        }
    }

    private fun showFavorites() = compose.setContent {
        val holder = rememberSaveableStateHolder()
        PictureshowTheme {
            if (onPage) holder.SaveableStateProvider("favorites") { TvFavoritesContent(account, favorites, {}, {}) }
        }
    }

    /** Scrolls the page down to shelf [row] and along it to [item], then focuses that card. */
    private fun focusFarCard(prefix: String, row: Int, item: Int) {
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).onFirst()
            .performScrollToIndex(row)
        compose.onNode(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange) and
                hasAnyDescendant(hasTestTag("$prefix:r$row:r${row}i0"))
        ).performScrollToIndex(item)
        compose.onNodeWithTag("$prefix:r$row:r${row}i$item").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithTag("$prefix:r$row:r${row}i$item").assertIsFocused()
    }

    @Test fun recommendedBackToAGoneCardFocusesTheOneInItsPlaceEvenWithTheTabBarFocused() {
        showRecommended()
        compose.waitForIdle()
        focusFarCard("recommended", 3, 12)
        onPage = false
        compose.waitForIdle()
        recommended = recommended.copy(rows = without(3, 12))
        onPage = true
        compose.waitForIdle()
        compose.onNodeWithTag("recommended:r3:r3i13").assertIsFocused()
    }

    @Test fun recommendedAfterTheAppWasStoppedWaitsForTheSavedCardsShelf() {
        val restoration = StateRestorationTester(compose)
        // The app as it was, then the app started again (its rows loading afresh) with the saved state handed back.
        var restarted by mutableStateOf(RecommendedLibraryState(loading = true))
        restoration.setContent {
            val rebuilt = remember { ++pages } > 1
            PictureshowTheme {
                Column {
                    Box(Modifier.size(40.dp).onFocusChanged { tabBarHasFocus = it.hasFocus }.focusable())
                    RecommendedLibraryContent(account, library, if (rebuilt) restarted else recommended, tabBarHasFocus, {}, {}, {})
                }
            }
        }
        compose.waitForIdle()
        focusFarCard("recommended", 3, 5)
        // The app is stopped and rebuilt; its shelves load again and arrive in turn, the saved card's shelf last.
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        restarted = RecommendedLibraryState(rows = shelves.take(2), loading = false, settling = true)
        compose.waitForIdle()
        restarted = RecommendedLibraryState(rows = shelves, loading = false)
        compose.waitForIdle()
        compose.onNodeWithTag("recommended:r3:r3i5").assertIsFocused()
    }

    @Test fun favoritesBackToAGoneCardFocusesTheOneInItsPlace() {
        showFavorites()
        compose.waitForIdle()
        focusFarCard("favorites", 3, 12)
        onPage = false
        compose.waitForIdle()
        favorites = favorites.copy(rows = without(3, 12))
        onPage = true
        compose.waitForIdle()
        compose.onNodeWithTag("favorites:r3:r3i13").assertIsFocused()
    }
}
