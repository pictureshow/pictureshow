/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.tr

/**
 * How long a title may take to open. A server that has to wake its disks sends nothing at all for a while, and that says
 * nothing about the file. The viewer is told what the wait is for, and after 45 silent seconds that the server never answered.
 * How long an original gets once data comes is [app.pictureshow.core.playback.StartPatience]'s to say; a conversion, and a title
 * that stalls later, get the thirty seconds here.
 */
internal class DesktopStartWait(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    /** [say] is the line under the spinner; [stop] ends the viewing with that message. */
    data class Step(val say: String? = null, val stop: String? = null)
    private var silentSince: Long? = null
    private var openingSince: Long? = null

    /** [gaveUp]: the player itself has already said that it can't open the title, so there is nothing left to wait for. */
    fun poll(ready: Boolean, heard: Boolean, played: Boolean, gaveUp: Boolean = false, patient: Boolean = false): Step {
        val at = now()
        if (ready) { silentSince = null; openingSince = null; return Step() }
        if (gaveUp) return Step(stop = notOpened(played))
        if (!heard) {
            val waited = at - (silentSince ?: at.also { silentSince = it })
            return when {
                waited >= SILENT_LIMIT_MS -> Step(stop = tr("The server hasn't sent any of this title. Try again, or go back."))
                waited >= SAY_AFTER_MS -> Step(say = tr("Waiting for the server to send this title. You can go back and try again."))
                else -> Step()
            }
        }
        val waited = at - (openingSince ?: at.also { openingSince = it })
        if (patient || waited < OPEN_LIMIT_MS) return Step()
        return Step(stop = notOpened(played))
    }

    // After it has played, no picture is a stall, not a start that failed.
    private fun notOpened(played: Boolean) = if (played) tr("The video stopped loading. Try again, or go back.") else tr("The video did not start. Try again, or go back.")

    companion object {
        const val SAY_AFTER_MS = 10_000L
        const val OPEN_LIMIT_MS = 30_000L
        const val SILENT_LIMIT_MS = 45_000L
    }
}
