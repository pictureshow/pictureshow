package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.tv.material3.MaterialTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class SubtitleDelayControlsTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var value by mutableIntStateOf(0)
    private val held = mutableListOf<Boolean>()
    private var done = 0

    private fun launch(start: Int = 0) {
        value = start
        compose.setContent {
            MaterialTheme {
                SubtitleDelayBar(value, onChange = { next, hold ->
                    value = next
                    held += hold
                }, onDone = { done++ })
            }
        }
        compose.waitForIdle()
    }

    private fun key(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    @Test
    fun leftAndRightNudgeAtOnceDownReachesResetAndOkIsDone() {
        launch()
        compose.onNodeWithTag("delay:value").assertIsFocused()
        // Nothing to reset yet, so there is nowhere else to go.
        compose.onNodeWithTag("delay:reset").assertIsNotEnabled()
        key(Key.DirectionDown)
        compose.onNodeWithTag("delay:value").assertIsFocused()
        key(Key.DirectionLeft)
        assertEquals(-100, value)
        key(Key.DirectionRight)
        key(Key.DirectionRight)
        assertEquals(100, value)
        assertEquals(listOf(false, false, false), held)
        key(Key.DirectionDown)
        compose.onNodeWithTag("delay:reset").assertIsFocused()
        key(Key.DirectionUp)
        compose.onNodeWithTag("delay:value").assertIsFocused()
        key(Key.DirectionDown)
        key(Key.DirectionCenter)
        assertEquals(0, value)
        compose.onNodeWithTag("delay:value").assertIsFocused()
        assertEquals(0, done)
        key(Key.DirectionCenter)
        assertEquals(1, done)
    }

    @Test
    fun aHeldButtonSpeedsUp() {
        launch()
        compose.onRoot().performKeyInput {
            keyDown(Key.DirectionRight)
            advanceEventTime(3_000)
            keyUp(Key.DirectionRight)
        }
        compose.waitForIdle()
        // One press stays 0.1 s; three seconds of holding covers far more than its 25 or so repeats at 0.1 s.
        assertTrue(value in 4_000..8_000, "held 3 s: $value")
        assertEquals(false, held.first())
        assertTrue(held.drop(1).all { it })
    }

    @Test
    fun theLimitsHoldAndLetTheViewerBack() {
        launch(9_900)
        key(Key.DirectionRight)
        key(Key.DirectionRight)
        assertEquals(10_000, value)
        compose.onNodeWithTag("delay:later").assertIsNotEnabled()
        compose.onNodeWithTag("delay:value").assertIsFocused()
        key(Key.DirectionLeft)
        assertEquals(9_900, value)
    }
}
