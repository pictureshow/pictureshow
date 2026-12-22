/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

/** PLAY-20: leaving a player that never got going leaves the viewer's place alone. */
object PlaybackStops {
    /** A resume that lands this near the end can honestly finish without playing first. */
    private const val END_TICKS = 100_000_000L

    /**
     * Whether a viewing that is over tells the server where it stopped. One that never played has no place to tell: it was
     * asked to start before the saved place (SET-18) or at zero, and a title the server knows no length for counts as
     * watched on any stop. A failed stop changes nothing there, and a live one lets go of its tuner.
     */
    fun reports(started: Boolean, failed: Boolean, live: Boolean): Boolean = started || failed || live

    /** The stream ended before anything of it played, short of the title's end: a cut-off file, not a finished viewing. */
    fun endedEarly(played: Boolean, requestedTicks: Long, runtimeTicks: Long?): Boolean = !played &&
        requestedTicks > 0 &&
        (runtimeTicks == null || runtimeTicks <= 0 || requestedTicks < runtimeTicks - END_TICKS)
}
