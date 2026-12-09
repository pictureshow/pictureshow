/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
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

/**
 * Back from a detail page on library Recommended: the page focuses the card the viewer left and the hero describes it
 * from the first frame, even when that card was off the end of its shelf or the tab bar held focus while the page
 * rebuilt.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class RecommendedRestoreTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(120)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake")
    private val library = MediaItem("lib", "Movies", "CollectionFolder", collectionType = "movies")
    private val film = MediaItem("x", "Film X", "Movie")
    private val cast = HomeRow(
        "rec:cast",
        "Cast you watch",
        List(3) { MediaItem("p$it", "Person $it", "Person") },
        heroItems = mapOf("p1" to film)
    )
    private val added = HomeRow("rec:added", "Recently added", List(20) { MediaItem("a$it", "Film a$it", "Movie") })
    private val loaded = RecommendedLibraryState(rows = listOf(cast, added), loading = false)
    private var state by mutableStateOf(loaded)
    private var tabBarHoldsFocusOnRebuild = false
    private var pages = 0
    private val restoration = StateRestorationTester(compose)

    private fun show() = restoration.setContent {
        // The first composition is the page before the detail opened; the restored one is the page rebuilt after Back.
        val rebuilt = remember { ++pages } > 1
        PictureshowTheme {
            Column {
                Box(Modifier.size(40.dp).focusable().testTag("tabs"))
                RecommendedLibraryContent(
                    account,
                    library,
                    state,
                    tabBarHasFocus = rebuilt && tabBarHoldsFocusOnRebuild,
                    onUpToTabs = {},
                    onOpen = {},
                    onRetry = {}
                )
            }
        }
    }

    private fun focus(tag: String) = compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.RequestFocus)

    @Test fun aCardOffTheEndOfItsShelfIsFocusedAgain() {
        show()
        compose.waitForIdle()
        val shelf = SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange) and
            !hasAnyDescendant(hasTestTag("recommended:rec:cast:p0"))
        compose.onNode(shelf).performScrollToIndex(15)
        focus("recommended:rec:added:a15")
        // Focus leaves the card without landing on another one, and the shelf goes back to its start (a shelf rebuilt
        // or scrolled while the viewer was away): the saved card is no longer composed.
        focus("tabs")
        compose.onNode(shelf).performScrollToIndex(0)
        compose.onNodeWithTag("recommended:rec:added:a15").assertDoesNotExist()
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        compose.onNodeWithTag("recommended:rec:added:a15").assertIsFocused()
    }

    @Test fun theTabBarHoldingFocusWhileThePageRebuildsKeepsTheSavedCard() {
        show()
        compose.waitForIdle()
        focus("recommended:rec:added:a2")
        // Back from the detail page: the tab bar gets focus by default before the restore runs.
        tabBarHoldsFocusOnRebuild = true
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        compose.onNodeWithTag("recommended:rec:added:a2").assertIsFocused()
    }

    @Test fun theFirstFrameBackDescribesTheSavedCardsOwnHero() {
        show()
        compose.waitForIdle()
        focus("recommended:rec:cast:p1")
        compose.onNodeWithTag("recommended:rec:cast:p1").assertIsFocused()
        // The page rebuilds while its rows load again, then the rows arrive.
        state = RecommendedLibraryState(loading = true)
        restoration.emulateSavedInstanceStateRestore()
        compose.mainClock.autoAdvance = false
        state = loaded
        Snapshot.sendApplyNotifications()
        // The first frames with the rows, well inside the hero switch's 150 ms settle: whatever the hero shows now is
        // what the page drew before focus and the switch could change it.
        compose.mainClock.advanceTimeBy(32)
        // A face's hero is the title its caption names, and it is there before any focus or switch has run.
        compose.onNodeWithTag("home:hero:title", useUnmergedTree = true).assert(hasAnyDescendant(hasText("Film X")))
    }
}
