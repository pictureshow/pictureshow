/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

/** PLAY-20: leaving a player that never got going leaves the viewer's place alone. [PlayedClock] says what counts as started. */
object PlaybackStops {
    /** A resume that lands this near the end can honestly finish without playing first. */
    private const val END_TICKS = 100_000_000L

    /** A conversion can list one piece more than the server makes, so the last seconds of a title may go missing. */
    private const val LAST_PIECE_TICKS = 300_000_000L

    /** In a short clip those seconds would be most of it. */
    private const val LAST_PART = 20

    /**
     * Whether a viewing that is over tells the server where it stopped. One that never played has no place to tell: it was
     * asked to start before the saved place (SET-18) or at zero, and a title the server knows no length for counts as
     * watched on any stop. A failed stop changes nothing there, and a live one lets go of its tuner.
     */
    fun reports(started: Boolean, failed: Boolean, live: Boolean): Boolean = started || failed || live

    /**
     * Whether the stop says playback failed. The server keeps no place from such a stop, so a title that did play stops like any
     * other. One the server knows no length for stays failed: any other stop would mark it watched.
     */
    fun failed(started: Boolean, failed: Boolean, live: Boolean, runtimeTicks: Long?): Boolean =
        failed && (!started || live || runtimeTicks == null || runtimeTicks <= 0)

    /** The stream ended before anything of it played, short of the title's end: a cut-off file, not a finished viewing. */
    fun endedEarly(played: Boolean, requestedTicks: Long, runtimeTicks: Long?): Boolean = !played &&
        requestedTicks > 0 &&
        (runtimeTicks == null || runtimeTicks <= 0 || requestedTicks < runtimeTicks - END_TICKS)

    /**
     * The connection was lost ([cut]) and the player, which can't tell, says the title ended: a failure at the place it played
     * to, never a finished viewing. [cut] is what the server's side of the last request did, not the player hanging up.
     */
    fun brokeOff(cut: Boolean, playedToTicks: Long, runtimeTicks: Long?): Boolean = cut &&
        (runtimeTicks == null || runtimeTicks <= 0 || playedToTicks < runtimeTicks - minOf(LAST_PIECE_TICKS, runtimeTicks / LAST_PART))
}

/** How often a player's clock is looked at until the viewing counts as played. */
const val PLAYED_SAMPLE_MS = 250L

/**
 * PLAY-20: a viewing has played once its picture or sound has really moved. Being ready isn't that: a title opened paused, or
 * sent away while it loaded, is ready too. Fed with the clock every [PLAYED_SAMPLE_MS]; only steps between two looks at a
 * playing clock count, and one longer than playback can make in that time is a seek.
 */
data class PlayedClock(private val atMs: Long? = null, private val movedMs: Long = 0) {
    val played: Boolean get() = movedMs >= PLAYED_MS

    fun next(positionMs: Long, playing: Boolean): PlayedClock {
        if (!playing) return copy(atMs = null)
        val step = atMs?.let { positionMs - it } ?: 0
        return PlayedClock(positionMs, movedMs + if (step in 1..SEEK_MS) step else 0)
    }

    private companion object {
        const val PLAYED_MS = 250L
        const val SEEK_MS = 2_000L
    }
}
