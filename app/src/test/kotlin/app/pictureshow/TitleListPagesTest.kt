/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import app.pictureshow.core.Account
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.Server
import app.pictureshow.core.User
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/** The season, playlist and collection pages with a remote: what each press does, and to which title. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TitleListPagesTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake")
    private fun film(id: String) = MediaItem(id, "Film $id", "Movie", runTimeTicks = 36_000_000_000)
    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    @Test fun aPlaylistLandsOnPlayAndOkOnARowPlaysFromThere() {
        val played = mutableListOf<Int>()
        val opened = mutableListOf<String>()
        val state = TitleListState(
            account,
            MediaItem("list", "Scary ones", "Playlist", isFolder = true),
            listOf(film("a"), film("b"), film("c")),
            3,
            loading = false
        )
        compose.setContent {
            PictureshowTheme { TvPlaylistPage(state, { played += it }, {}, { _, _ -> }, {}, { opened += it.id }, {}) }
        }
        compose.onNodeWithText("3 movies · 3h").assertExists()
        compose.onNodeWithTag("playlist:play").assertIsFocused()
        press(Key.DirectionCenter)
        press(Key.DirectionRight)
        compose.onNodeWithTag("playlist:row:0").assertIsFocused()
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        press(Key.DirectionRight)
        compose.onNodeWithTag("playlist:open").assertIsFocused()
        press(Key.DirectionCenter)
        press(Key.DirectionLeft)
        press(Key.DirectionLeft)
        compose.onNodeWithTag("playlist:play").assertIsFocused()
        compose.runOnIdle {
            assertEquals(listOf(0, 1), played)
            assertEquals(listOf("b"), opened)
        }
    }

    /** Seen 2026-12-23: Back from the third row's title put the remote on the first row. */
    @Test fun backFromAPlaylistRowOrACollectionCardReturnsToIt() {
        val films = listOf(film("a"), film("b"), film("c"))
        var list by mutableStateOf(true)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            PictureshowTheme {
                if (list) {
                    val state = TitleListState(account, MediaItem("list", "Films", "Playlist"), films, 3, loading = false)
                    TvPlaylistPage(state, {}, {}, { _, _ -> }, {}, {}, {})
                } else {
                    val state = TitleListState(account, MediaItem("set", "Set", "BoxSet"), films, 3, loading = false)
                    TvCollectionPage(state, {}, {}, {}, {}, {}, {})
                }
            }
        }
        press(Key.DirectionRight)
        repeat(2) { press(Key.DirectionDown) }
        compose.onNodeWithTag("playlist:row:2").assertIsFocused()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("playlist:row:2").assertIsFocused()

        compose.runOnIdle { list = false }
        compose.onNodeWithTag("collection:play").assertIsFocused()
        press(Key.DirectionDown)
        press(Key.DirectionRight)
        compose.onNodeWithTag("collection:b").assertIsFocused()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("collection:b").assertIsFocused()
    }

    /** An empty page has nothing to play, so its focus is on the button that is left. */
    @Test fun backFromATitleReachedInThePlayerLandsOnItsRow() {
        val films = (0..40).map { film("$it") }
        var on by mutableStateOf<String?>("30")
        val state = TitleListState(account, MediaItem("list", "Films", "Playlist"), films, films.size, loading = false)
        compose.setContent {
            PictureshowTheme {
                CompositionLocalProvider(LocalLeftOn provides on) {
                    key(on) { TvPlaylistPage(state, {}, {}, { _, _ -> }, {}, {}, {}) }
                }
            }
        }
        compose.onNodeWithTag("playlist:row:30").assertIsFocused()
        compose.runOnIdle { on = null }
        compose.onNodeWithTag("playlist:play").assertIsFocused()
    }

    @Test fun anEmptyPageOffersNoPlay() {
        var state by mutableStateOf(TitleListState(account, MediaItem("set", "Set", "BoxSet")))
        compose.setContent { PictureshowTheme { TvCollectionPage(state, {}, {}, {}, {}, {}, {}) } }
        compose.onNodeWithTag("collection:play").assertIsFocused()
        compose.runOnIdle { state = state.copy(loading = false) }
        compose.waitForIdle()
        compose.onNodeWithTag("collection:play").assertDoesNotExist()
        compose.onNodeWithTag("collection:favorite").assertIsFocused()
    }

    @Test fun aCollectionLandsOnPlayWithItsKindsInRowsAndALongOneOpensWhole() {
        val kinds = mutableListOf<String>()
        val titles = listOf(film("a"), film("b")) + (1..25).map { MediaItem("e$it", "Episode $it", "Episode", seriesName = "Show") }
        val state = TitleListState(account, MediaItem("set", "Halloween", "BoxSet", isFolder = true), titles, titles.size, loading = false)
        compose.setContent {
            PictureshowTheme { TvCollectionPage(state, {}, {}, {}, {}, { kinds += it }, {}) }
        }
        compose.onNodeWithTag("collection:play").assertIsFocused()
        press(Key.DirectionDown)
        compose.onNodeWithTag("collection:a").assertIsFocused()
        press(Key.DirectionDown)
        compose.onNodeWithTag("collection:e1").assertIsFocused()
        repeat(20) { press(Key.DirectionRight) }
        compose.onNodeWithTag("collection:all:episodes").assertIsFocused()
        press(Key.DirectionCenter)
        compose.runOnIdle { assertEquals(listOf("episodes"), kinds) }
    }

    @Test fun aSeasonPagesButtonsMarkAndDownloadTheEpisodeItNames() {
        val marked = mutableListOf<Pair<String, Boolean>>()
        val season = mutableListOf<String>()
        val downloads = mutableListOf<String>()
        fun episode(id: String, index: Int, played: Boolean = false) =
            MediaItem(id, id, "Episode", seriesId = "show", parentIndexNumber = 1, indexNumber = index)
                .copy(userData = ItemUserData(played = played))
        compose.setContent {
            PictureshowTheme {
                CatalogDetail(
                    CatalogDetailState(
                        account,
                        MediaItem("s1", "Season 1", "Season", seriesId = "show", childCount = 3, isFolder = true),
                        loading = false,
                        selectedSeasonId = "s1",
                        episodes = listOf(episode("e1", 1, played = true), episode("e2", 2), episode("e3", 3)),
                        readSucceeded = true
                    ),
                    {},
                    {},
                    { season += "played" },
                    { season += "favorite" },
                    {},
                    onDownload = { item, _, _ -> downloads += item.id },
                    onEpisodeMark = { item, watched -> marked += item.id to watched }
                )
            }
        }
        compose.onNodeWithText("Mark watched").assertExists()
        compose.onNodeWithTag("detail:played").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("detail:favorite").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("detail:download").performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle {
            assertEquals(listOf("e2" to true, "e2" to false), marked)
            assertEquals(listOf("e2"), downloads)
            assertEquals(emptyList(), season)
        }
    }

    @Test fun onlyATextThatIsCutTakesTheRemoteAndOkOpensAllOfIt() {
        val long = (1..80).joinToString(" ") { "sentence $it" }
        compose.setContent {
            PictureshowTheme {
                Column {
                    TvLongText("Short.", "One", 3, Modifier.testTag("short"))
                    TvLongText(long, "Two", 3, Modifier.testTag("long"))
                }
            }
        }
        compose.onNodeWithTag("short").assertIsNotEnabled()
        compose.onNodeWithTag("long").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("long-text:sheet").assertExists()
    }
}
