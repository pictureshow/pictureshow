/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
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
class PlayerRemoteKeysTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>(effectContext = kotlinx.coroutines.test.StandardTestDispatcher())

    @Test
    fun menuTogglesControlsOnceOnFireWhileLeavingPlayBehaviorAlone() {
        val root = FocusRequester()
        var focused = false
        var toggles = 0
        compose.setContent {
            MaterialTheme {
                Column(
                    Modifier.focusRequester(root).onFocusChanged { focused = it.isFocused }
                        .playerRemoteKeys(true, true, {}, {}, {}, back = {}, menu = { toggles++ })
                        .focusable()
                ) { Text("Playback surface") }
            }
        }
        compose.runOnIdle { root.requestFocus() }
        compose.runOnIdle {
            assertEquals(true, focused)
            compose.activity.pressRemoteKey(KeyEvent.KEYCODE_MENU)
        }
        compose.runOnIdle { assertEquals(if (BuildConfig.FIRE_TV) 1 else 0, toggles) }
    }

    @Test
    fun oneCenterSkipsOnSurfaceWhileFocusedControlsKeepTheirAction() {
        val root = FocusRequester()
        var focused by mutableStateOf(false)
        var skipAvailable by mutableStateOf(true)
        var skips = 0
        var shows = 0
        var clicks = 0
        var seeks = 0L
        compose.setContent {
            MaterialTheme {
                Column(
                    Modifier.focusRequester(root).onFocusChanged { focused = it.isFocused }
                        .playerRemoteKeys(
                            true,
                            focused,
                            { seeks += it },
                            { shows++ },
                            {},
                            back = {},
                            skip = if (skipAvailable) ({ skips++ }) else null
                        )
                        .focusable()
                ) {
                    Button(onClick = { clicks++ }) { Text("Pause") }
                }
            }
        }
        compose.runOnIdle { root.requestFocus() }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(1, skips)
            assertEquals(0, shows)
        }
        compose.onRoot().performKeyInput {
            pressKey(Key.DirectionUp)
            pressKey(Key.DirectionRight)
        }
        compose.runOnIdle {
            assertEquals(1, shows)
            assertEquals(10_000, seeks)
        }
        compose.onNodeWithText("Pause").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(1, clicks)
            assertEquals(1, skips)
            skipAvailable = false
            root.requestFocus()
        }
        compose.onRoot().performKeyInput { pressKey(Key.Enter) }
        compose.runOnIdle {
            assertEquals(2, shows)
            assertEquals(1, skips)
        }
    }

    @Test
    fun rightWithTheControlsUpAfterASeekRunMovesFocusInsteadOfSeeking() {
        val root = FocusRequester()
        var focused by mutableStateOf(false)
        var controls by mutableStateOf(false)
        var seeks = 0L
        var shows = 0
        var nowMs = 10_000L
        val run = SurfaceSeekRun()
        compose.setContent {
            MaterialTheme {
                Column(
                    Modifier.focusRequester(root).onFocusChanged { focused = it.isFocused }
                        .playerRemoteKeys(
                            true,
                            focused,
                            seek = {
                                // As the player does: a surface seek shows the controls and leaves focus on the surface.
                                run.seeked(nowMs)
                                controls = true
                                seeks += it
                            },
                            showControls = {},
                            interact = {},
                            back = {},
                            showPlayPause = { shows++ },
                            arrowsFocusControls = { run.arrowsFocusControls(controls, nowMs) }
                        )
                        .focusable()
                ) { Text("Playback surface") }
            }
        }
        compose.runOnIdle { root.requestFocus() }
        // Hidden controls: Right seeks; a quick second press is the same run and seeks again.
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.runOnIdle { nowMs += 1_000 }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.runOnIdle {
            assertEquals(20_000L, seeks)
            assertEquals(0, shows)
            nowMs += SURFACE_SEEK_RUN_MS
        }
        // The run is over and the row is on screen: Right goes to the controls and the position stays.
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.runOnIdle {
            assertEquals(20_000L, seeks)
            assertEquals(1, shows)
            controls = false
        }
        // Hidden again: Right seeks.
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.runOnIdle { assertEquals(30_000L, seeks) }
    }

    @Test
    fun controlsShownWithoutASeekTakeArrowsAtOnce() {
        val run = SurfaceSeekRun()
        assertEquals(true, run.arrowsFocusControls(controlsVisible = true, nowMs = 5_000L))
        assertEquals(false, run.arrowsFocusControls(controlsVisible = false, nowMs = 5_000L))
        run.seeked(5_000L)
        assertEquals(false, run.arrowsFocusControls(controlsVisible = true, nowMs = 6_999L))
        assertEquals(true, run.arrowsFocusControls(controlsVisible = true, nowMs = 7_000L))
    }

    @Test
    fun aPhonesPressTakesTheActivityRouteAndSeeksOnceEachWithoutPairingAgainstItself() {
        val root = FocusRequester()
        var focused by mutableStateOf(false)
        var seeks = listOf<Long>()
        var shows = 0
        var skips = 0
        var nowMs = 1_000L
        // Run as the player runs it: every key-path seek passes the one-press gate first.
        val gate = OnePressSeek { nowMs }
        compose.setContent {
            MaterialTheme {
                Column(
                    Modifier.focusRequester(root).onFocusChanged { focused = it.isFocused }
                        .playerRemoteKeys(
                            true,
                            focused,
                            { if (gate.admit(OnePressSeek.Path.Key, it)) seeks = seeks + it },
                            { shows++ },
                            {},
                            back = {},
                            skip = { skips++ }
                        )
                        .focusable()
                ) { Text("Surface") }
            }
        }
        compose.runOnIdle { root.requestFocus() }
        compose.runOnIdle { assertEquals(true, focused) }
        fun press(code: Int) {
            compose.runOnIdle { compose.activity.pressRemoteKey(code) }
            compose.waitForIdle()
        }
        press(requireNotNull(remoteKeyCode("MoveRight")))
        compose.runOnIdle { assertEquals(listOf(10_000L), seeks) }
        // Two quick presses are two seeks: a claim absorbs only the reader's half of the same press.
        press(requireNotNull(remoteKeyCode("MoveRight")))
        compose.runOnIdle { assertEquals(listOf(10_000L, 10_000L), seeks) }
        nowMs += 100
        compose.runOnIdle { assertEquals(false, gate.admit(OnePressSeek.Path.Reader, 10_000L)) }
        press(requireNotNull(remoteKeyCode("MoveLeft")))
        compose.runOnIdle { assertEquals(listOf(10_000L, 10_000L, -10_000L), seeks) }
        press(requireNotNull(remoteKeyCode("Select")))
        compose.runOnIdle {
            assertEquals(1, skips)
            assertEquals(0, shows)
        }
    }

    @Test
    fun centerOnTheSurfaceShowsControlsWithoutChangingPlayback() {
        val root = FocusRequester()
        var focused by mutableStateOf(false)
        var shows = 0
        var seeks = 0L
        var clicks = 0
        compose.setContent {
            MaterialTheme {
                Column(
                    Modifier.focusRequester(root).onFocusChanged { focused = it.isFocused }
                        .playerRemoteKeys(true, focused, { seeks += it }, { shows++ }, {}, back = {})
                        .focusable()
                ) {
                    Button(onClick = { clicks++ }) { Text("Control") }
                }
            }
        }
        compose.runOnIdle { root.requestFocus() }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(1, shows)
            assertEquals(0L, seeks)
            assertEquals(0, clicks)
        }
    }

    @Test
    fun theArrowsSkipTheViewersOwnLengthOrBringUpTheControls() {
        val root = FocusRequester()
        var focused by mutableStateOf(false)
        var arrows by mutableStateOf(app.pictureshow.core.playback.ArrowKeys.Skip)
        val seeks = mutableListOf<Long>()
        var playPause = 0
        compose.setContent {
            MaterialTheme {
                Column(
                    Modifier.focusRequester(root).onFocusChanged { focused = it.isFocused }
                        .playerRemoteKeys(
                            true,
                            focused,
                            { seeks += it },
                            {},
                            {},
                            back = {},
                            showPlayPause = { playPause++ },
                            skipBackMs = 5_000,
                            skipForwardMs = 30_000,
                            arrows = arrows
                        )
                        .focusable()
                ) { Text("Picture") }
            }
        }
        compose.runOnIdle { root.requestFocus() }
        compose.onRoot().performKeyInput {
            pressKey(Key.DirectionLeft)
            pressKey(Key.DirectionRight)
        }
        compose.runOnIdle {
            assertEquals(listOf(-5_000L, 30_000L), seeks)
            assertEquals(0, playPause)
            arrows = app.pictureshow.core.playback.ArrowKeys.ShowControls
        }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.runOnIdle {
            assertEquals(2, seeks.size)
            assertEquals(1, playPause)
        }
    }

    @Test
    fun upAndDownOnTheSurfaceShowTheControlsWithoutSeeking() {
        val root = FocusRequester()
        var focused by mutableStateOf(false)
        var shows = 0
        var playPause = 0
        var seeks = 0L
        compose.setContent {
            MaterialTheme {
                Column(
                    Modifier.focusRequester(root).onFocusChanged { focused = it.isFocused }
                        .playerRemoteKeys(true, focused, { seeks += it }, { shows++ }, {}, back = {}, showPlayPause = { playPause++ })
                        .focusable()
                ) {
                    Button(onClick = {}) { Text("Control") }
                }
            }
        }
        compose.runOnIdle { root.requestFocus() }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.runOnIdle { assertEquals(1, shows) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.runOnIdle {
            assertEquals(2, shows)
            assertEquals(0L, seeks)
            assertEquals(0, playPause)
        }
        // Up and Down keep the viewer's place; OK goes to Play/Pause, so OK twice always pauses.
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(1, playPause)
            assertEquals(2, shows)
        }
    }

    @Test
    fun directionKeysMeantForOpenControlsAreNotTurnedIntoSeeksAndRestartTheTimer() {
        var interactions = 0
        var shows = 0
        var seeks = 0L
        compose.setContent {
            MaterialTheme {
                Column(
                    Modifier.playerRemoteKeys(true, false, { seeks += it }, { shows++ }, { interactions++ }, back = {})
                        .focusable()
                ) {
                    Button(onClick = {}) { Text("Control") }
                }
            }
        }
        compose.onNodeWithText("Control").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithText("Control").assertIsFocused()
        compose.onRoot().performKeyInput {
            pressKey(Key.DirectionDown)
            pressKey(Key.DirectionUp)
            pressKey(Key.DirectionLeft)
            pressKey(Key.DirectionCenter)
        }
        compose.runOnIdle {
            assertEquals(4, interactions)
            assertEquals(0, shows)
            assertEquals(0L, seeks)
        }
    }

    @Test
    fun heldDirectionKeysAccelerateByTimeHeldAndThrottleRepeats() {
        val root = FocusRequester()
        var focused by mutableStateOf(false)
        val steps = mutableListOf<Long>()
        val tracker = HeldSeekTracker()
        compose.setContent {
            MaterialTheme {
                Column(
                    Modifier.focusRequester(root).onFocusChanged { focused = it.isFocused }
                        .playerRemoteKeys(
                            enabled = true,
                            rootFocused = focused,
                            seek = { steps += it },
                            showControls = {},
                            interact = {},
                            back = {},
                            durationMs = 5_400_000L,
                            heldSeek = tracker
                        )
                        .focusable()
                ) { Text("Playback surface") }
            }
        }
        compose.runOnIdle { root.requestFocus() }
        compose.runOnIdle {
            val down = 1_000L
            fun dispatch(action: Int, code: Int, eventTime: Long, repeat: Int) {
                compose.activity.dispatchKeyEvent(KeyEvent(down, eventTime, action, code, repeat))
            }
            // Initial press -> 10 s.
            dispatch(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, down, 0)
            // Repeat 50 ms later -> throttled (< 100 ms).
            dispatch(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, down + 50, 1)
            // Repeat 100 ms later (held < 1.5 s) -> 10 s.
            dispatch(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, down + 100, 2)
            // Held 1.6 s -> 30 s.
            dispatch(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, down + 1_600, 3)
            // Held 3.2 s -> 60 s.
            dispatch(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, down + 3_200, 4)
            // Held 5.1 s -> 120 s.
            dispatch(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, down + 5_100, 5)
            // Release resets tracker.
            dispatch(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT, down + 5_150, 0)
            // Next fresh press Left -> -10 s.
            compose.activity.dispatchKeyEvent(KeyEvent(down + 5_200, down + 5_200, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, 0))
        }
        compose.runOnIdle {
            assertEquals(listOf(10_000L, 10_000L, 30_000L, 60_000L, 120_000L, -10_000L), steps)
        }
    }

    /** PLAY-03: on the seek bar Left and Right seek, OK plays or pauses, Down leaves it and Up opens the track sheet. */
    @Test
    fun theSeekBarSeeksPlaysAndGivesUpAndDownTheirOwnPlaces() {
        val bar = FocusRequester()
        var focused by mutableStateOf(false)
        val done = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                Column(
                    Modifier.playerRemoteKeys(true, false, { done += "seek $it" }, { done += "show" }, {}, back = {}, barFocused = focused)
                ) {
                    androidx.compose.foundation.layout.Box(
                        Modifier.focusRequester(bar).onFocusChanged { focused = it.isFocused }
                            .playerSeekBarKeys({ done += "play" }, { done += "down" }, { done += "up" }).focusable()
                    ) { Text("Bar") }
                }
            }
        }
        compose.runOnIdle { bar.requestFocus() }
        compose.onRoot().performKeyInput {
            pressKey(Key.DirectionRight)
            pressKey(Key.DirectionLeft)
            pressKey(Key.DirectionCenter)
            pressKey(Key.DirectionDown)
            pressKey(Key.DirectionUp)
        }
        compose.runOnIdle { assertEquals(listOf("seek 10000", "seek -10000", "play", "down", "up"), done) }
    }
}
