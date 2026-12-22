/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.os.Handler
import android.os.Looper
import androidx.media3.common.Player
import java.lang.reflect.Proxy
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = android.app.Application::class)
class PlayedWatchTest {
    private var atMs = 60_000L
    private var playing = false
    private var told = 0
    private val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, _ ->
        when (method.name) {
            "getCurrentPosition" -> atMs
            "isPlaying" -> playing
            else -> error(method.name)
        }
    } as Player
    private val watch = PlayedWatch(Handler(Looper.getMainLooper())) { told++ }

    private fun pass(ms: Long, moving: Boolean = playing) = repeat((ms / 50).toInt()) {
        if (moving) atMs += 50
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
    }

    @Test fun readyWhilePausedIsNotPlayedAndTheFirstMovementAfterItIs() {
        watch.look(player)
        pass(5_000)
        atMs = 120_000 // A seek while paused.
        watch.look(player)
        pass(1_000)
        assertEquals(0, told)
        playing = true
        watch.look(player)
        pass(1_000, moving = false)
        assertEquals(0, told, "Playing, but nothing comes out")
        pass(1_000)
        assertEquals(1, told)
        pass(1_000)
        watch.look(player)
        assertEquals(1, told, "Told once")
    }

    @Test fun aPlayerLetGoIsNotLookedAtAgain() {
        playing = true
        watch.look(player)
        watch.stop()
        pass(1_000)
        watch.look(player)
        assertEquals(0, told)
    }
}
