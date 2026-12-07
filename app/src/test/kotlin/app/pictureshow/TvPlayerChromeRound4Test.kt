/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import app.pictureshow.core.MediaItem
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** Round 4 TV chrome (PLAY-03, PLAY-11): quiet title, focus-only captions, sheet rows, delay wording. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class TvPlayerChromeRound4Test {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun titleIsASeriesOverItsEpisodeOrAFilmOverItsYear() {
        val episode = MediaItem(
            "e",
            "The Long Night",
            "Episode",
            seriesName = "A Show",
            parentIndexNumber = 2,
            indexNumber = 5
        )
        assertEquals("A Show" to "S2 E5 · The Long Night", playerTitleLines(episode))
        assertEquals("2046" to "2004", playerTitleLines(MediaItem("m", "2046", "Movie", productionYear = 2004)))
        assertEquals(
            "The Book of Life" to "2014 · PG",
            playerTitleLines(MediaItem("m2", "The Book of Life", "Movie", productionYear = 2014, officialRating = "PG"))
        )
        assertEquals("Clip" to null, playerTitleLines(MediaItem("c", "Clip", "Video")))
    }

    @Test fun sheetRowsSplitANameFromItsDetails() {
        assertEquals("English" to "AC-3 5.1 · Default", sheetRowLines("English · AC-3 5.1 · Default"))
        assertEquals("Off" to null, sheetRowLines("Off"))
    }

    @Test fun subtitleDelayRowShowsTheSharedTimingWordingWithoutItsPrefix() {
        assertEquals("In sync", subtitleDelayValue(0))
        assertEquals("+300 ms (later)", subtitleDelayValue(300))
        assertEquals("−1,500 ms (earlier)", subtitleDelayValue(-1_500))
    }

    @Test fun aCaptionShowsOnlyWhileItsButtonIsFocusedButTheNameIsAlwaysInSemantics() {
        compose.setContent {
            androidx.tv.material3.MaterialTheme {
                androidx.compose.foundation.layout.Row {
                    TvChromeButton(playerActionIcon("audio"), "Audio", {}, Modifier.testTag("audio"))
                    TvChromeButton(playerActionIcon("back10"), "Back 10 seconds", {}, Modifier.testTag("back"), caption = false)
                }
            }
        }
        compose.onNodeWithText("Audio").assertExists()
        compose.onNodeWithText("Back 10 seconds").assertExists()
        assertEquals(0, compose.onAllNodesWithTag("player:caption", useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNodeWithTag("audio").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithTag("audio").assertIsFocused()
        assertEquals(1, compose.onAllNodesWithTag("player:caption", useUnmergedTree = true).fetchSemanticsNodes().size)
        // A universal transport icon never draws its name, focused or not.
        compose.onNodeWithTag("back").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithTag("back").assertIsFocused()
        assertEquals(0, compose.onAllNodesWithTag("player:caption", useUnmergedTree = true).fetchSemanticsNodes().size)
    }
}
