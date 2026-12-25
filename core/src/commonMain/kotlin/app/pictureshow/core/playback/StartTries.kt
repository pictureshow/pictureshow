/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

/**
 * PLAY-02: what follows when an attempt to start a title has come to nothing, one for each time the viewer asks for it.
 *
 * An original that sends nothing is asked for once more, on a new connection. A line that was cut is too, and then converted:
 * something on the way may cut only the original. A conversion that sends nothing, after an original
 * that did and was only too slow, gives way to that original, once and with more patience: the server is slower at converting than
 * the player is at starting. An automatic try keeps the version, the tracks and the place; the viewer's own choice, and a film
 * that plays, begin with a new [StartTries].
 */
class StartTries {
    enum class Stream { Original, Conversion }

    enum class End {
        /** No answer for as long as [StartPatience] waits, or nobody there. */
        Silent,

        /** The line ended before any byte, though the server had just said how the title plays. */
        Cut,

        /** It sent, and no picture came in time. */
        Slow,

        /** It had enough, and the player was seen to stand still over it. */
        Hung,

        /** The player can't play it, or the server refused it. */
        Broke
    }

    enum class Next { Again, Convert, Original, Stop }

    private var again = false
    private var slow = false
    private var back = false

    /** @param sent some of the film came; a playlist isn't film. */
    fun next(stream: Stream, end: End, sent: Boolean): Next = when {
        stream == Stream.Conversion -> if (sent || !slow || back) Next.Stop else Next.Original.also { back = true }
        back -> Next.Stop
        end != End.Silent && (end != End.Cut || again) -> Next.Convert.also { slow = end == End.Slow }
        sent || again -> Next.Stop
        else -> Next.Again.also { again = true }
    }

    /** How long the original now gets with data enough and no picture. */
    val stuckSeconds: Int get() = if (back) BACK_STUCK_SECONDS else StartPatience.STUCK_SECONDS

    /** The viewer has waited before: what is said, and the ways out, stay. */
    val waited: Boolean get() = again || back

    /** This is the original after its conversion sent nothing. */
    val wentBack: Boolean get() = back

    private companion object {
        const val BACK_STUCK_SECONDS = 30
    }
}
