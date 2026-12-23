/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class TvNavRailTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(120)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    /** rc42 (leg 190): with many libraries the whole rail scrolled, and the account went off the top of the screen. */
    @Test fun theAccountStaysOnScreenWhenFocusReachesTheLastOfManyEntries() {
        val entries = buildList {
            add(RailEntry("account", "Viewer", null, "rail:account", {}, avatar = "V"))
            add(RailEntry("search", "Search", null, "rail:search", {}))
            repeat(16) { add(RailEntry("library$it", "Library $it", null, "rail:library$it", {}, groupStart = it == 0)) }
            add(RailEntry("settings", "Settings", null, "rail:settings", {}, groupStart = true))
        }
        compose.setContent { PictureshowTheme { TvNavRail(entries, onExit = {}) } }
        compose.onNodeWithTag("rail:settings").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithTag("rail:settings").assertIsFocused().assertIsDisplayed()
        compose.onNodeWithTag("rail:account").assertIsDisplayed()
    }

    private fun railEntries(libraries: Int, live: Boolean) = buildList {
        add(RailEntry("account", "Viewer", null, "rail:account", {}, avatar = "V"))
        add(RailEntry("search", "Search", null, "rail:search", {}))
        add(RailEntry("home", "Home", null, "rail:home", {}))
        repeat(libraries) { add(RailEntry("library$it", "Library $it", null, "rail:library$it", {}, groupStart = it == 0)) }
        if (live) add(RailEntry("live-tv", "Live TV", null, "rail:live-tv", {}))
        add(RailEntry("settings", "Settings", null, "rail:settings", {}, groupStart = true))
    }

    /** review-f1 #1: entries arriving above the focused one (libraries loading) leave focus on the same entry. */
    @Test fun focusStaysOnItsEntryWhenLibrariesArriveAbove() {
        var entries by mutableStateOf(railEntries(libraries = 0, live = true))
        compose.setContent { PictureshowTheme { TvNavRail(entries, onExit = {}) } }
        compose.onNodeWithTag("rail:settings").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithTag("rail:settings").assertIsFocused()
        entries = railEntries(libraries = 4, live = true)
        compose.waitForIdle()
        compose.onNodeWithTag("rail:settings").assertIsFocused().assertIsDisplayed()
        // Live TV leaving (no tuners) moves nothing either.
        entries = railEntries(libraries = 4, live = false)
        compose.waitForIdle()
        compose.onNodeWithTag("rail:settings").assertIsFocused().assertIsDisplayed()
    }

    /** review-f1 #4: reopening the rail on the account never scrolls the strip back to an entry left before. */
    @Test fun reopeningOnTheAccountKeepsTheStripAtTheTop() {
        val entries = railEntries(libraries = 16, live = false)
        compose.setContent {
            PictureshowTheme {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.align(Alignment.CenterEnd).size(40.dp).focusable().testTag("content"))
                    TvNavRail(entries, onExit = {})
                }
            }
        }
        compose.onNodeWithTag("rail:settings").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithTag("rail:settings").assertIsFocused()
        compose.onNodeWithTag("content").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithTag("content").assertIsFocused()
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithTag("rail:account").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onNodeWithTag("rail:account").assertIsFocused()
        compose.onNodeWithTag("rail:search").assertIsDisplayed()
        compose.onNodeWithTag("rail:home").assertIsDisplayed()
    }

    /** rc78: Settings, then Down to the account, then Down again went to whichever entry was scrolled to the top, not to Search. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun goingRoundTheRailStartsAgainAtItsFirstEntry() {
        val entries = railEntries(libraries = 16, live = false).map {
            if (it.key == "settings") RailEntry(it.key, it.label, null, it.tag, {}, foot = true) else it
        }
        compose.setContent { PictureshowTheme { TvNavRail(entries, onExit = {}) } }
        compose.onNodeWithTag("rail:library15").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        listOf("settings", "account", "search").forEach { next ->
            compose.onNodeWithTag("home:rail").performKeyInput { pressKey(Key.DirectionDown) }
            compose.waitForIdle()
            compose.onNodeWithTag("rail:$next").assertIsFocused().assertIsDisplayed()
        }
    }

    /** rc74: after the first sign-in Home had nothing to focus yet, and the rail stood open over an empty page. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun aRailThatOnlyHoldsFocusWhileHomeLoadsStaysClosedUntilItIsUsed() {
        var waiting by mutableStateOf(true)
        compose.setContent { PictureshowTheme { TvNavRail(railEntries(libraries = 2, live = false), onExit = {}, waiting = waiting) } }
        compose.onNodeWithTag("rail:search").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithTag("rail:search").assertIsFocused()
        val closed = compose.onNodeWithTag("home:rail").fetchSemanticsNode().size.width
        compose.onNodeWithTag("rail:search").performKeyInput { pressKey(Key.DirectionDown) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        val open = compose.onNodeWithTag("home:rail").fetchSemanticsNode().size.width
        assertTrue(open > closed * 2, "A key in the rail opens it: $closed to $open")
        compose.onNodeWithTag("rail:home").assertIsFocused()
        waiting = false
        compose.waitForIdle()
        assertEquals(open, compose.onNodeWithTag("home:rail").fetchSemanticsNode().size.width)
    }
}
