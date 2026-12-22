/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** HOME-09: Home comes back by itself once the server answers, and leaves a page that is fine alone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class HomeReachRetryTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(180)

    @get:Rule val compose = createComposeRule()

    @Test fun itAsksUntilTheServerAnswersThenReadsHomeOnce() {
        var unreachable by mutableStateOf(true)
        var up = false
        var asked = 0
        var read = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            HomeReachRetry(unreachable, {
                asked++
                up
            }) {
                read++
                unreachable = false
            }
        }
        compose.mainClock.advanceTimeBy(3_100)
        assertEquals(1 to 0, asked to read, "Asked once, three seconds in")
        compose.mainClock.advanceTimeBy(5_100)
        assertEquals(2 to 0, asked to read)
        up = true
        compose.mainClock.advanceTimeBy(10_100)
        assertEquals(3 to 1, asked to read, "It answered, so Home is read")
        compose.mainClock.advanceTimeBy(120_000)
        assertEquals(3 to 1, asked to read, "A page that is fine asks nothing")
    }

    @Test fun oneShelfThatNeverAnswersDoesNotReadHomeForever() {
        var up = true
        var read = 0
        compose.mainClock.autoAdvance = false
        compose.setContent { HomeReachRetry(true, { up }) { read++ } }
        compose.mainClock.advanceTimeBy(600_000)
        assertEquals(3, read, "The server answers and the page still has a gap: three more tries, then it is left alone")
        up = false
        compose.mainClock.advanceTimeBy(60_000)
        up = true
        compose.mainClock.advanceTimeBy(60_000)
        assertTrue(read > 3, "A server that went away and came back is read again")
    }
}
