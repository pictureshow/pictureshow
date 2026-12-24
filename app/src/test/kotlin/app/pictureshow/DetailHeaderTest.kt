package app.pictureshow

import android.app.Application
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.pictureshow.core.Account
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.User
import app.pictureshow.core.detailPlayLabel
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class DetailHeaderTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val account = Account(Server("s", "Screen room", "https://media.example.test", "12.0.0"), User("u", "Jamie"), "fake")
    private val episode = MediaItem("next", "Next episode", "Episode", userData = ItemUserData(playbackPositionTicks = 900_000_000))
    private val season = MediaItem("season", "Season 1", "Season", seriesId = "series")
    private val series = MediaItem("series", "An Invented Series", "Series", productionYear = 2026, overview = "A short description.")

    private fun show(
        state: CatalogDetailState,
        play: (MediaItem, Boolean) -> Unit = { _, _ ->
        },
        played: () -> Unit = {},
        favorite: () -> Unit = {}
    ) {
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        compose.setContent { PictureshowTheme { CatalogDetail(state, {}, {}, played, favorite, {}, play) } }
    }

    private fun key(key: Key) = compose.onRoot().performKeyInput { pressKey(key) }

    private fun assertHeader(title: String) {
        compose.onNodeWithTag("detail:play").assertIsFocused().assertIsDisplayed()
        val hero = compose.onNodeWithTag("detail:hero").getUnclippedBoundsInRoot()
        assertTrue(hero.top.value >= 0 && hero.bottom.value <= 540, "Hero is offscreen: $hero")
        val bounds = compose.onNode(
            hasText(title) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        ).getUnclippedBoundsInRoot()
        assertTrue(bounds.top.value >= 0 && bounds.bottom.value <= 540, "Title is offscreen: $bounds")
    }

    @Test
    fun mediaPlayResumesEvenWhenFavoriteHasFocusAndDoesNotRepeatOnKeyUp() {
        val plays = mutableListOf<Pair<MediaItem, Boolean>>()
        show(CatalogDetailState(account, episode, loading = false), { item, resume -> plays += item to resume })
        key(Key.DirectionRight)
        key(Key.MediaPlay)
        assertEquals(listOf(episode to true), plays)
    }

    @Test
    fun mediaPlayPauseOnAnUnstartedTitleIsAResumeStylePress() {
        val movie = MediaItem("movie", "Invented feature", "Movie")
        val plays = mutableListOf<Pair<MediaItem, Boolean>>()
        show(CatalogDetailState(account, movie, loading = false), { item, resume -> plays += item to resume })
        key(Key.MediaPlayPause)
        // PLAY-62: an unwatched item's press is resume-style; the player reads its start from the server.
        assertEquals(listOf(movie to true), plays)
    }

    @Test
    fun seriesMediaPlayUsesTheSameNextUpAsItsPrimaryButton() {
        val plays = mutableListOf<Pair<MediaItem, Boolean>>()
        show(
            CatalogDetailState(account, series, loading = false, nextUp = listOf(episode)),
            { item, resume -> plays += item to resume }
        )
        key(Key.MediaPlayPause)
        assertEquals(listOf(episode to true), plays)
    }

    @Test
    fun seasonMediaPlaySkipsWatchedEpisodesLikeItsPrimaryButton() {
        val watched = episode.copy(id = "watched", userData = ItemUserData(played = true))
        val plays = mutableListOf<Pair<MediaItem, Boolean>>()
        show(
            CatalogDetailState(account, season, loading = false, episodes = listOf(watched, episode)),
            { item, resume -> plays += item to resume }
        )
        key(Key.MediaPlay)
        assertEquals(listOf(episode to true), plays)
    }

    @Test
    fun mediaPlayDoesNothingWhileDetailIsLoadingOrHasNoPlayableEpisode() {
        var state by mutableStateOf(CatalogDetailState(account, episode, loading = true))
        var plays = 0
        compose.setContent { PictureshowTheme { CatalogDetail(state, {}, {}, {}, {}, {}, { _, _ -> plays++ }) } }
        compose.waitForIdle()
        key(Key.MediaPlayPause)
        compose.runOnIdle { state = CatalogDetailState(account, series, loading = false) }
        key(Key.MediaPlay)
        assertEquals(0, plays)
    }

    @Test
    fun videoDetailsOfferPrimaryPlaybackToMediaKeysAndOk() {
        val video = MediaItem("video", "Invented video", "Video")
        val plays = mutableListOf<Pair<MediaItem, Boolean>>()
        show(CatalogDetailState(account, video, loading = false), { item, resume -> plays += item to resume })
        key(Key.MediaPlay)
        key(Key.DirectionCenter)
        // PLAY-62: an unwatched item's press is resume-style; the player reads its start from the server.
        assertEquals(listOf(video to true, video to true), plays)
    }

    @OptIn(coil3.annotation.DelicateCoilApi::class)
    @Test
    fun detailHeroRetainsUpperImageWhenCroppingWideBackdrop() {
        val image = Bitmap.createBitmap(1600, 900, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(1600 * 900) { if (it / 1600 < 450) Color.RED else Color.BLUE }
        image.setPixels(pixels, 0, 1600, 0, 0, 1600, 900)
        val loader = ImageLoader.Builder(compose.activity).components {
            add(Interceptor { chain -> SuccessResult(image.asImage(), chain.request) })
        }.build()
        SingletonImageLoader.setUnsafe(loader)
        try {
            show(CatalogDetailState(account, MediaItem("movie", "A Film", "Movie", backdropImageTags = listOf("fake")), loading = false))
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            val bitmap = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
            compose.runOnIdle { compose.activity.window.decorView.draw(Canvas(bitmap)) }
            try {
                // CAT-05: the backdrop fills the page behind the header and keeps the image's upper half at the top of the
                // screen. The page's shade lies over it, so it is red but no longer pure.
                listOf(60, 300).map { bitmap.getPixel(1800, it) }.forEach {
                    val red = Color.red(it)
                    assertTrue(red > 80 && red > Color.blue(it) * 2, "the image's upper half: ${Integer.toHexString(it)}")
                }
            } finally {
                bitmap.recycle()
            }
        } finally {
            SingletonImageLoader.reset()
            loader.shutdown()
            image.recycle()
        }
    }

    /** review-f1 #12: a dated episode keeps its show line (and its spoken name) when the series logo arrives. */
    @OptIn(coil3.annotation.DelicateCoilApi::class)
    @Test
    fun aDatedEpisodeKeepsItsShowLineWhenTheLogoLoads() {
        val image = Bitmap.createBitmap(400, 100, Bitmap.Config.ARGB_8888)
        val loader = ImageLoader.Builder(compose.activity).components {
            add(Interceptor { chain -> SuccessResult(image.asImage(), chain.request) })
        }.build()
        SingletonImageLoader.setUnsafe(loader)
        try {
            val upload = MediaItem(
                "upload",
                "An Invented Upload",
                "Episode",
                seriesId = "channel",
                seriesName = "An Invented Channel",
                parentLogoItemId = "channel",
                parentLogoImageTag = "logo"
            )
            show(CatalogDetailState(account, upload, loading = false))
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            val line = compose.onNodeWithTag("detail:episode-show", useUnmergedTree = true).fetchSemanticsNode()
            assertEquals(listOf("An Invented Channel"), line.config[SemanticsProperties.ContentDescription])
        } finally {
            SingletonImageLoader.reset()
            loader.shutdown()
            image.recycle()
        }
    }

    @Test
    fun seriesOpensAtHeaderPlaysNextUpAtResumeAndUpReturnsFromEveryRow() {
        var playedItem: MediaItem? = null
        var resume = false
        show(
            CatalogDetailState(
                account,
                series,
                loading = false,
                nextUp = listOf(episode),
                seasons = listOf(season),
                selectedSeasonId = season.id,
                episodes = listOf(episode)
            ),
            {
                    item,
                    value
                ->
                playedItem =
                    item
                resume = value
            }
        )
        assertHeader(series.name)
        // A series names the episode it resumes (T-13), not just the position.
        compose.onNodeWithText(detailPlayLabel(series, episode)).assertIsDisplayed()
        key(Key.DirectionCenter)
        compose.runOnIdle {
            assertEquals(episode.id, playedItem?.id)
            assertTrue(resume)
        }
        // CAT-06a: Seasons sit right under the actions, then the season's episodes. Play already names the one that is next up.
        key(Key.DirectionDown)
        compose.onNodeWithTag("detail:seasons:season").assertIsFocused()
        key(Key.DirectionUp)
        assertHeader(series.name)
        key(Key.DirectionDown)
        key(Key.DirectionDown)
        compose.onNodeWithTag("detail:episodes:next").assertIsFocused()
        key(Key.DirectionUp)
        key(Key.DirectionUp)
        assertHeader(series.name)
        compose.onNodeWithTag("detail:next:next").assertDoesNotExist()
    }

    @Test
    fun seasonPlaysFirstUnplayedInsteadOfWatchedFirstEpisodeAndExposesParentActions() {
        val watched = episode.copy(id = "watched", userData = ItemUserData(played = true))
        var target: MediaItem? = null
        var resume = false
        var marks = 0
        var favorites = 0
        show(CatalogDetailState(account, season, loading = false, episodes = listOf(watched, episode)), { item, value ->
            target = item
            resume =
                value
        }, { marks++ }, { favorites++ })
        assertHeader(season.name)
        key(Key.DirectionCenter)
        compose.runOnIdle {
            assertEquals(episode.id, target?.id)
            assertTrue(resume)
        }
        key(Key.DirectionRight) // Play from start
        key(Key.DirectionRight) // Mark watched
        key(Key.DirectionCenter)
        key(Key.DirectionRight)
        key(Key.DirectionCenter)
        compose.runOnIdle {
            assertEquals(1, marks)
            assertEquals(1, favorites)
        }
        // Down enters the strip at the episode Play starts (CAT-06b).
        key(Key.DirectionDown)
        compose.onNodeWithTag("detail:episodes:${episode.id}").assertIsFocused()
        key(Key.DirectionUp)
        assertHeader(season.name)
    }

    @Test
    fun episodeBackRestoresExactCardAfterReloadTemporarilyRemovesEpisodeShelf() {
        val episodes = (1..3).map { episode.copy(id = "episode-$it", name = "Episode $it") }
        var state by mutableStateOf(
            CatalogDetailState(
                account,
                series,
                loading = false,
                nextUp = listOf(episode),
                seasons = listOf(season),
                selectedSeasonId = season.id,
                episodes = episodes
            )
        )
        var visits = 0
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        compose.setContent {
            PictureshowTheme {
                val nav = rememberNavController()
                NavHost(nav, startDestination = "series") {
                    composable("series") {
                        LaunchedEffect(Unit) {
                            if (visits++ > 0) {
                                state = state.copy(loading = true, episodes = emptyList())
                                delay(300)
                                state = state.copy(loading = false, episodes = episodes)
                            }
                        }
                        CatalogDetail(state, { nav.navigate("episode") }, {}, {}, {}, {})
                    }
                    composable("episode") {
                        CatalogDetail(CatalogDetailState(account, episodes[1], loading = false), {}, {}, {}, {}, {})
                    }
                }
            }
        }
        // Seasons, then the season's episodes (CAT-06a).
        repeat(2) { key(Key.DirectionDown) }
        key(Key.DirectionRight)
        compose.onNodeWithTag("detail:episodes:episode-2").assertIsFocused()
        // OK on a series episode plays it (CAT-06b); Info opens its page.
        key(Key.Info)
        compose.onNodeWithTag("detail:play").assertIsFocused()
        compose.runOnIdle {
            compose.activity.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_BACK))
            compose.activity.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_BACK))
        }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onNodeWithTag("detail:episodes:episode-2").assertIsFocused().assertIsDisplayed()
    }

    @Test
    fun reloadRestoresFocusedEpisodeAfterTemporarilyRemovingItsShelf() {
        val episodes = (1..3).map { episode.copy(id = "episode-$it", name = "Episode $it") }
        var state by mutableStateOf(
            CatalogDetailState(
                account,
                series,
                loading = false,
                nextUp = listOf(episode),
                seasons = listOf(season),
                selectedSeasonId = season.id,
                episodes = episodes
            )
        )
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        compose.setContent { PictureshowTheme { CatalogDetail(state, {}, {}, {}, {}, {}) } }
        // Seasons, then the season's episodes (CAT-06a).
        repeat(2) { key(Key.DirectionDown) }
        key(Key.DirectionRight)
        compose.onNodeWithTag("detail:episodes:episode-2").assertIsFocused()
        compose.runOnIdle { state = state.copy(loading = true, episodes = emptyList()) }
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        compose.runOnIdle { state = state.copy(loading = false, episodes = episodes) }
        compose.waitForIdle()
        compose.onNodeWithTag("detail:episodes:episode-2").assertIsFocused().assertIsDisplayed()
    }

    @Test
    fun seasonChosenInTheRowKeepsTheCardInTheReadersTreeWhileEpisodesLoad() {
        val second = season.copy(id = "season-2", name = "Season 2")
        val episodes = (1..3).map { episode.copy(id = "episode-$it", name = "Episode $it") }
        var state by mutableStateOf(
            CatalogDetailState(
                account,
                series,
                loading = false,
                nextUp = emptyList(),
                seasons = listOf(season, second),
                selectedSeasonId = season.id,
                episodes = episodes
            )
        )
        val chosen = mutableListOf<String>()
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        compose.setContent {
            PictureshowTheme {
                CatalogDetail(state, {}, { picked ->
                    chosen += picked.id
                    state = state.copy(selectedSeasonId = picked.id, loading = true, episodes = emptyList())
                }, {}, {}, {})
            }
        }
        // No Next up, so the first Down from Play lands on the first season.
        key(Key.DirectionDown)
        compose.onNodeWithTag("detail:seasons:season").assertIsFocused()
        key(Key.DirectionRight)
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(listOf("season-2"), chosen) }
        // While the episodes read, the season card is still there for TalkBack, with input focus on it.
        compose.onNodeWithTag("detail:seasons:season-2").assertIsFocused()
        compose.runOnIdle { state = state.copy(loading = false, episodes = episodes) }
        compose.waitForIdle()
        compose.onNodeWithTag("detail:seasons:season-2").assertIsFocused().assertIsDisplayed()
    }

    @Test
    fun pageRefreshWithASeasonFocusedRestoresItAfterItsShelfIsReplaced() {
        var state by mutableStateOf(
            CatalogDetailState(
                account,
                series,
                loading = false,
                seasons = listOf(season),
                selectedSeasonId = season.id,
                episodes = listOf(episode)
            )
        )
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        compose.setContent { PictureshowTheme { CatalogDetail(state, {}, {}, {}, {}, {}) } }
        key(Key.DirectionDown)
        compose.onNodeWithTag("detail:seasons:season").assertIsFocused()
        // A full refresh can remove and republish Seasons, unlike an episode-only season read.
        compose.runOnIdle { state = state.copy(loading = true, seasons = emptyList(), episodes = emptyList()) }
        compose.mainClock.advanceTimeBy(300)
        compose.runOnIdle { state = state.copy(loading = false, seasons = listOf(season), episodes = listOf(episode)) }
        compose.waitForIdle()
        compose.onNodeWithTag("detail:seasons:season").assertIsFocused().assertIsDisplayed()
    }

    @Test
    fun pageRefreshKeepingTheSeasonCardKeepsItRevealedAndFocused() {
        var state by mutableStateOf(
            CatalogDetailState(
                account,
                series,
                loading = false,
                seasons = listOf(season),
                selectedSeasonId = season.id,
                episodes = listOf(episode)
            )
        )
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        compose.setContent { PictureshowTheme { CatalogDetail(state, {}, {}, {}, {}, {}) } }
        key(Key.DirectionDown)
        compose.runOnIdle { state = state.copy(loading = true, episodes = emptyList()) }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("detail:seasons:season").assertIsFocused()
        compose.runOnIdle { state = state.copy(loading = false, episodes = listOf(episode)) }
        compose.waitForIdle()
        compose.onNodeWithTag("detail:seasons:season").assertIsFocused().assertIsDisplayed()
    }

    @Test
    fun anotherItemLoadingWhileSeasonsHeldFocusRestoresItsOwnPrimaryAction() {
        var state by mutableStateOf(
            CatalogDetailState(
                account,
                series,
                loading = false,
                seasons = listOf(season),
                selectedSeasonId = season.id,
                episodes = listOf(episode)
            )
        )
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        compose.setContent { PictureshowTheme { CatalogDetail(state, {}, {}, {}, {}, {}) } }
        key(Key.DirectionDown)
        compose.onNodeWithTag("detail:seasons:season").assertIsFocused()
        val movie = MediaItem("other", "Another title", "Movie")
        compose.runOnIdle { state = CatalogDetailState(account, movie, loading = true) }
        compose.mainClock.advanceTimeBy(300)
        compose.runOnIdle { state = state.copy(loading = false) }
        compose.waitForIdle()
        assertHeader(movie.name)
    }

    @Test
    fun allWatchedSeasonOffersRewatchFromFirstEpisode() {
        var target: String? = null
        var resumed = true
        val watched = episode.copy(userData = ItemUserData(played = true))
        show(CatalogDetailState(account, season, loading = false, episodes = listOf(watched)), { item, resume ->
            target = item.id
            resumed =
                resume
        })
        assertHeader(season.name)
        key(Key.DirectionCenter)
        compose.runOnIdle {
            assertEquals(watched.id, target)
            assertEquals(false, resumed)
        }
    }

    @Test
    fun aRewatchStoppedPartWayResumes() {
        // PLAY-62: Jellyfin keeps Played true while a rewatch stops part-way, so Resume must stay a resume.
        var target: String? = null
        var resumed = false
        val rewatching = episode.copy(userData = ItemUserData(played = true, playbackPositionTicks = 6_000_000_000L))
        show(CatalogDetailState(account, season, loading = false, episodes = listOf(rewatching)), { item, resume ->
            target = item.id
            resumed = resume
        })
        assertHeader(season.name)
        key(Key.DirectionCenter)
        compose.runOnIdle {
            assertEquals(rewatching.id, target)
            assertEquals(true, resumed)
        }
    }

    @Test
    fun emptySeriesKeepsHeaderActionsReachableWithoutStartingPlayback() {
        var plays = 0
        show(CatalogDetailState(account, series, loading = false, readSucceeded = true), { _, _ -> plays++ })
        compose.onNodeWithTag("detail:played").assertIsFocused().assertIsDisplayed()
        compose.onNodeWithText("No episodes are available.").assertExists()
        compose.runOnIdle { assertEquals(0, plays) }
    }
}
