/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** Review r3 finding 8: the TV wait spinners' delays, and the states that must never show one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class PlayerWaitIndicatorTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun spinnersWaitTheirDelayAndEachNewWaitStartsUnshown() {
        var active by mutableStateOf(false)
        var delayMs by mutableStateOf(PLAYER_WAIT_INDICATOR_DELAY_MS)
        var shown = false
        compose.mainClock.autoAdvance = false
        compose.setContent { shown = rememberAfterDelay(active, delayMs) }
        step(0)
        active = true
        step(0)
        step(PLAYER_WAIT_INDICATOR_DELAY_MS - 100)
        assertFalse(shown)
        step(300)
        assertTrue(shown, "shown after the delay")
        // The wait ends and a new one starts a frame later: the new one waits its own 500 ms.
        active = false
        step(0)
        assertFalse(shown)
        active = true
        step(0)
        assertFalse(shown)
        step(PLAYER_WAIT_INDICATOR_DELAY_MS + 200)
        assertTrue(shown, "a new wait shows after its own delay")
        // A start that stalls waits 2 s, and a changed delay restarts the count.
        active = false
        step(0)
        delayMs = PLAYER_PREPARING_INDICATOR_DELAY_MS
        active = true
        step(PLAYER_PREPARING_INDICATOR_DELAY_MS - 100)
        assertFalse(shown)
        step(300)
        assertTrue(shown, "the preparing wait shows after 2 s")
    }

    /** A state write from the test thread schedules its frame only once applied, so apply it before the clock moves. */
    private fun step(ms: Long) {
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(maxOf(ms, 16))
        compose.waitForIdle()
    }

    @Test fun noPlayerOrAnExitNeverShowsTheRebufferSpinner() {
        assertTrue(playerRebuffering(buffering = true, hasPlayer = true, preparing = false, slow = false, blocked = false))
        // finish() stops the output before the final report is saved: the player is gone, nothing is loading.
        assertFalse(playerRebuffering(buffering = true, hasPlayer = false, preparing = false, slow = false, blocked = false))
        assertFalse(playerRebuffering(buffering = true, hasPlayer = true, preparing = false, slow = false, blocked = true))
        assertFalse(playerRebuffering(buffering = true, hasPlayer = true, preparing = true, slow = false, blocked = false))
        assertFalse(playerRebuffering(buffering = false, hasPlayer = true, preparing = false, slow = false, blocked = false))
    }

    /** The player reaches READY between composition and the listener being attached, with no further event. */
    @Test fun bufferingIsReadAgainWhenTheListenerAttaches() {
        val exo = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        var state = Player.STATE_BUFFERING
        val player = object : ForwardingPlayer(exo) {
            override fun getPlaybackState(): Int = state
            override fun addListener(listener: Player.Listener) {
                state = Player.STATE_READY
                super.addListener(listener)
            }
        }
        var playback: PlayerPlayback? = null
        try {
            compose.setContent { playback = rememberPlayerPlayback(player, {}, {}, revealPause = false) }
            compose.waitForIdle()
            assertFalse(playback!!.buffering)
        } finally {
            exo.release()
        }
    }
}
