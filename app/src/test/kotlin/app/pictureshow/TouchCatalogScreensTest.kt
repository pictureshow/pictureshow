/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.HomeRow
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.MediaPerson
import app.pictureshow.core.Server
import app.pictureshow.core.User
import app.pictureshow.core.resumeLabel
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w400dp-h900dp-port-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class TouchCatalogScreensTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val account = Account(Server("server", "Server", "https://media.example.test", "12"), User("viewer", "Viewer"), "fake")
    private val movie = MediaItem("movie", "A Film", "Movie")

    @Test fun librarySortsAreTheSpecsThree() {
        assertEquals(listOf("SortName", "DateCreated", "PremiereDate"), TOUCH_LIBRARY_SORTS.map { it.first })
        assertEquals(listOf("Title", "Date added", "Release date"), TOUCH_LIBRARY_SORTS.map { it.second })
    }

    // Catalog B4: the tab lists every library, with no sideways scrolling to find the last.
    @Test fun librariesTabShowsEveryLibraryInView() {
        val libraries = listOf("Collections", "Movies", "Shows").map { MediaItem(it, it, "CollectionFolder") }
        val state =
            CatalogHomeState(
                rows = listOf(HomeRow("libraries", "Libraries", libraries, library = true)),
                libraries = libraries,
                loading = false
            )
        compose.setContent { MaterialTheme { TouchCatalogHome(state, account, {}, {}, librariesOnly = true) } }
        libraries.forEach { compose.onNodeWithTag("touch:card:${it.id}").assertIsDisplayed() }
        compose.onNodeWithText("Libraries").assertIsDisplayed()
        compose.onNodeWithText("Explore your collection").assertDoesNotExist()
        compose.onNodeWithText("Your libraries").assertDoesNotExist()
    }

    @Test fun librariesTabIgnoresHomeRowHidingAndDisplayExclusions() {
        val allowed = MediaItem("allowed", "Allowed library", "CollectionFolder", isFolder = true)
        val state = CatalogHomeState(
            rows = emptyList(),
            libraries = listOf(allowed),
            preferences = app.pictureshow.core.HomePreferences(hidden = setOf("libraries")),
            loading = false
        )
        compose.setContent { MaterialTheme { TouchCatalogHome(state, account, {}, {}, librariesOnly = true) } }
        compose.onNodeWithTag("touch:card:allowed").assertIsDisplayed()
        compose.onNodeWithText("No libraries are available for this account.").assertDoesNotExist()
    }

    // Catalog B3, tablet B8: a row of cards has one height whatever the data.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w400dp-h1600dp-port-xhdpi")
    @Test
    fun cardsInARowShareOneHeightWhateverTheirData() {
        val items = listOf(
            MediaItem("short", "Short", "Movie"),
            MediaItem("long", "A title long enough to wrap onto a second line of its card", "Movie", productionYear = 2026),
            MediaItem("nothing", "Plain", "Movie", productionYear = 2026)
        )
        val state = CatalogGridState(account, MediaItem("parent", "Movies", "CollectionFolder"), items = items, loading = false)
        compose.setContent { MaterialTheme { TouchCatalogGrid(state, {}, {}, { _, _ -> }, {}, {}) } }
        val heights = items.map { compose.onNodeWithTag("touch:card:${it.id}").getBoundsInRoot().let { box -> box.bottom - box.top } }
        assertEquals(1, heights.distinct().size, heights.toString())
    }

    @Test fun gridArtworkHeightFollowsTheAdaptiveCell() {
        // 400 dp: 360 of content, two 132 dp cells fit with a 12 dp gap, each 174 dp wide and 261 dp tall.
        assertEquals(261.dp, touchGridArtHeight(400.dp, 132.dp, 3f / 2f))
        // Too narrow for a second cell: one, full width.
        assertEquals(240.dp, touchGridArtHeight(200.dp, 132.dp, 3f / 2f))
    }

    @Test fun homeTransitionsFromLoadingToFailureToBrowsableContent() {
        var state by mutableStateOf(CatalogHomeState())
        var retries = 0
        var opened: MediaItem? = null
        compose.setContent { MaterialTheme { TouchCatalogHome(state, account, { opened = it }, { retries++ }) } }
        compose.onNodeWithText("Loading your library…").assertExists()
        compose.runOnIdle { state = CatalogHomeState(loading = false, error = "Connection unavailable") }
        compose.onNodeWithText("Connection unavailable").assertExists()
        compose.onNodeWithText("Retry").performClick()
        assertEquals(1, retries)
        compose.runOnIdle { state = CatalogHomeState(rows = listOf(HomeRow("latest", "Recently added", listOf(movie))), loading = false) }
        compose.onNodeWithTag("touch:card:movie").performClick()
        assertEquals(movie, opened)
        compose.onNodeWithText("Connection unavailable").assertDoesNotExist()
    }

    @Test fun unreachableServerWithDownloadsLeadsWithThemThenRetry() {
        var retries = 0
        var watched = 0
        val error = "Could not reach the server. Check your connection and try again."
        val state = CatalogHomeState(loading = false, error = error, unreachable = true)
        compose.setContent { MaterialTheme { TouchCatalogHome(state, account, {}, { retries++ }, onWatchDownloads = { watched++ }) } }
        compose.onNodeWithText("Could not reach the server. Your downloads still play.").assertExists()
        compose.onNodeWithText("Could not reach the server. Check your connection and try again.").assertDoesNotExist()
        val watch = compose.onNodeWithTag("home:watch-downloads").getUnclippedBoundsInRoot()
        val retry = compose.onNodeWithTag("home:retry").getUnclippedBoundsInRoot()
        assertTrue(retry.top >= watch.bottom, "Retry comes second")
        compose.onNodeWithTag("home:watch-downloads").performClick()
        compose.onNodeWithTag("home:retry").performClick()
        assertEquals(1, watched)
        assertEquals(1, retries)
    }

    @Test fun librariesTabOnlyExposesLibrariesWhileHomeKeepsWatchingRows() {
        val library = MediaItem("library", "A Library", "CollectionFolder", isFolder = true)
        val state = CatalogHomeState(
            rows = listOf(
                HomeRow("resume", "Continue watching", listOf(movie)),
                HomeRow("libraries", "Libraries", listOf(library), library = true)
            ),
            libraries = listOf(library),
            loading = false
        )
        compose.setContent { MaterialTheme { TouchCatalogHome(state, account, {}, {}, librariesOnly = true) } }
        compose.onNodeWithTag("touch:card:library").assertExists()
        compose.onNodeWithTag("touch:card:movie").assertDoesNotExist()
    }

    @Test fun gridOffersAnEmptyStateAndReportsSortAndBackActions() {
        var sorted: Pair<String, Boolean>? = null
        var gridState by mutableStateOf(CatalogGridState(account, MediaItem("library", "A Library")))
        var backs = 0
        compose.setContent {
            MaterialTheme {
                TouchCatalogGrid(gridState, {}, {}, { key, descending ->
                    sorted = key to descending
                    gridState = gridState.copy(sortBy = key, descending = descending)
                }, {}, { backs++ })
            }
        }
        compose.onNodeWithText("Nothing here yet.").assertExists()
        compose.onNodeWithTag("touch:sort").assertTextEquals("Title")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Ascending, Collapsed")).performClick()
        compose.onNodeWithTag(
            "touch:sort"
        ).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Ascending, Expanded"))
        compose.onNodeWithText("Descending").performClick()
        assertEquals("SortName" to true, sorted)
        compose.onNodeWithTag("touch:sort").assertTextEquals("Title")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Descending, Collapsed"))
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }

    @Test fun detailResumeAndRestartUseDifferentPlaybackOffsets() {
        val resumable = movie.copy(userData = ItemUserData(playbackPositionTicks = 300_000_000))
        var resume: Boolean? = null
        compose.setContent {
            MaterialTheme {
                TouchCatalogDetail(CatalogDetailState(account, resumable, loading = false), {}, {}, {}, {}, {}, { item, shouldResume ->
                    assertEquals(resumable, item)
                    resume = shouldResume
                }, {})
            }
        }
        compose.onNodeWithTag("touch:detail:primary").performScrollTo().performClick()
        assertEquals(true, resume)
        compose.onNodeWithText("Play from start").performScrollTo().performClick()
        assertEquals(false, resume)
    }

    // CAT-14a (phone review P-9): two "Sintel, 2010" cards from different libraries say which is which, aloud too.
    @Test fun sameNameSearchResultsNameTheirLibrary() {
        val first = MediaItem("a", "Sintel", "Movie", productionYear = 2010)
        val second = MediaItem("b", "Sintel", "Movie", productionYear = 2010)
        val row = app.pictureshow.core.HomeRow(
            "Movie",
            "Movies",
            listOf(first, second),
            libraryNames = mapOf("a" to "Movies", "b" to "Open Movies")
        )
        compose.setContent {
            MaterialTheme {
                TouchSearchScreen(SearchState(query = "Sintel", rows = listOf(row), completed = true), account, {}, {}, {}, {}, {}, {})
            }
        }
        compose.onNodeWithText("Open Movies", substring = true, useUnmergedTree = true).assertExists()
        compose.onAllNodesWithContentDescription("Open Movies", substring = true).assertCountEquals(1)
    }

    @Test fun pendingPlaybackKeepsThePageAndWithholdsStaleResumeUntilFresh() {
        // The page used to be hidden here (a recorded gap against CAT-08); the controls now stay, without the stale resume.
        val resumable = movie.copy(userData = ItemUserData(playbackPositionTicks = 300_000_000))
        var state by mutableStateOf(CatalogDetailState(account, resumable, loading = false, playbackPending = true))
        compose.setContent { MaterialTheme { TouchCatalogDetail(state, {}, {}, {}, {}, {}, { _, _ -> }, {}) } }
        compose.onNodeWithText("Saving progress…").assertExists()
        compose.onNodeWithTag("touch:detail:primary").assertIsEnabled().assertTextEquals("Play")
        compose.runOnIdle { state = state.copy(playbackPending = false) }
        compose.onNodeWithTag("touch:detail:primary").assertIsEnabled().assertTextEquals(resumeLabel(300_000_000))
    }

    @Test fun emptySeriesCannotPlayOrBeMarkedWatched() {
        val series = MediaItem("series", "A Series", "Series", childCount = 0)
        compose.setContent {
            MaterialTheme {
                val empty = CatalogDetailState(account, series, loading = false, readSucceeded = true)
                TouchCatalogDetail(empty, {}, {}, {}, {}, {}, { _, _ -> }, {})
            }
        }
        compose.onNodeWithTag("touch:detail:primary").assertIsNotEnabled()
        compose.onNodeWithText("Mark watched").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("No episodes are available.").performScrollTo().assertExists()
    }

    @Test fun personScreenKeepsBiographyAndItsCatalogFailureReachable() {
        val person = MediaItem("person", "A Performer", "Person", overview = "An original biography.")
        var retries = 0
        compose.setContent {
            MaterialTheme {
                TouchPersonScreen(PersonState(CatalogGridState(account, person, error = "Titles unavailable"), person), {
                }, {}, { retries++ }, {})
            }
        }
        compose.onNodeWithText("An original biography.").assertExists()
        compose.onNodeWithText("Titles unavailable").assertExists()
        compose.onNodeWithText("Retry").performClick()
        assertEquals(1, retries)
    }

    // CAT-17a on touch (rc67 use pass): the page was the biography beside a floating photo, then loose cards.
    @Test fun personScreenLeadsWithNameAndLifeThenRowsByKind() {
        val person = MediaItem(
            "person",
            "A Performer",
            "Person",
            overview = "An original biography.",
            premiereDate = "1931-03-02T00:00:00.0000000Z",
            recordingEndDate = "2004-06-10T00:00:00.0000000Z"
        )
        val film = MediaItem("film", "Invented Film", "Movie", productionYear = 1999)
        val episodes = (1..3).map {
            MediaItem("episode-$it", "Invented Episode $it", "Episode", seriesId = "show", seriesName = "Invented Show")
        }
        var opened: String? = null
        compose.setContent {
            MaterialTheme {
                val grid = CatalogGridState(account, person, items = listOf(film) + episodes, total = 4)
                TouchPersonScreen(PersonState(grid, person), { opened = it.id }, {}, {}, {})
            }
        }
        compose.onNodeWithTag("touch:person:name").assertTextEquals("A Performer")
        compose.onNodeWithTag("touch:person:facts").assertTextEquals("March 2, 1931 – June 10, 2004 (aged 73)")
        compose.onNodeWithText("An original biography.").assertExists()
        compose.onNodeWithText("Movies").assertExists()
        compose.onNodeWithTag("touch:person-page").performScrollToNode(hasText("Shows"))
        compose.onNodeWithText("3 episodes", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Invented Episode 1").assertDoesNotExist()
        compose.onNodeWithTag("touch:card:show").performClick()
        assertEquals("show", opened)
    }

    @Test fun searchKeyboardSubmitsAndRecentSearchCanBeReusedAndCleared() {
        var query = ""
        var submits = 0
        var recent: String? = null
        var clears = 0
        compose.setContent {
            MaterialTheme {
                TouchSearchScreen(SearchState(recent = listOf("A query")), account, {
                    query = it
                }, { submits++ }, { recent = it }, { clears++ }, {}, {})
            }
        }
        compose.onNodeWithTag("touch:search:query").performTextReplacement("film")
        assertEquals("film", query)
        compose.onNodeWithTag("touch:search:query").performImeAction()
        assertEquals(1, submits)
        compose.onNodeWithText("A query").performScrollTo().performClick()
        assertEquals("A query", recent)
        compose.onNodeWithContentDescription("Clear recent searches").performScrollTo().performClick()
        assertEquals(1, clears)
    }

    @Test fun searchDistinguishesEmptyResultsFromOfflineFailureAndAllowsRetry() {
        var state by mutableStateOf(SearchState(query = "film", completed = true))
        var retries = 0
        compose.setContent { MaterialTheme { TouchSearchScreen(state, account, {}, {}, {}, {}, { retries++ }, {}) } }
        compose.onNodeWithText("No results for “film”.").assertExists()
        compose.runOnIdle { state = state.copy(allFailed = true, someFailed = true) }
        compose.onNodeWithText("No results for “film”.").assertDoesNotExist()
        compose.onNodeWithText("Could not search the server. Check your connection and try again.").assertExists()
        compose.onNodeWithText("Retry").performClick()
        assertEquals(1, retries)
    }

    @Test fun castCreditOpensAPersonWithTheirPortraitInsteadOfAnActorItem() {
        val credit = MediaPerson("performer", "A Performer", role = "The Guide", type = "Actor", primaryImageTag = "portrait")
        var opened: MediaItem? = null
        compose.setContent {
            MaterialTheme {
                TouchCatalogDetail(CatalogDetailState(account, movie.copy(people = listOf(credit)), loading = false), {
                    opened = it
                }, {}, {}, {}, {}, { _, _ -> }, {})
            }
        }
        compose.onNodeWithTag("touch:person:performer").performScrollTo().performClick()
        assertEquals("Person", opened?.type)
        assertEquals("performer", opened?.id)
        assertEquals("portrait", opened?.imageTags?.get("Primary"))
    }

    @Test fun playbackChoiceUsesNextUpAndNeverStartsWhileEpisodesAreLoading() {
        val first = MediaItem("first", "First episode", "Episode", userData = ItemUserData(played = true))
        val second = MediaItem("second", "Second episode", "Episode")
        val next = MediaItem("next", "Upcoming episode", "Episode")
        val series = MediaItem("series", "A Series", "Series")
        val state = CatalogDetailState(account, series, loading = false, nextUp = listOf(next), episodes = listOf(first, second))
        assertEquals(next, touchDetailPlayItem(state))
        assertEquals(second, touchDetailPlayItem(state.copy(nextUp = emptyList())))
        assertNull(touchDetailPlayItem(state.copy(loading = true)))
        assertNull(touchDetailPlayItem(state.copy(playbackPending = true)))
    }
}
