/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import app.pictureshow.core.playback.DialogueBoostMode
import app.pictureshow.core.playback.SubtitleDeliveryMethod
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** Round 6 Part F2 fixes: A&S list keeps Off visible, Options return focus, clean Dialogue boost & headers. */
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
    fun trackChoicesRevealsTheCurrentOffSelectionAfterLayout() {
        val selected = mutableStateOf(20)
        val choices = listOf(-1 to "Off") + (1..25).map { it to "Language $it · SRT" }
        compose.setContent {
            PictureshowTheme {
                TrackChoices(choices = choices, selectedIndex = selected.value, onSelect = {}, title = "Subtitles")
            }
        }
        compose.onNodeWithTag("track:20").assertIsDisplayed().assertIsFocused()
        compose.runOnIdle { selected.value = -1 }
        compose.onNodeWithTag("track:-1").assertIsDisplayed().assertIsFocused()
    }

    @Test
    fun pauseFocusWaitsForTheHeldSeekSheetAndOtherHandoffs() {
        val held = HeldSeekTracker()
        assertTrue(pauseFocusAllowed(rootFocused = true, sheetOpen = false, seeking = held.active, restoring = false))
        held.stepMs(repeatCount = 0, downTimeMs = 100, eventTimeMs = 100, durationMs = 100_000)
        assertFalse(pauseFocusAllowed(rootFocused = true, sheetOpen = false, seeking = held.active, restoring = false))
        held.reset()
        assertFalse(pauseFocusAllowed(rootFocused = true, sheetOpen = true, seeking = held.active, restoring = false))
        assertFalse(pauseFocusAllowed(rootFocused = true, sheetOpen = false, seeking = held.active, restoring = true))
        assertTrue(pauseFocusAllowed(rootFocused = true, sheetOpen = false, seeking = held.active, restoring = false))
    }

    @Test
    fun subtitleDelayAppearsOnlyForAnAdjustableTrackWithoutABurnInCaption() {
        val delivery = mutableStateOf(SubtitleDeliveryMethod.Encode)
        compose.setContent {
            PictureshowTheme {
                TvSubtitleDelayRow(subtitle = 2, delivery = delivery.value, value = "0 ms", onClick = {})
            }
        }
        compose.onNodeWithTag("player:subtitle-delay").assertDoesNotExist()
        compose.onNodeWithText("These subtitles are encoded into the video.", substring = true).assertDoesNotExist()
        compose.runOnIdle { delivery.value = SubtitleDeliveryMethod.External }
        compose.onNodeWithTag("player:subtitle-delay").assertIsDisplayed()
    }

    @Test
    fun playbackSettingsWaitsForTheWindowBeforeRestoringTheSubSheetRow() {
        val focused = mutableStateOf(false)
        showPlaybackSettings(focused, returnFrom = TvPlayerSheet.Boost)
        compose.onNodeWithTag("player:dialogue-boost").assertIsNotFocused()
        compose.runOnIdle { focused.value = true }
        compose.onNodeWithTag("player:dialogue-boost").assertIsFocused()
    }

    @Test
    fun playbackSettingsReturnYieldsToAnArrowAfterPlacement() {
        val focused = mutableStateOf(false)
        showPlaybackSettings(focused, returnFrom = TvPlayerSheet.Quality)
        compose.onNodeWithTag("player:quality").assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }

        // The drawer can receive input before the delayed window-focus signal allows the retry.
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("player:sleep-timer").assertIsFocused()
        compose.runOnIdle { focused.value = true }
        compose.onNodeWithTag("player:sleep-timer").assertIsFocused()
    }

    @Test
    fun playbackSettingsReturnYieldsWhenFocusLeavesTheDrawer() {
        val focused = mutableStateOf(false)
        showPlaybackSettings(focused, returnFrom = TvPlayerSheet.Quality, showOtherControl = true)
        compose.onNodeWithTag("player:quality")
            .performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        compose.onNodeWithTag("other-control")
            .performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        compose.runOnIdle { focused.value = true }
        compose.onNodeWithTag("other-control").assertIsFocused()
    }

    private fun showPlaybackSettings(focused: State<Boolean>, returnFrom: TvPlayerSheet, showOtherControl: Boolean = false) {
        compose.setContent {
            val platformWindow = LocalWindowInfo.current
            val window = object : WindowInfo by platformWindow {
                override val isWindowFocused: Boolean get() = focused.value
            }
            CompositionLocalProvider(LocalWindowInfo provides window) {
                PictureshowTheme {
                    Row {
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
                            returnFrom = returnFrom,
                            dialogueBoost = "Clear dialogue",
                            dialogueBoostEnabled = true,
                            sleepTimer = "Off"
                        )
                        if (showOtherControl) {
                            Button(onClick = {}, modifier = Modifier.testTag("other-control")) { Text("Other control") }
                        }
                    }
                }
            }
        }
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
