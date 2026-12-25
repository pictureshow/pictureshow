/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.TitleClient
import app.pictureshow.core.TrailerChoice
import app.pictureshow.core.User
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/**
 * CAT-05/06 TV detail, series and season action hierarchy: one prominent Play/Resume pill, Play from start beside it
 * only when there is progress, then a compact single row of round icon buttons with captions (Favorite, Download,
 * Find subtitles, Trailer, Mark watched — never destructive next to Play), and Series/Season sharing the same layout.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class TvDetailActionsTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val account = Account(Server("s", "Demo", "https://media.example.test", "12.0.0"), User("u", "Viewer"), "fake")
    private val trailerEntry = DiscoveryEntry(
        card = MediaItem("tr1", "Official Trailer", "Trailer"),
        subtitle = "YouTube",
        trailer = TrailerChoice(key = "tr1", title = "Official Trailer", url = "https://youtu.be/dQw4w9WgXcQ", youTubeId = "dQw4w9WgXcQ")
    )
    private val trailerRow = DiscoveryRow("trailers", "Trailer", true, listOf(trailerEntry))

    private fun key(key: Key) = compose.onRoot().performKeyInput { pressKey(key) }
    private fun bounds(tag: String) = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()

    private fun assertSingleRowInOrder(tags: List<String>) {
        val rects = tags.map { it to bounds(it) }
        val firstTop = rects.first().second.top
        rects.forEach { (tag, rect) ->
            assertTrue(abs((rect.top - firstTop).value) <= 6f, "$tag wrapped onto another row: $rect vs firstTop=$firstTop")
            assertTrue(rect.right <= 916.dp, "$tag extends past TV safe margin: $rect")
        }
        rects.zipWithNext().forEach { (left, right) ->
            assertTrue(left.second.right <= right.second.left + 1.dp, "${left.first} must sit left of ${right.first}: $left / $right")
        }
    }

    @Test
    fun movieWithoutProgressHidesPlayFromStartAndRendersCompactRoundIconRow() {
        val movie = MediaItem(
            "movie",
            "Invented Film",
            "Movie",
            productionYear = 2024,
            overview = "A short invented overview.",
            genres = listOf("Drama", "Sci-Fi"),
            canDownload = true
        )
        val state = mutableStateOf(CatalogDetailState(account, movie, loading = true))
        var favorites = 0
        var downloads = 0
        var subtitles = 0
        var trailers = 0
        var watched = 0
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        compose.setContent {
            PictureshowTheme {
                CatalogDetail(
                    state.value,
                    onOpen = {},
                    onSeason = {},
                    onPlayed = { watched++ },
                    onFavorite = { favorites++ },
                    onRetry = {},
                    onPendingAction = { true },
                    origin = movie,
                    onDownload = { _, _, _ -> downloads++ },
                    discovery = listOf(trailerRow),
                    onDiscovery = { trailers++ },
                    onSubtitleDownload = { subtitles++ }
                )
            }
        }
        // Cold open completes with no progress: Play from start must NOT appear.
        compose.runOnIdle { state.value = state.value.copy(loading = false, readSucceeded = true) }
        compose.waitForIdle()
        compose.onNodeWithTag("detail:play").assertIsFocused().assertIsDisplayed()
        compose.onNodeWithTag("detail:from-start", useUnmergedTree = true).assertDoesNotExist()
        val expected = listOf("detail:play", "detail:played", "detail:favorite", "detail:download", "detail:subtitles", "detail:trailer")
        assertSingleRowInOrder(expected)
        listOf("detail:played", "detail:favorite", "detail:download", "detail:subtitles", "detail:trailer").forEach { tag ->
            val width = bounds(tag).right - bounds(tag).left
            assertTrue(width <= 84.dp, "$tag should be a compact round icon slot, was $width")
        }
        // Every action is reachable by D-pad Right, in the order it is drawn.
        key(Key.DirectionRight)
        compose.onNodeWithTag("detail:played").assertIsFocused()
        key(Key.DirectionCenter)
        key(Key.DirectionRight)
        compose.onNodeWithTag("detail:favorite").assertIsFocused()
        key(Key.DirectionCenter)
        key(Key.DirectionRight)
        compose.onNodeWithTag("detail:download").assertIsFocused()
        key(Key.DirectionCenter)
        key(Key.DirectionRight)
        compose.onNodeWithTag("detail:subtitles").assertIsFocused()
        key(Key.DirectionCenter)
        key(Key.DirectionRight)
        compose.onNodeWithTag("detail:trailer").assertIsFocused()
        key(Key.DirectionCenter)
        compose.runOnIdle {
            assertEquals(1, favorites)
            assertEquals(1, downloads)
            assertEquals(1, subtitles)
            assertEquals(1, trailers)
            assertEquals(1, watched)
        }
    }

    @Test
    fun movieWithProgressPlacesPlayFromStartBesideResumeOnOneRow() {
        val movie = MediaItem(
            "movie",
            "Invented Film",
            "Movie",
            productionYear = 2024,
            overview = "A short invented overview.",
            canDownload = true,
            userData = ItemUserData(playbackPositionTicks = 600_000_000L)
        )
        val plays = mutableListOf<Pair<MediaItem, Boolean>>()
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        compose.setContent {
            PictureshowTheme {
                CatalogDetail(
                    CatalogDetailState(account, movie, loading = false, readSucceeded = true),
                    onOpen = {},
                    onSeason = {},
                    onPlayed = {},
                    onFavorite = {},
                    onRetry = {},
                    onPlay = { item, resume -> plays += item to resume },
                    onDownload = { _, _, _ -> },
                    discovery = listOf(trailerRow),
                    onSubtitleDownload = {}
                )
            }
        }
        compose.waitForIdle()
        val expected = listOf(
            "detail:play",
            "detail:from-start",
            "detail:played",
            "detail:favorite",
            "detail:download",
            "detail:subtitles",
            "detail:trailer"
        )
        assertSingleRowInOrder(expected)
        compose.onNodeWithTag("detail:play").assertIsFocused()
        key(Key.DirectionRight)
        compose.onNodeWithTag("detail:from-start").assertIsFocused()
        key(Key.DirectionCenter)
        compose.runOnIdle { assertEquals(listOf(movie to false), plays) }
    }

    @Test
    fun showPageHasTheEpisodesOverviewAboveCompactActionsAndOmitsFromStartWithoutProgress() {
        // CAT-06b: a show's page describes the episode Play starts.
        val ep = MediaItem("ep1", "Pilot", "Episode", parentIndexNumber = 1, indexNumber = 1, overview = "Everybody arrives.")
        val season = MediaItem("s1", "Season 1", "Season", seriesId = "ser")
        val series = MediaItem(
            "ser",
            "Invented Series",
            "Series",
            productionYear = 2023,
            overview = "An anthology of invented stories.",
            genres = listOf("Sci-Fi", "Thriller")
        )
        var trailers = 0
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        compose.setContent {
            PictureshowTheme {
                CatalogDetail(
                    CatalogDetailState(
                        account,
                        series,
                        loading = false,
                        readSucceeded = true,
                        nextUp = listOf(ep),
                        seasons = listOf(season),
                        selectedSeasonId = season.id,
                        episodes = listOf(ep)
                    ),
                    onOpen = {},
                    onSeason = {},
                    onPlayed = {},
                    onFavorite = {},
                    onRetry = {},
                    onDownload = { _, _, _ -> },
                    discovery = listOf(trailerRow),
                    onDiscovery = { trailers++ },
                    onSubtitleDownload = {}
                )
            }
        }
        compose.waitForIdle()
        val overview = compose.onNodeWithText("Everybody arrives.").getUnclippedBoundsInRoot()
        val play = bounds("detail:play")
        assertTrue(overview.bottom <= play.top, "The overview must sit above actions like Movie detail: $overview / $play")
        compose.onNodeWithTag("detail:from-start", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("detail:subtitles", useUnmergedTree = true).assertDoesNotExist()
        assertSingleRowInOrder(listOf("detail:play", "detail:played", "detail:favorite", "detail:download", "detail:trailer"))
        repeat(4) { key(Key.DirectionRight) }
        compose.onNodeWithTag("detail:trailer").assertIsFocused()
        key(Key.DirectionCenter)
        compose.runOnIdle { assertEquals(1, trailers) }
    }

    /** CAT-09: a show whose next episode is in a season that isn't open has the show's own button, which asks first. */
    @Test
    fun aWholeShowsWatchedButtonAsksBeforeItMarks() {
        val series = MediaItem("ser", "Invented Series", "Series", recursiveItemCount = 12)
        val season = MediaItem("s1", "Season 1", "Season", seriesId = "ser")
        var marks = 0
        val http = HttpClient(MockEngine { respond("", HttpStatusCode.NoContent) })
        val memory = TitleMenuState.Memory()
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        compose.setContent {
            val menu = TitleMenuState(
                series,
                account,
                null,
                TitleClient(http, ClientIdentity("TV", "tv", "1")),
                rememberCoroutineScope(),
                memory,
                touch = false,
                onFindSubtitles = null,
                onPlayAll = null,
                onOpenWith = null,
                onWatchTogether = null,
                season = SeasonMenuActions({ marks++ }, {}, onDownload = null),
                watching = null,
                onShare = {}
            )
            PictureshowTheme {
                CatalogDetail(
                    CatalogDetailState(
                        account,
                        series,
                        loading = false,
                        readSucceeded = true,
                        nextUp = listOf(MediaItem("e9", "Later", "Episode", parentIndexNumber = 2, indexNumber = 1)),
                        seasons = listOf(season),
                        selectedSeasonId = season.id,
                        episodes = listOf(MediaItem("e1", "Pilot", "Episode", parentIndexNumber = 1, indexNumber = 1))
                    ),
                    onOpen = {},
                    onSeason = {},
                    onPlayed = { marks++ },
                    onFavorite = {},
                    onRetry = {},
                    menu = menu,
                    onEpisodeMark = { _, _ -> marks += 100 }
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("detail:played").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.runOnIdle { assertEquals(0, marks) }
        compose.onNodeWithTag("detail:menu:show-cancel").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.runOnIdle {
            assertEquals(0, marks)
            assertEquals(TitleMenuState.Place.Closed, memory.place)
        }
        compose.onNodeWithTag("detail:played").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.onNodeWithTag("detail:menu:show-mark").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.runOnIdle { assertEquals(1, marks) }
        http.close()
    }

    /** CAT-06b: back from an episode's end the page names the next one, and that one is what its Watched button marks. */
    @Test
    fun theWatchedButtonMarksTheEpisodeThePageNamesAfterAViewing() {
        fun episode(number: Int, played: Boolean) = MediaItem(
            "e$number",
            "Part $number",
            "Episode",
            parentIndexNumber = 1,
            indexNumber = number,
            userData = ItemUserData(played = played)
        )
        val waiting = CatalogDetailState(
            account,
            MediaItem("ser", "Invented Series", "Series"),
            loading = false,
            readSucceeded = true,
            playbackPending = true,
            nextUp = listOf(episode(3, true), episode(4, false)),
            seasons = listOf(MediaItem("s1", "Season 1", "Season", seriesId = "ser")),
            selectedSeasonId = "s1",
            episodes = listOf(episode(3, true), episode(4, false), episode(5, false))
        )
        val state = mutableStateOf(waiting)
        val marked = mutableListOf<String>()
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        compose.setContent {
            PictureshowTheme {
                CatalogDetail(
                    state.value,
                    onOpen = {},
                    onSeason = {},
                    onPlayed = { marked += "the show" },
                    onFavorite = {},
                    onRetry = {},
                    onPendingAction = {
                        it()
                        true
                    },
                    onEpisodeMark = { episode, _ -> marked += episode.id }
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("detail:episode-title").assertTextEquals("4. Part 4")
        compose.onNodeWithTag("detail:played-pending").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.runOnIdle { state.value = waiting.copy(playbackPending = false, nextUp = listOf(episode(4, false))) }
        compose.waitUntil(5_000) { marked.isNotEmpty() }
        compose.runOnIdle { assertEquals(listOf("e4"), marked) }
    }

    @Test
    fun seriesWithProgressPlacesPlayFromStartBesideResume() {
        val ep = MediaItem(
            "ep2",
            "Second Chapter",
            "Episode",
            parentIndexNumber = 1,
            indexNumber = 2,
            userData = ItemUserData(playbackPositionTicks = 900_000_000L)
        )
        val series = MediaItem("ser", "Invented Series", "Series", overview = "Overview text.")
        val plays = mutableListOf<Pair<MediaItem, Boolean>>()
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        compose.setContent {
            PictureshowTheme {
                CatalogDetail(
                    CatalogDetailState(account, series, loading = false, readSucceeded = true, nextUp = listOf(ep)),
                    onOpen = {},
                    onSeason = {},
                    onPlayed = {},
                    onFavorite = {},
                    onRetry = {},
                    onPlay = { item, resume -> plays += item to resume },
                    onDownload = { _, _, _ -> }
                )
            }
        }
        compose.waitForIdle()
        assertSingleRowInOrder(listOf("detail:play", "detail:from-start", "detail:played", "detail:favorite", "detail:download"))
        key(Key.DirectionRight)
        compose.onNodeWithTag("detail:from-start").assertIsFocused()
        key(Key.DirectionCenter)
        compose.runOnIdle { assertEquals(listOf(ep to false), plays) }
    }

    @Test
    fun seasonShowsItsPlayTargetsOverviewAboveCompactActionsAndKeepsSeasonNameVisible() {
        // CAT-06b: a Season page describes the episode Play starts, so the overview above the actions is that episode's.
        val ep = MediaItem("ep1", "First Episode", "Episode", parentIndexNumber = 3, indexNumber = 1, overview = "The crew sets out.")
        val season = MediaItem(
            "s3",
            "Season 3",
            "Season",
            seriesId = "ser",
            parentLogoItemId = "ser",
            parentLogoImageTag = "logo-tag",
            overview = "Six new stories in the third season."
        )
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        compose.setContent {
            PictureshowTheme {
                CatalogDetail(
                    CatalogDetailState(account, season, loading = false, readSucceeded = true, episodes = listOf(ep)),
                    onOpen = {},
                    onSeason = {},
                    onPlayed = {},
                    onFavorite = {},
                    onRetry = {},
                    onDownload = { _, _, _ -> }
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("detail:title").assertIsDisplayed()
        compose.onNodeWithTag("detail:episode-title").assertTextEquals("1. First Episode").assertIsDisplayed()
        val overview = compose.onNodeWithText("The crew sets out.").getUnclippedBoundsInRoot()
        val play = bounds("detail:play")
        assertTrue(overview.bottom <= play.top, "Season overview must sit above actions like Movie detail: $overview / $play")
        compose.onNodeWithTag("detail:from-start", useUnmergedTree = true).assertDoesNotExist()
        assertSingleRowInOrder(listOf("detail:play", "detail:played", "detail:favorite", "detail:download"))
    }

    @Test
    fun seasonWithProgressPlacesPlayFromStartBesideResume() {
        val ep = MediaItem(
            "ep1",
            "First Episode",
            "Episode",
            parentIndexNumber = 3,
            indexNumber = 1,
            userData = ItemUserData(playbackPositionTicks = 450_000_000L)
        )
        val season = MediaItem("s3", "Season 3", "Season", seriesId = "ser", overview = "Season overview.")
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        compose.setContent {
            PictureshowTheme {
                CatalogDetail(
                    CatalogDetailState(account, season, loading = false, readSucceeded = true, episodes = listOf(ep)),
                    onOpen = {},
                    onSeason = {},
                    onPlayed = {},
                    onFavorite = {},
                    onRetry = {},
                    onDownload = { _, _, _ -> }
                )
            }
        }
        compose.waitForIdle()
        assertSingleRowInOrder(listOf("detail:play", "detail:from-start", "detail:played", "detail:favorite", "detail:download"))
    }
}
