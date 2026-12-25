/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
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
import org.robolectric.annotation.LooperMode

/** HOME-31: the fresh Home takes the kept one's place under a remote that may already be in use. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class KeptHomeFocusTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val account = Account(Server("s", "Screen room", "https://media.example.test", "12.0.0"), User("u", "Sam"), "fake-token")
    private fun films(vararg ids: String) = ids.map { MediaItem(it, "Film $it", "Movie") }
    private val watching = HomeRow("watching", "Continue watching", films("w1", "w2", "w3"), wide = true)
    private val latest = HomeRow("latest:m", "Latest in Movies", films("m1", "m2", "m3", "m4", "m5", "m6", "m7", "m8"))
    private val shows = HomeRow("latest:t", "Latest in Shows", films("t1", "t2", "t3"))
    private fun kept(vararg rows: HomeRow) = CatalogHomeState(rows = rows.toList(), loading = false, kept = true)
    private fun fresh(vararg rows: HomeRow) = CatalogHomeState(rows = rows.toList(), loading = false, preferencesReady = true)
    private var state by mutableStateOf(kept(watching, latest, shows))

    private fun home(watch: (() -> Unit)? = null) = compose.setContent {
        MaterialTheme(colorScheme = darkColorScheme()) {
            CatalogHome(state, account, {}, {}, {}, {}, onWatchDownloads = watch.takeIf { state.unreachable })
        }
    }

    private fun key(key: Key) = compose.onRoot().performKeyInput { pressKey(key) }

    @Test fun theFirstCardHasTheRemoteAndKeepsItWhenNothingChanged() {
        home()
        compose.onNodeWithTag("home:watching:w1").assertIsFocused()
        compose.runOnIdle { state = fresh(watching, latest, shows) }
        compose.onNodeWithTag("home:watching:w1").assertIsFocused()
    }

    @Test fun aViewerWhoMovedStaysOnTheirCard() {
        home()
        key(Key.DirectionDown)
        key(Key.DirectionRight)
        compose.onNodeWithTag("home:latest:m:m2").assertIsFocused()
        val pinned = HomeRow("pin:x", "Pinned", films("p1"))
        compose.runOnIdle {
            state = fresh(watching.copy(items = films("w9", "w1")), pinned, latest.copy(items = films("m0") + latest.items), shows)
        }
        compose.onNodeWithTag("home:latest:m:m2").assertIsFocused().assertIsDisplayed()
        // Out to the rail and back is still that card, one shelf lower now.
        repeat(3) { key(Key.DirectionLeft) }
        key(Key.DirectionRight)
        compose.onNodeWithTag("home:latest:m:m0").assertIsFocused()
        key(Key.DirectionUp)
        compose.onNodeWithTag("home:pin:x:p1").assertIsFocused()
    }

    @Test fun beforeAnyKeyTheRemoteIsOnWhatTheFreshHomeStartsWith() {
        state = kept(latest, shows)
        home()
        compose.onNodeWithTag("home:latest:m:m1").assertIsFocused()
        compose.runOnIdle { state = fresh(latest.copy(items = films("m0") + latest.items), shows) }
        compose.onNodeWithTag("home:latest:m:m0").assertIsFocused().assertIsDisplayed()
        // Something was started on another device: its shelf is new, and on top.
        compose.runOnIdle { state = fresh(watching, latest, shows) }
        compose.onNodeWithTag("home:watching:w1").assertIsFocused().assertIsDisplayed()
        compose.runOnIdle { state = fresh(watching.copy(items = films("w0") + watching.items), latest, shows) }
        compose.onNodeWithTag("home:watching:w0").assertIsFocused().assertIsDisplayed()
    }

    @Test fun aSecondChangeWhileTheRemoteIsOnItsWayStillEndsOnTheFirstCard() {
        state = kept(latest, shows)
        home()
        compose.onNodeWithTag("home:latest:m:m1").assertIsFocused()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { state = fresh(watching, latest, shows) }
        compose.mainClock.advanceTimeByFrame()
        compose.runOnUiThread { state = fresh(HomeRow("pin:x", "Pinned", films("p1")), watching, latest, shows) }
        compose.mainClock.autoAdvance = true
        compose.onNodeWithTag("home:pin:x:p1").assertIsFocused().assertIsDisplayed()
    }

    @Test fun aNewFilmShowsAtTheStartOfAShelfTheRemoteIsNotOn() {
        home()
        compose.runOnIdle { state = fresh(watching, latest.copy(items = films("m0") + latest.items), shows) }
        compose.onNodeWithTag("home:latest:m:m0").assertIsDisplayed()
        compose.onNodeWithTag("home:watching:w1").assertIsFocused()
    }

    @Test fun aCardThatLeftUnderTheRemoteHandsItToTheOneInItsPlace() {
        home()
        key(Key.DirectionDown)
        key(Key.DirectionRight)
        compose.runOnIdle { state = fresh(watching, latest.copy(items = latest.items.filter { it.id != "m2" }), shows) }
        compose.onNodeWithTag("home:latest:m:m3").assertIsFocused()
    }

    @Test fun aServerOutOfReachIsSaidOverTheKeptHomeWithDownloads() {
        home(watch = {})
        compose.runOnIdle { state = state.copy(error = "Could not reach the server.", unreachable = true) }
        compose.onNodeWithText("Can't reach Screen room. Showing what was loaded earlier.").assertIsDisplayed()
        compose.onNodeWithTag("home:watch-downloads").assertIsDisplayed()
        compose.onNodeWithTag("home:watching:w1").assertIsFocused()
        key(Key.DirectionUp)
        compose.onNodeWithTag("home:watch-downloads").assertIsFocused()
        key(Key.DirectionDown)
        compose.onNodeWithTag("home:watching:w1").assertIsFocused()
        compose.runOnIdle { state = fresh(watching, latest, shows) }
        compose.onNodeWithTag("home:watch-downloads").assertDoesNotExist()
        compose.onNodeWithTag("home:watching:w1").assertIsFocused()
    }

    @Test fun backInReachWithTheRemoteOnRetryGoesToTheFirstShelf() {
        home()
        compose.runOnIdle { state = state.copy(error = "Could not reach the server.", unreachable = true) }
        key(Key.DirectionUp)
        compose.onNodeWithText("Retry").assertIsFocused()
        compose.runOnIdle { state = fresh(watching, latest, shows) }
        compose.onNodeWithTag("home:watching:w1").assertIsFocused()
        compose.onNodeWithText("Retry").assertDoesNotExist()
    }
}
