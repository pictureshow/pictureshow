/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import org.robolectric.annotation.LooperMode

/** CAT-06b on a phone: a Season page's buttons act on the episode its Play names, never on the whole season. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w400dp-h1600dp-port-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class TouchSeasonPageTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake")

    @Test fun markAndFavoriteWriteTheEpisode() {
        val marked = mutableListOf<Pair<String, Boolean>>()
        val downloads = mutableListOf<String>()
        val season = mutableListOf<String>()
        fun episode(id: String, index: Int, played: Boolean = false) =
            MediaItem(id, "Episode $index", "Episode", seriesId = "show", parentIndexNumber = 1, indexNumber = index)
                .copy(userData = ItemUserData(played = played))
        val state = CatalogDetailState(
            account,
            MediaItem("s1", "Season 1", "Season", seriesId = "show", childCount = 2, isFolder = true),
            loading = false,
            selectedSeasonId = "s1",
            episodes = listOf(episode("e1", 1, played = true), episode("e2", 2)),
            readSucceeded = true
        )
        compose.setContent {
            TouchTheme {
                TouchCatalogDetail(
                    state,
                    onOpen = {},
                    onSeason = {},
                    onPlayed = { season += "played" },
                    onFavorite = { season += "favorite" },
                    onRetry = {},
                    onPlay = { _, _ -> },
                    onBack = {},
                    onDownload = { item, _, _ -> downloads += item.id },
                    onEpisodeMark = { item, watched -> marked += item.id to watched }
                )
            }
        }
        compose.onNodeWithText("Mark watched").assertExists()
        compose.onNodeWithTag("touch:detail:played").performClick()
        compose.onNodeWithTag("touch:detail:favorite").performClick()
        compose.onNodeWithTag("touch:detail:download").performClick()
        compose.runOnIdle {
            assertEquals(listOf("e2" to true, "e2" to false), marked)
            assertEquals(listOf("e2"), downloads)
            assertEquals(emptyList(), season)
        }
    }
}
