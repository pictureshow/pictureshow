/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

/**
 * PLAY-02: how long an original gets to show its first picture, asked once a second. A slow answer says nothing about the file, so three
 * clocks run, one at a time:
 *  - no answer from the server: 45 seconds in a row, and the start is over. Converting wouldn't bring it back.
 *  - data comes, but the file isn't open yet (its index is still being read) or less arrives than the film plays: 45 seconds in all, then
 *    the server converts to something that fits.
 *  - data enough and still no picture: ten seconds, then the server converts. The player can't get this file going: a decoder that hangs,
 *    or an index so sparse that it has to work its way there from the beginning. After a conversion that came to nothing it gets
 *    [stuckSeconds] of [StartTries] instead.
 */
class StartPatience(private val neededBitsPerSecond: Long?, private val stuckSeconds: Int = STUCK_SECONDS) {
    enum class Next { Wait, Convert, Stop }

    private var silent = 0
    private var slow = 0
    private var stuck = 0

    /** The first byte came: this second counts for nothing. */
    fun heard() {
        silent = 0
    }

    /**
     * One second gone by without a picture.
     * @param answered false while the first byte, or the answer to a later request, is awaited.
     * @param opened the player knows the file's tracks and where things are in it.
     * @param taking the player still wants more data; false when it has enough, or can't tell.
     * @param bytes what arrived in this second; null when the player can't tell.
     */
    fun second(answered: Boolean, opened: Boolean, taking: Boolean, bytes: Long?): Next {
        val needed = neededBitsPerSecond?.takeIf { it > 0 }
        if (!answered) {
            silent++
        } else {
            silent = 0
            val short = taking && bytes != null && needed != null && bytes * 8 < needed
            if (!opened || short) slow++ else stuck++
        }
        return when {
            silent >= SILENT_SECONDS -> Next.Stop
            slow >= SLOW_SECONDS || stuck >= stuckSeconds -> Next.Convert
            else -> Next.Wait
        }
    }

    companion object {
        const val SILENT_SECONDS = 45
        const val SLOW_SECONDS = 45
        const val STUCK_SECONDS = 10
    }
}
