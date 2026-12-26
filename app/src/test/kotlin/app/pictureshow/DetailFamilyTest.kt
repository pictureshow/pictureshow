/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.lifecycle.ViewModelStore
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ItemPage
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.MediaPerson
import app.pictureshow.core.RemoteTrailer
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** Round 5 Part L: the Season, Series, Episode and Movie pages on TV (CAT-05c, CAT-06a/06b, CAT-30a, CAT-33). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@OptIn(ExperimentalCoroutinesApi::class)
class DetailFamilyTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake")
    private val series = MediaItem("series", "Invented series", "Series", childCount = 2)
    private val season1 = MediaItem("s1", "Season 1", "Season", seriesId = "series", indexNumber = 1, childCount = 2)
    private val season2 = MediaItem("s2", "Season 2", "Season", seriesId = "series", indexNumber = 2, childCount = 2)
    private fun episode(id: String, index: Int, data: ItemUserData = ItemUserData()) = MediaItem(
        id,
        "Episode $index",
        "Episode",
        seriesId = "series",
        seriesName = "Invented series",
        parentIndexNumber = 1,
        indexNumber = index,
        overview = "What happens in episode $index.",
        runTimeTicks = 11 * 60 * 10_000_000L,
        userData = data
    )
    private val episodes = listOf(
        episode("e1", 1, ItemUserData(played = true)),
        episode("e2", 2, ItemUserData(playbackPositionTicks = 120 * 10_000_000L)),
        episode("e3", 3)
    )

    private fun key(key: Key) {
        compose.onNodeWithTag("detail").performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun showSeason(
        seasons: List<MediaItem> = listOf(season1, season2),
        onPlay: (MediaItem, Boolean) -> Unit = { _, _ -> },
        onOpen: (MediaItem) -> Unit = {},
        onSeason: (MediaItem) -> Unit = {}
    ) = compose.setContent {
        MaterialTheme(colorScheme = darkColorScheme()) {
            CatalogDetail(
                CatalogDetailState(
                    account,
                    // Its cast makes the page taller than the screen, so focus on the strip could scroll the header away.
                    season1.copy(people = (1..6).map { MediaPerson("p$it", "Person $it", "Role $it", "Actor", null) }),
                    loading = false,
                    seasons = seasons,
                    selectedSeasonId = "s1",
                    episodes = episodes,
                    readSucceeded = true
                ),
                onOpen,
                onSeason,
                {},
                {},
                {},
                onPlay = onPlay
            )
        }
    }

    @Test fun theSeasonHeaderDescribesThePlayTargetThenTheFocusedEpisode() {
        showSeason()
        compose.onNodeWithTag("detail:play").assertIsFocused()
        compose.onNodeWithText("2. Episode 2").assertIsDisplayed()
        compose.onNodeWithText("What happens in episode 2.").assertIsDisplayed()
        key(Key.DirectionDown)
        key(Key.DirectionDown)
        compose.onNodeWithTag("detail:episodes:e2").assertIsFocused().assertIsDisplayed()
        key(Key.DirectionRight)
        compose.onNodeWithTag("detail:episodes:e3").assertIsFocused()
        compose.onNodeWithText("3. Episode 3").assertIsDisplayed()
        compose.onNodeWithText("What happens in episode 3.").assertIsDisplayed()
        // The page stays at its top: the header describing the focused episode is whole on screen above it.
        val title = compose.onNodeWithTag("detail:episode-title").getUnclippedBoundsInRoot()
        assertTrue(title.top >= compose.onNodeWithTag("detail").getUnclippedBoundsInRoot().top, "The header scrolled off: $title")
    }

    @Test fun okOnAStripEpisodePlaysItResumedAndInfoOpensItsPage() {
        val played = mutableListOf<Pair<String, Boolean>>()
        val opened = mutableListOf<String>()
        showSeason(onPlay = { item, resume -> played += item.id to resume }, onOpen = { opened += it.id })
        key(Key.DirectionDown)
        key(Key.DirectionDown)
        compose.onNodeWithTag("detail:episodes:e2").assertIsFocused()
        key(Key.DirectionCenter)
        compose.runOnIdle { assertEquals(listOf("e2" to true), played) }
        key(Key.DirectionRight)
        key(Key.DirectionCenter)
        // PLAY-62: an unwatched item's press is resume-style; the player reads its start from the server.
        compose.runOnIdle { assertEquals(listOf("e2" to true, "e3" to true), played) }
        key(Key.Info)
        compose.runOnIdle { assertEquals(listOf("e3"), opened) }
    }

    @Test fun theSeasonTabsSwitchSeasonsInPlace() {
        val chosen = mutableListOf<String>()
        showSeason(onSeason = { chosen += it.id })
        compose.onNodeWithTag("detail:season-tabs").assertIsDisplayed()
        key(Key.DirectionDown)
        compose.onNodeWithTag("detail:season-tab:s1").assertIsFocused()
        key(Key.DirectionRight)
        key(Key.DirectionCenter)
        compose.runOnIdle { assertEquals(listOf("s2"), chosen) }
    }

    // The strip used to give the focus to a card the header didn't name, so Mark watched marked another episode.
    @Test fun afterAnotherSeasonIsChosenTheHeaderAndMarkWatchedAreAboutTheEpisodeInFocus() {
        val other = listOf(1, 2, 3, 4).map { episode("o$it", it, ItemUserData(played = it < 4)).copy(parentIndexNumber = 2) }
        val marked = mutableListOf<String>()
        var state by mutableStateOf(
            CatalogDetailState(
                account,
                season1,
                loading = false,
                seasons = listOf(season1, season2),
                selectedSeasonId = "s1",
                episodes = episodes,
                readSucceeded = true
            )
        )
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CatalogDetail(
                    state,
                    {},
                    { state = state.copy(item = season2, selectedSeasonId = "s2", episodes = other) },
                    {},
                    {},
                    {},
                    onEpisodeMark = { episode, _ -> marked += episode.id }
                )
            }
        }
        key(Key.DirectionDown)
        key(Key.DirectionDown)
        key(Key.DirectionRight)
        compose.onNodeWithTag("detail:episodes:e3").assertIsFocused()
        key(Key.DirectionUp)
        key(Key.DirectionRight)
        key(Key.DirectionCenter)
        compose.onNodeWithTag("detail:season-tab:s2").assertIsFocused()
        key(Key.DirectionDown)
        val focused = other.single { runCatching { compose.onNodeWithTag("detail:episodes:${it.id}").assertIsFocused() }.isSuccess }
        compose.onNodeWithText("${focused.indexNumber}. ${focused.name}").assertExists()
        compose.onNodeWithTag("detail:played").performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { assertEquals(listOf(focused.id), marked) }
    }

    // The player went on into the next season, whose episode has no card here: the first card gets the focus instead.
    @Test fun backFromAnEpisodeOfAnotherSeasonMarkWatchedIsAboutTheCardInFocus() {
        val marked = mutableListOf<String>()
        var leftOn by mutableStateOf<String?>(null)
        var state by mutableStateOf(
            CatalogDetailState(
                account,
                season1,
                loading = false,
                seasons = listOf(season1, season2),
                selectedSeasonId = "s1",
                episodes = episodes,
                readSucceeded = true
            )
        )
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CompositionLocalProvider(LocalLeftOn provides leftOn) {
                    CatalogDetail(state, {}, {}, {}, {}, {}, onEpisodeMark = { episode, _ -> marked += episode.id })
                }
            }
        }
        key(Key.DirectionDown)
        key(Key.DirectionDown)
        key(Key.DirectionRight)
        compose.onNodeWithTag("detail:episodes:e3").assertIsFocused()
        compose.runOnIdle {
            leftOn = "next-season-1"
            state = state.copy(loading = true)
        }
        compose.waitForIdle()
        compose.runOnIdle { state = state.copy(loading = false) }
        compose.waitForIdle()
        compose.onNodeWithTag("detail:episodes:e1").assertIsFocused()
        compose.onNodeWithText("1. Episode 1").assertExists()
        compose.onNodeWithTag("detail:played").performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { assertEquals(listOf("e1"), marked) }
    }

    @Test fun aSeasonWithNoSiblingsHasNoTabs() {
        showSeason(seasons = emptyList())
        compose.onNodeWithTag("detail:season-tabs").assertDoesNotExist()
    }

    @Test fun theWholeStripIsOnTheFirstScreen() {
        showSeason()
        val root = compose.onNodeWithTag("detail").getUnclippedBoundsInRoot()
        val card = compose.onNodeWithTag("detail:episodes:e1").getUnclippedBoundsInRoot()
        assertTrue(card.bottom <= root.bottom, "The strip's cards end at ${card.bottom}, below the screen's ${root.bottom}")
    }

    @Test fun aShowOpensOnItsNextEpisodeWithItsSeasonsUnderTheActions() {
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CatalogDetail(
                    CatalogDetailState(
                        account,
                        series.copy(
                            productionYear = 2010,
                            recordingStatus = "Ended",
                            recordingEndDate = "2018-09-03T04:00:00Z",
                            studios = listOf(app.pictureshow.core.NamedItem("n", "Invented Network"))
                        ),
                        loading = false,
                        nextUp = listOf(episodes[1]),
                        seasons = listOf(season1, season2),
                        selectedSeasonId = "s1",
                        episodes = episodes,
                        readSucceeded = true
                    ),
                    {},
                    {},
                    {},
                    {},
                    {}
                )
            }
        }
        compose.onNodeWithText("2. Episode 2").assertIsDisplayed()
        key(Key.DirectionDown)
        compose.onNodeWithTag("detail:season-tab:s1").assertIsFocused()
        key(Key.DirectionDown)
        compose.onNodeWithTag("detail:episodes:e2").assertIsFocused().assertIsDisplayed()
        key(Key.DirectionUp)
        compose.onNodeWithTag("detail:season-tab:s1").assertIsFocused()
        key(Key.DirectionUp)
        compose.onNodeWithTag("detail:play").assertIsFocused()
    }

    @Test fun thePlayPillGrowsFromItsLeftEdgeSoItStaysOnTheTextColumn() {
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CatalogDetail(
                    CatalogDetailState(account, MediaItem("film", "Invented film", "Movie"), loading = false, readSucceeded = true),
                    {},
                    {},
                    {},
                    {},
                    {}
                )
            }
        }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithTag("detail:play").assertIsFocused()
        val title = compose.onNodeWithTag("detail:title").getUnclippedBoundsInRoot()
        val play = compose.onNodeWithTag("detail:play").getUnclippedBoundsInRoot()
        assertTrue(play.left >= title.left, "The focused Play starts at ${play.left}, left of the title's ${title.left}")
    }

    @Test fun peopleAreRoundHeadshotsWithTheirRoles() {
        val film = MediaItem(
            "film",
            "Invented film",
            "Movie",
            people = listOf(MediaPerson("p1", "Ada Example", "The Lead", "Actor", null))
        )
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CatalogDetail(CatalogDetailState(account, film, loading = false, readSucceeded = true), {}, {}, {}, {}, {})
            }
        }
        compose.onNodeWithTag("detail:people:p1").assertExists()
        compose.onNodeWithText("The Lead", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("AE", useUnmergedTree = true).assertExists()
    }

    @Test fun aCreditWithNoRoleNamesItsKindInWords() {
        assertEquals("Guest star", personKindLabel("GuestStar"))
        assertEquals("Director", personKindLabel("Director"))
    }

    @Test fun anOnlineTrailersPictureComesOnlyFromTheViewersServer() {
        val film = MediaItem(
            "film",
            "Invented film",
            "Movie",
            backdropImageTags = listOf("backdrop"),
            remoteTrailers = listOf(
                RemoteTrailer("https://www.youtube.com/watch?v=Cbnm1AYpY8o", "Trailer"),
                RemoteTrailer("https://vimeo.com/12345", "Teaser")
            )
        )
        val server = Server("s", "Server", "http://server.invalid", "12")
        fun trailers(title: MediaItem) = discoveryRows(title, DetailDiscoveryState(), server).single { it.key == "trailers" }.entries
        val entries = trailers(film)
        // Its only backdrop is the page's own: the named tint.
        assertEquals(listOf("", ""), entries.map { it.artworkUrl })
        val second = "http://server.invalid/Items/film/Images/Backdrop/1?tag=second&maxWidth=640&quality=85"
        val more = trailers(film.copy(backdropImageTags = listOf("backdrop", "second")))
        assertEquals(listOf(second, second), more.map { it.artworkUrl })
        assertTrue(entries.all { it.card.parentBackdropImageTags.isEmpty() && it.card.backdropImageTags.isEmpty() })
    }

    @Test fun aSeasonPageReadsItsSiblingsAndMarksTheShownOne() = runTest(StandardTestDispatcher().also(Dispatchers::setMain)) {
        val service = CatalogModelsTest.FakeCatalog()
        val session = CatalogSession(
            service,
            AccountStore(object : TextPersistence {
                override suspend fun read(): String? = null
                override suspend fun write(value: String) {}
            })
        )
        val store = ViewModelStore()
        try {
            service.detail = ClientResult.Success(season1)
            service.seasonItems = ClientResult.Success(ItemPage(listOf(season1, season2)))
            service.episodeBlock = { _, _ -> ClientResult.Success(ItemPage(episodes)) }
            service.actionResult = ClientResult.Success(ItemUserData(played = true))
            val vm = CatalogDetailViewModel(account, season1, session).also { store.put("season", it) }
            testScheduler.advanceUntilIdle()
            assertEquals(listOf("s1", "s2"), vm.state.value.seasons.map(MediaItem::id))
            vm.season(season2)
            testScheduler.advanceUntilIdle()
            // What the server says once Season 2 is marked, when the change reloads the page.
            service.seasonItems = ClientResult.Success(ItemPage(listOf(season1, season2.copy(userData = ItemUserData(played = true)))))
            vm.played()
            testScheduler.advanceUntilIdle()
            assertEquals(Triple("played", "s2", true), service.actions.last())
            assertTrue(vm.state.value.seasons.single { it.id == "s2" }.userData.played)
            assertEquals(false, vm.state.value.item?.userData?.played)
        } finally {
            store.clear()
            Dispatchers.resetMain()
        }
    }
}
