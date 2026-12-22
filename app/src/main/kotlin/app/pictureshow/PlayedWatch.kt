/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.os.Handler
import androidx.media3.common.Player
import app.pictureshow.core.playback.PLAYED_SAMPLE_MS
import app.pictureshow.core.playback.PlayedClock

/**
 * Looks at one stream's clock while it plays, until picture or sound has really moved ([PlayedClock]), and says so once.
 * The player says when playback starts or stops ([look]); a paused one costs no looks in between.
 */
internal class PlayedWatch(private val handler: Handler, private val onMoved: () -> Unit) {
    private var clock: PlayedClock? = PlayedClock()
    private var again: Runnable? = null

    fun look(player: Player) {
        again?.let(handler::removeCallbacks)
        again = null
        val now = clock?.next(player.currentPosition, player.isPlaying) ?: return
        clock = now.takeUnless { it.played }
        if (now.played) {
            onMoved()
        } else if (player.isPlaying) {
            again = Runnable { look(player) }.also { handler.postDelayed(it, PLAYED_SAMPLE_MS) }
        }
    }

    fun stop() {
        clock = null
        again?.let(handler::removeCallbacks)
        again = null
    }
}
