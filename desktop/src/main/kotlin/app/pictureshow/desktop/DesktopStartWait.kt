/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

/**
 * How long a title may take to open. A server that has to wake its disks sends nothing at all for a while, and that says
 * nothing about the file: the thirty seconds a file gets to show a picture start at its first byte. Until then the
 * viewer is told what the wait is for, and after 45 silent seconds that the server never answered.
 */
internal class DesktopStartWait(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    /** [say] is the line under the spinner; [stop] ends the viewing with that message. */
    data class Step(val say: String? = null, val stop: String? = null)
    private var silentSince: Long? = null
    private var openingSince: Long? = null

    fun poll(ready: Boolean, heard: Boolean, played: Boolean): Step {
        val at = now()
        if (ready) { silentSince = null; openingSince = null; return Step() }
        if (!heard) {
            val waited = at - (silentSince ?: at.also { silentSince = it })
            return when {
                waited >= SILENT_LIMIT_MS -> Step(stop = "The server hasn't sent any of this title. Go back and try again.")
                waited >= SAY_AFTER_MS -> Step(say = "Waiting for the server to send this title. You can go back and try again.")
                else -> Step()
            }
        }
        val waited = at - (openingSince ?: at.also { openingSince = it })
        if (waited < OPEN_LIMIT_MS) return Step()
        // After it has played, thirty seconds without a picture is a stall, not a start that failed.
        return Step(stop = if (played) "The video stopped loading. Go back to the title and try again." else "The video did not start. Go back to the title and try again.")
    }

    companion object {
        const val SAY_AFTER_MS = 10_000L
        const val OPEN_LIMIT_MS = 30_000L
        const val SILENT_LIMIT_MS = 45_000L
    }
}
