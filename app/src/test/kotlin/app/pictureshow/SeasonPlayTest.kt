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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** A season plays (rc36 projector finding 4): TV opens the season's page from its card; touch has a season Play. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class SeasonPlayTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake")
    private val series = MediaItem("series", "Invented series", "Series", childCount = 2)
    private val season1 = MediaItem("s1", "Season 1", "Season", seriesId = "series", indexNumber = 1, childCount = 1)
    private val season2 = MediaItem("s2", "Season 2", "Season", seriesId = "series", indexNumber = 2, childCount = 3)
    private fun episode(id: String, index: Int, data: ItemUserData = ItemUserData(), location: String? = null) = MediaItem(
        id,
        "Episode $index",
        "Episode",
        seriesId = "series",
        seriesName = "Invented series",
        parentIndexNumber = 2,
        indexNumber = index,
        userData = data,
        locationType = location
    )
    private val episodes = listOf(
        episode("e1", 1, ItemUserData(played = true)),
        episode("e2", 2, location = "Virtual"),
        episode("e3", 3, ItemUserData(playbackPositionTicks = 915_080_000)),
        episode("e4", 4)
    )

    @Test fun aSeasonsTabOnTvShowsItsEpisodesOnTheSamePage() {
        val opened = mutableListOf<String>()
        val chosen = mutableListOf<String>()
        compose.setContent {
            PictureshowTheme {
                CatalogDetail(
                    CatalogDetailState(
                        account,
                        series,
                        loading = false,
                        seasons = listOf(season1, season2),
                        selectedSeasonId = "s1",
                        episodes = listOf(episode("a", 1)),
                        readSucceeded = true
                    ),
                    { opened += it.id },
                    { chosen += it.id },
                    {},
                    {},
                    {}
                )
            }
        }
        compose.onNodeWithTag("detail:season-tab:s2").performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle {
            assertEquals(listOf("s2"), chosen)
            assertEquals(emptyList(), opened)
        }
    }

    @Test fun theTvSeasonPageResumesItsFirstUnfinishedEpisodeAndSkipsMissingOnes() {
        val played = mutableListOf<Pair<String, Boolean>>()
        compose.setContent {
            PictureshowTheme {
                CatalogDetail(
                    CatalogDetailState(
                        account,
                        season2,
                        loading = false,
                        selectedSeasonId = "s2",
                        episodes = episodes,
                        readSucceeded = true
                    ),
                    {},
                    {},
                    {},
                    {},
                    {},
                    onPlay = { item, resume -> played += item.id to resume }
                )
            }
        }
        // The header names the episode; the pill under it says only what it does (CAT-06b, judgement r6 item 2).
        compose.onNodeWithTag("detail:episode-title").assertTextEquals("3. Episode 3")
        compose.onNodeWithText("Resume").assertExists()
        compose.onNodeWithTag("detail:play").performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { assertEquals(listOf("e3" to true), played) }
    }

    @Test fun theEpisodeLastRestedOnIsTheOneTheSeasonPageNamesAndPlays() {
        val played = mutableListOf<Pair<String, Boolean>>()
        compose.setContent {
            PictureshowTheme {
                CatalogDetail(
                    CatalogDetailState(
                        account,
                        season2,
                        loading = false,
                        selectedSeasonId = "s2",
                        episodes = episodes,
                        readSucceeded = true
                    ),
                    {},
                    {},
                    {},
                    {},
                    {},
                    onPlay = { item, resume -> played += item.id to resume }
                )
            }
        }
        compose.onNodeWithTag("detail:episode-title").assertTextEquals("3. Episode 3")
        compose.onNodeWithText("Resume").assertExists()
        // Resting on E4 in the strip, then going back up to Play: the header and Play still mean E4, not the next-up E3.
        compose.onNodeWithTag("detail:episodes:e4").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithTag("detail:play").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithText("Play").assertExists()
        compose.onNodeWithTag("detail:episode-title").assertTextEquals("4. Episode 4")
        compose.onNodeWithTag("detail:play").performSemanticsAction(SemanticsActions.OnClick)
        // PLAY-62: Play on a not-started episode is still a saved resume, so the player reads the server's position.
        compose.runOnIdle { assertEquals(listOf("e4" to true), played) }
    }

    /** The page named E4 while the ring stood on E3, so OK played another episode than the one named. */
    @Test fun backFromAnEpisodeReachedInThePlayerNamesItAndStandsOnItsCard() {
        var on by mutableStateOf<String?>(null)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            PictureshowTheme {
                CompositionLocalProvider(LocalLeftOn provides on) {
                    CatalogDetail(
                        CatalogDetailState(
                            account,
                            season2,
                            loading = false,
                            selectedSeasonId = "s2",
                            episodes = episodes,
                            readSucceeded = true
                        ),
                        {},
                        {},
                        {},
                        {},
                        {},
                        onPlay = { _, _ -> }
                    )
                }
            }
        }
        compose.onNodeWithTag("detail:episodes:e3").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        on = "e4"
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        compose.onNodeWithTag("detail:episode-title").assertTextEquals("4. Episode 4")
        compose.onNodeWithTag("detail:episodes:e4").assertIsFocused()
    }

    @Config(qualifiers = "w600dp-h3000dp-port-xhdpi")
    @Test
    fun touchOffersPlayForTheChosenSeasonOnceItsEpisodesLoad() {
        val state = CatalogDetailState(
            account,
            series,
            loading = false,
            seasons = listOf(season1, season2),
            selectedSeasonId = "s2",
            episodes = episodes,
            readSucceeded = true
        )
        val (season, episode) = requireNotNull(touchSeasonPlay(state))
        assertEquals("s2" to "e3", season.id to episode.id)
        assertNull(touchSeasonPlay(state.copy(loading = true)))
        assertNull(touchSeasonPlay(state.copy(episodes = listOf(episode("gone", 1, location = "Virtual")))))
        assertNull(touchSeasonPlay(state.copy(item = season2)))

        val played = mutableListOf<Pair<String, Boolean>>()
        var shown by mutableStateOf(state)
        compose.setContent {
            PictureshowTheme {
                TouchCatalogDetail(shown, {}, {}, {}, {}, {}, { item, resume -> played += item.id to resume }, {})
            }
        }
        // The page's own Play already starts E3, so the season doesn't offer it a second time.
        compose.onNodeWithTag("touch:detail:season-play").assertDoesNotExist()
        // Next up is in another season: the page's Play goes there, and the season shown has its own.
        shown = state.copy(nextUp = listOf(episode("other", 9)))
        compose.onNodeWithTag("touch:detail:season-play").performClick()
        compose.runOnIdle { assertEquals(listOf("e3" to true), played) }
    }

    /** Back from the player and Play at once: the stop is still on its way, and the server's place is the one from before it. */
    @Test fun aPressRightAfterStoppingStartsWhereItStopped() {
        val service = CatalogModelsTest.FakeCatalog()
        val catalog = CatalogSession(
            service,
            AccountStore(object : TextPersistence {
                override suspend fun read(): String? = null
                override suspend fun write(value: String) = Unit
            })
        )
        // Watched once before, so a kept card alone would start it from zero.
        val kept = episode("e4", 4, ItemUserData(played = true))
        service.detail = app.pictureshow.core.ClientResult.Success(kept)
        fun start() = kotlinx.coroutines.runBlocking {
            freshStartPositionMs(account, catalog, kept, 0, PlaybackStartOrigin.SavedResume, localCopy = false)
        }
        val report = Any()
        catalog.playbackPending("e4", report, stop = app.pictureshow.core.ReportedStop(24_000_000_000L, ended = false))
        assertEquals(2_400_000L, start())
        val pressed = catalog.newest(kept)
        assertEquals(true, resumesOnPress(pressed))
        // It has landed, but Home hasn't been read again and the server is slow to say where the title stands.
        catalog.refresh("e4", report, acknowledged = true)
        service.detail = app.pictureshow.core.ClientResult.Failure(
            app.pictureshow.core.ClientError(app.pictureshow.core.ErrorKind.NETWORK, "Offline")
        )
        assertEquals(2_400_000L, start())
        assertEquals(true, resumesOnPress(catalog.newest(kept)))
        // A heart says nothing about the place; the watched mark does.
        val replaced = mutableListOf<String>()
        catalog.onPlaceReplaced = { replaced += it }
        catalog.changed(kept, placeStands = true)
        assertEquals(2_400_000L, start())
        assertEquals(emptyList(), replaced)
        catalog.changed(kept)
        assertEquals(listOf("e4"), replaced)
        assertEquals(kept, catalog.newest(kept))
    }

    /**
     * PLAY-62 (leg 205's reproduction): the page read E4 as not started; another device then watched 10 minutes of it.
     * OK on the card must start at the server's 10:00, not the page's 0:00, and fall back to the page's copy only
     * when that read fails.
     */
    @Test fun okOnASeasonEpisodeCardStartsWhereAnotherDeviceLeftIt() {
        val routes = mutableListOf<String>()
        compose.setContent {
            PictureshowTheme {
                CatalogDetail(
                    CatalogDetailState(
                        account,
                        season2,
                        loading = false,
                        selectedSeasonId = "s2",
                        episodes = episodes,
                        readSucceeded = true
                    ),
                    {},
                    {},
                    {},
                    {},
                    {},
                    onPlay = { item, resume -> routes += playerRoute(item, resume) }
                )
            }
        }
        compose.onNodeWithTag("detail:episodes:e4").performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { assertEquals(1, routes.size) }
        val route = android.net.Uri.parse(routes.single())
        val item = kotlinx.serialization.json.Json.decodeFromString<MediaItem>(route.getQueryParameter("item")!!)
        val start = route.getQueryParameter("start")!!.toLong()
        val origin = playbackStartOrigin(route.getQueryParameter("savedResume").toBoolean())
        val service = CatalogModelsTest.FakeCatalog()
        val catalog = CatalogSession(
            service,
            AccountStore(object : TextPersistence {
                override suspend fun read(): String? = null
                override suspend fun write(value: String) = Unit
            })
        )
        service.detail = app.pictureshow.core.ClientResult.Success(
            episode("e4", 4, ItemUserData(playbackPositionTicks = 6_000_004_567L))
        )
        var onServer = 0L
        val moved = kotlinx.coroutines.runBlocking {
            freshStartPositionMs(account, catalog, item, start, origin, localCopy = false) { onServer = it.playbackPositionTicks }
        }
        assertEquals(600_000L, moved, "the server's position at press time, not the page's")
        assertEquals(6_000_004_567L, onServer, "to the tick, or it reads as another device's place later")
        service.detail = app.pictureshow.core.ClientResult.Failure(
            app.pictureshow.core.ClientError(app.pictureshow.core.ErrorKind.NETWORK, "Offline")
        )
        val offline = kotlinx.coroutines.runBlocking { freshStartPositionMs(account, catalog, item, start, origin, localCopy = false) }
        assertEquals(0L, offline, "a failed read falls back to the page's copy")
        val startedCard = kotlinx.coroutines.runBlocking {
            freshStartPositionMs(account, catalog, item, 300_000L, PlaybackStartOrigin.SavedResume, localCopy = false)
        }
        assertEquals(300_000L, startedCard, "a failed read falls back to a started card's own position")
    }
}
