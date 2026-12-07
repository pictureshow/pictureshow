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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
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

/** review-f1 #9: a refresh that takes away the focused Recommended card leaves focus on the page. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class RecommendedFocusTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(120)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val account = Account(Server("s", "Test", "https://example.test", "12"), User("u", "Viewer"), "fake")
    private val library = MediaItem("lib", "Movies", "CollectionFolder", collectionType = "movies")
    private fun movies(prefix: String, n: Int) = List(n) { MediaItem("$prefix$it", "Film $prefix$it", "Movie") }

    @Test fun finishingTheOnlyResumedFilmMovesFocusToTheShelfNowFirst() {
        val resume = HomeRow("rec:resume", "Continue watching", movies("r", 1), wide = true)
        val added = HomeRow("rec:added", "Recently added", movies("a", 4))
        var state by mutableStateOf(RecommendedLibraryState(rows = listOf(resume, added), loading = false))
        compose.setContent {
            PictureshowTheme {
                // The page's tab bar sits above the shelves, where focus would otherwise fall back to.
                Column {
                    Box(Modifier.size(40.dp).focusable().testTag("tabs"))
                    RecommendedLibraryContent(account, library, state, tabBarHasFocus = false, onUpToTabs = {}, onOpen = {}, onRetry = {})
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("recommended:rec:resume:r0").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithTag("recommended:rec:resume:r0").assertIsFocused()
        state = state.copy(rows = listOf(added))
        compose.waitForIdle()
        compose.onNodeWithTag("recommended:rec:added:a0").assertIsFocused()
    }
}
