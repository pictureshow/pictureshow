/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import app.pictureshow.core.playback.DialogueBoostMode
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** Round 6 Part F2 fixes: A&S list keeps Off visible, Playback settings return focus, clean Dialogue boost & headers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class PlayerFixRoundTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun trackChoicesKeepsOffVisibleWhenRowOneIsSelected() {
        val choices = listOf(
            -1 to "Off",
            1 to "English · SRT · Default · Forced",
            2 to "Croatian · SRT",
            3 to "Czech · SRT",
            4 to "French · SRT",
            5 to "Portuguese · SRT",
            6 to "Spanish · SRT"
        )
        compose.setContent {
            PictureshowTheme {
                TrackChoices(choices = choices, selectedIndex = 1, onSelect = {}, title = "Subtitles")
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("track:-1").assertIsDisplayed()
        compose.onNodeWithTag("track:1").assertIsDisplayed().assertIsFocused()
    }

    @Test
    fun trackChoicesScrollsMinimallyWhenSelectedTrackIsBelowTheFold() {
        val choices = listOf(-1 to "Off") + (1..25).map { it to "Language $it · SRT" }
        compose.setContent {
            PictureshowTheme {
                TrackChoices(choices = choices, selectedIndex = 20, onSelect = {}, title = "Subtitles")
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("track:20").assertIsDisplayed().assertIsFocused()
    }

    @Test
    fun playbackSettingsFocusesSubSheetReturnRow() {
        compose.setContent {
            PictureshowTheme {
                PlayerPanelScope { _, _ -> }.TvPlaybackSettingsSheet(
                    speed = "1×",
                    quality = "Auto",
                    qualityDetail = null,
                    qualityEnabled = true,
                    watchTogether = "Watch together",
                    onSpeed = {},
                    onQuality = {},
                    onInfo = {},
                    onWatchTogether = {},
                    onStop = {},
                    returnFrom = "Dialogue boost",
                    dialogueBoost = "Clear dialogue",
                    dialogueBoostEnabled = true,
                    sleepTimer = "Off"
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("player:dialogue-boost").assertIsFocused()
    }

    @Test
    fun dialogueBoostOptionsHaveNoExplanatorySublinesAndPassthroughDisablesRow() {
        assertEquals("Off", dialogueBoostChoice(DialogueBoostMode.Off))
        assertEquals("Clear dialogue", dialogueBoostChoice(DialogueBoostMode.Dialogue))
        assertEquals("Night mode", dialogueBoostChoice(DialogueBoostMode.Night))
        compose.setContent {
            PictureshowTheme {
                PlayerPanelScope { _, _ -> }.TvPlaybackSettingsSheet(
                    speed = "1×",
                    quality = "Auto",
                    qualityDetail = null,
                    qualityEnabled = true,
                    watchTogether = "Watch together",
                    onSpeed = {},
                    onQuality = {},
                    onInfo = {},
                    onWatchTogether = {},
                    onStop = {},
                    dialogueBoost = DIALOGUE_BOOST_PASSTHROUGH,
                    dialogueBoostEnabled = false,
                    sleepTimer = "Off"
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("player:dialogue-boost").assertIsNotEnabled()
        compose.onNodeWithText(DIALOGUE_BOOST_PASSTHROUGH).assertIsDisplayed()
    }

    @Test
    fun serverHeadersDialogOmitsExplanatoryParagraphAndUsesCleanTitle() {
        compose.setContent {
            PictureshowTheme {
                TvServerHeadersDialog(
                    serverTitle = null,
                    savedNames = emptyList(),
                    onAdd = {},
                    onRemove = {},
                    onDismiss = {}
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Custom headers").assertIsDisplayed()
        compose.onNodeWithText("Values are encrypted", substring = true).assertDoesNotExist()
    }
}
