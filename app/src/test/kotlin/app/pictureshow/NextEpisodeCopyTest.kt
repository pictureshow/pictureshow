/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.tv.material3.MaterialTheme
import app.pictureshow.core.Account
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class NextEpisodeCopyTest {
    // The still-watching count (PLAY-30) is process-wide; each test starts as a viewer who just pressed something.
    @org.junit.Before
    fun freshViewer() = ViewerInput.input()

    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>(effectContext = kotlinx.coroutines.test.StandardTestDispatcher())
    private val account = Account(Server("server", "Fixture", "https://example.test", "12"), User("viewer", "Viewer"), "fake")
    private val next = MediaItem("next", "Next story")

    @Test fun secondsRemainUnambiguousWhileRunningAndWhileHeld() {
        var paused by mutableStateOf(false)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                NextEpisodeControl(account, next, true, false, paused, {}, {}, countdownSeconds = 10, viewerPaused = paused)
            }
        }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Next episode").assertIsDisplayed()
        compose.onNodeWithTag("next:countdown-ring").assertContentDescriptionEquals("10s")
        compose.mainClock.advanceTimeBy(1_100)
        compose.onNodeWithTag("next:countdown-ring").assertContentDescriptionEquals("9s")
        compose.runOnIdle { paused = true }
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(6_000)
        compose.onNodeWithText("Next episode · Paused").assertIsDisplayed()
        compose.onNodeWithTag("next:countdown-ring").assertContentDescriptionEquals("Paused")
    }

    @Test fun timeUntilTheEndAlsoNamesItsUnit() {
        compose.setContent {
            MaterialTheme { NextEpisodeControl(account, next, true, false, false, {}, {}, remainingMs = 9_200) }
        }
        compose.onNodeWithText("Next episode").assertIsDisplayed()
        compose.onNodeWithTag("next:countdown-ring").assertContentDescriptionEquals("10s")
        compose.onNodeWithText("10 s left", substring = true).assertDoesNotExist()
    }

    @Test fun pausedPlaybackShowsPausedCountdownAndNeverAutoAdvancesWhilePaused() {
        var plays = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                NextEpisodeControl(
                    account = account,
                    next = next,
                    eligible = true,
                    ended = false,
                    paused = true,
                    onFocusRemoved = {},
                    onPlay = { plays++ },
                    remainingMs = 1_000,
                    viewerPaused = true
                )
            }
        }
        compose.mainClock.advanceTimeBy(15_000)
        compose.onNodeWithText("Next episode · Paused").assertIsDisplayed()
        compose.onNodeWithTag("next:countdown-ring").assertContentDescriptionEquals("Paused")
        compose.runOnIdle { assertEquals(0, plays) }
    }

    @Test fun nextUpCardShowsSynopsisRuntimeEndsAtLargeThumbnailAndShortCancelLabel() {
        val rich = MediaItem(
            id = "ep2",
            name = "The Deep",
            type = "Episode",
            overview = "A descent into the midnight zone reveals bioluminescent life.",
            parentIndexNumber = 1,
            indexNumber = 2,
            runTimeTicks = 30L * 60L * 10_000_000L
        )
        compose.setContent {
            MaterialTheme {
                NextEpisodeControl(account, rich, true, false, false, {}, {}, countdownSeconds = 15)
            }
        }
        compose.onNodeWithTag("next:thumb").assertIsDisplayed()
        compose.onNodeWithTag("next:synopsis").assertIsDisplayed()
        compose.onNodeWithTag("next:meta").assertIsDisplayed()
        compose.onNodeWithText("30m · Ends at ", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Cancel", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Cancel next episode", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun talkBackHeadingHasTheEpisodeAndNoCountdownWhileAutoplayStaysOff() {
        var plays = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme { NextEpisodeControl(account, next, true, true, true, {}, { plays++ }, autoPlay = false) }
        }
        compose.mainClock.advanceTimeBy(20_000)
        compose.onNodeWithContentDescription("Next episode, Next story").assertExists()
        compose.onNodeWithText("Next episode", useUnmergedTree = true).assertDoesNotExist() // heading owns one spoken label
        compose.onNodeWithTag("next:countdown-ring").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, plays) }
    }

    @Test fun keepScenesCardShowsCountdownRingAndSecondsWheneverItWillAutoAdvanceAtEnd() {
        var plays = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                NextEpisodeControl(
                    account = account,
                    next = next,
                    eligible = true,
                    ended = false,
                    paused = false,
                    onFocusRemoved = {},
                    onPlay = { plays++ },
                    remainingMs = 9_200,
                    autoPlay = false,
                    showCountdown = true,
                    countdownWindowMs = 15_000
                )
            }
        }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Next episode").assertIsDisplayed()
        compose.onNodeWithTag("next:countdown-ring").assertIsDisplayed().assertContentDescriptionEquals("10s")
        compose.onNodeWithTag("next:play").assertIsFocused()
        compose.mainClock.advanceTimeBy(20_000)
        compose.runOnIdle { assertEquals(0, plays) }
    }
}
