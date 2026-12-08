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
