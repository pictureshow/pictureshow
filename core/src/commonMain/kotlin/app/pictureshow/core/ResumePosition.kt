/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

/** An explicit, already-validated entry position wins; Play from start always supplies zero. */
fun resumeStartPositionMs(ticks: Long, resume: Boolean = true, explicitPositionMs: Long? = null): Long =
    explicitPositionMs ?: if (resume) ticks.coerceAtLeast(0) / 10_000 else 0

/**
 * PLAY-62: a resume-style press (OK on an episode card, Play/Resume on Detail, Next up) starts from the server's position
 * read at press time, because another device may have moved it while the page sat open. The page's own copy
 * ([cardTicks]) is the fallback only when that read failed ([freshTicks] null). "Play from start" is always zero. The
 * caller applies the rewind setting to the result as for any saved resume.
 */
fun pressStartPositionMs(fromStart: Boolean, cardTicks: Long, freshTicks: Long?): Long =
    if (fromStart) 0 else (freshTicks ?: cardTicks).coerceAtLeast(0) / 10_000

/**
 * PLAY-62: whether a Play press on an item is resume-style (the player then reads the server's position) or starts at
 * zero. "Play again" after a natural end starts at zero, and so does an item the page shows as watched with no saved
 * position (a rewatch). A watched item with a saved position is a rewatch stopped part-way (Jellyfin keeps Played
 * true until the rewatch completes), so it resumes like any other.
 */
fun pressResumes(playsAgain: Boolean, played: Boolean, cardTicks: Long): Boolean = !playsAgain && (!played || cardTicks > 0)
