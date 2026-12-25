/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

/**
 * PLAY-66: a title that was playing when the server went quiet isn't over. The same file is asked for again at the place it
 * stopped, for as long as a router takes to restart.
 */
object PlaybackReconnect {
    private const val QUICK_TRIES = 14
    private const val TRIES = 30

    /** How often in a row a broken stream is asked for again while the server itself answers; the next break is the file's fault. */
    const val STREAM_BREAKS = 3

    /**
     * How long to wait before asking again when [tries] have come to nothing since it last played; null when it is over: at
     * once for a title that hasn't [played] and for a [live] channel, else after about five minutes.
     */
    fun waitMs(tries: Int, played: Boolean, live: Boolean): Long? = when {
        !played || live || tries >= TRIES -> null
        tries == 0 -> 1_000
        tries == 1 -> 2_000
        tries == 2 -> 4_000
        tries < QUICK_TRIES -> 5_000
        else -> 15_000
    }

    /**
     * How long until the player looks for the server again, after [looks] looks over [forMs]; null when it stops looking and
     * leaves going on to the viewer. A device without a network looks more often, for that look costs nothing.
     */
    fun lookMs(looks: Int, forMs: Long, network: Boolean): Long? = when {
        forMs >= WATCH_MS -> null
        !network -> 2_000
        looks <= 1 -> 3_000
        looks == 2 -> 5_000
        looks == 3 -> 10_000
        else -> 15_000
    }

    private const val WATCH_MS = 30 * 60_000L

    /** No answer at all, or a proxy saying that the server behind it gave none. */
    fun unanswered(network: Boolean, status: Int?): Boolean = if (status == null) network else status in 502..504
}
