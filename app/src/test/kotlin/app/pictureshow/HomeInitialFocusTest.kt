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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import app.pictureshow.core.Account
import app.pictureshow.core.HomeRow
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
class HomeInitialFocusTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val account = Account(Server("s", "Screen room", "https://media.example.test", "12.0.0"), User("u", "Sam"), "fake-token")
    private val loaded = CatalogHomeState(
        rows = listOf(HomeRow("libraries", "Libraries", listOf(MediaItem("library", "Invented Library", "CollectionFolder")))),
        loading = false
    )

    @Test
    fun automaticProfileFocusInAnEmptyStartupDoesNotConsumeTheFirstCardIntent() {
        var state by mutableStateOf(CatalogHomeState(loading = false))
        compose.setContent { MaterialTheme(colorScheme = darkColorScheme()) { CatalogHome(state, account, {}, {}, {}, {}) } }
        compose.onNodeWithTag("home:switch-user").assertIsFocused()
        compose.runOnIdle { state = state.copy(loading = true) }
        compose.runOnIdle { state = loaded }
        compose.onNodeWithTag("home:libraries:library").assertIsFocused()
    }

    @Test
    fun theRemoteGoesFromSignOutToTheFirstCardWhenRowsArrive() {
        var state by mutableStateOf(CatalogHomeState(loading = true))
        compose.setContent { MaterialTheme(colorScheme = darkColorScheme()) { CatalogHome(state, account, {}, {}, {}, {}) } }
        compose.onNodeWithTag("home:switch-user").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithTag("home:sign-out").assertIsFocused()
        compose.runOnIdle { state = loaded }
        // The two buttons leave with the empty page (AUTH-10); the remote is never left on nothing.
        compose.onNodeWithTag("home:sign-out").assertDoesNotExist()
        compose.onNodeWithTag("home:libraries:library").assertIsFocused()
    }

    private val failed = CatalogHomeState(loading = false, error = "Could not reach the server.", unreachable = true)

    private fun home(state: () -> CatalogHomeState, onRetry: () -> Unit = {}, watch: () -> (() -> Unit)? = { null }) = compose.setContent {
        MaterialTheme(colorScheme = darkColorScheme()) { CatalogHome(state(), account, {}, onRetry, {}, {}, onWatchDownloads = watch()) }
    }

    @Test
    fun homeAskingAgainByItselfKeepsTheRemoteOnRetryThenPutsItOnTheFirstCard() {
        var state by mutableStateOf(failed)
        home({ state })
        compose.onNodeWithText("Retry").assertIsFocused()
        compose.runOnIdle { state = CatalogHomeState(loading = true) }
        compose.onNodeWithText("Retrying…").assertIsFocused()
        compose.runOnIdle { state = failed }
        compose.onNodeWithText("Retry").assertIsFocused()
        compose.runOnIdle { state = CatalogHomeState(loading = true) }
        compose.runOnIdle { state = loaded }
        compose.onNodeWithTag("home:libraries:library").assertIsFocused()
        compose.onNodeWithText("Could not reach the server.").assertDoesNotExist()
    }

    @Test
    fun pressingRetryPutsTheRemoteOnTheFirstCardOnceTheServerAnswers() {
        var state by mutableStateOf(failed)
        var retried = 0
        home({ state }, onRetry = {
            retried++
            state = CatalogHomeState(loading = true)
        })
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("Retrying…").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(1, retried, "One press asks once") }
        compose.runOnIdle { state = loaded }
        compose.onNodeWithTag("home:libraries:library").assertIsFocused()
    }

    @Test
    fun retryFromTheFooterStillEndsOnTheFirstCard() {
        var state by mutableStateOf(failed)
        home({ state }, onRetry = { state = CatalogHomeState(loading = true) })
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("home:switch-user").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { state = loaded }
        compose.onNodeWithTag("home:libraries:library").assertIsFocused()
    }

    @Test
    fun aServerThatAnswersWithNothingLeavesTheRemoteOnTheFooter() {
        var state by mutableStateOf(failed)
        home({ state }, onRetry = { state = CatalogHomeState(loading = true) })
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { state = CatalogHomeState(loading = false) }
        compose.onNodeWithTag("home:switch-user").assertIsFocused()
    }

    @Test
    fun theDownloadsOfferKeepsTheRemoteWhileHomeAsksAgain() {
        var state by mutableStateOf(failed)
        var watch by mutableStateOf<(() -> Unit)?>(null)
        home({ state }, watch = { watch })
        compose.onNodeWithText("Retry").assertIsFocused()
        compose.runOnIdle { watch = {} }
        compose.onNodeWithTag("home:watch-downloads").assertIsFocused()
        compose.runOnIdle {
            watch = null
            state = CatalogHomeState(loading = true)
        }
        compose.onNodeWithTag("home:watch-downloads").assertIsFocused()
        compose.runOnIdle { state = loaded }
        compose.onNodeWithTag("home:libraries:library").assertIsFocused()
        compose.onNodeWithTag("home:watch-downloads").assertDoesNotExist()
    }
}
