/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import app.pictureshow.core.Account
import app.pictureshow.core.Server
import app.pictureshow.core.User
import app.pictureshow.core.quickConnectApprovalUrl
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class QuickConnectQrAndVoiceSearchTest {
    @get:Rule
    val compose = createComposeRule()

    private val account = Account(
        Server("srv", "Home", "https://media.example.test", "12.0.0"),
        User("u1", "Viewer"),
        "token"
    )

    @Test
    fun quickConnectQrCardDisplaysScannableQrWithoutCaption() {
        val url = requireNotNull(quickConnectApprovalUrl("https://media.example.test/jellyfin", "482913"))
        compose.setContent {
            QuickConnectQrCard(url)
        }
        compose.onNodeWithTag("quick-connect:qr").assertIsDisplayed()
        compose.onNodeWithText("Scan with your phone").assertDoesNotExist()
    }

    @Test
    fun tvSearchVoiceMicSubmitsSpokenQuery() {
        var latestQuery = ""
        var submitted = 0
        val fakeVoice = object : VoiceSearchController {
            override val available: Boolean = true
            override fun start(onResult: (String) -> Unit, onUnavailable: () -> Unit) {
                onResult("Book of Life")
            }
        }
        compose.setContent {
            CompositionLocalProvider(LocalVoiceSearchController provides fakeVoice) {
                SearchScreen(
                    state = SearchState(query = latestQuery),
                    account = account,
                    openKeyboard = false,
                    onQuery = { latestQuery = it },
                    onSubmit = { submitted++ },
                    onRecent = {},
                    onClear = {},
                    onRetry = {},
                    onOpen = {}
                )
            }
        }
        compose.onNodeWithTag("search:voice").assertIsDisplayed()
        compose.onNodeWithContentDescription("Voice search").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals("Book of Life", latestQuery)
        assertEquals(1, submitted)
    }

    @Test
    fun tvSearchHidesVoiceMicWhenSpeechRecognizerUnavailable() {
        val unavailable = object : VoiceSearchController {
            override val available: Boolean = false
            override fun start(onResult: (String) -> Unit, onUnavailable: () -> Unit) = onUnavailable()
        }
        compose.setContent {
            CompositionLocalProvider(LocalVoiceSearchController provides unavailable) {
                SearchScreen(
                    state = SearchState(),
                    account = account,
                    openKeyboard = false,
                    onQuery = {},
                    onSubmit = {},
                    onRecent = {},
                    onClear = {},
                    onRetry = {},
                    onOpen = {}
                )
            }
        }
        compose.onNodeWithTag("search:voice").assertDoesNotExist()
    }
}
