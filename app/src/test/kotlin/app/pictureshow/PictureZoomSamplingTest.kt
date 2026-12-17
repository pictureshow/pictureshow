/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.ComponentCallbacks2
import app.pictureshow.core.playback.PictureBandWatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The projector crashed on a GL out-of-memory while the zoom watch copied frames under memory pressure (2026-12-17). */
class PictureZoomSamplingTest {
    @Test
    fun aLowMemoryDeviceCopiesLessOftenOnceSettledButJustAsQuicklyBeforeDeciding() {
        assertEquals(PictureBandWatch.SAMPLE_EVERY_MS, pictureSamplePause(quick = true, lowEnd = true))
        assertEquals(PictureBandWatch.SAMPLE_SETTLED_MS, pictureSamplePause(quick = false, lowEnd = false))
        assertEquals(LOW_END_SETTLED_MS, pictureSamplePause(quick = false, lowEnd = true))
        assertTrue(LOW_END_SETTLED_MS > PictureBandWatch.SAMPLE_SETTLED_MS)
    }

    @Test
    fun noCopyWhileTheSystemSaysMemoryIsLowOrForThirtySecondsAfterATrimWarning() {
        assertTrue(pictureCopyAllowed(lowMemory = false, trimmedUntilMs = 0, nowMs = 1_000))
        assertFalse(pictureCopyAllowed(lowMemory = true, trimmedUntilMs = 0, nowMs = 1_000))
        assertFalse(pictureCopyAllowed(lowMemory = false, trimmedUntilMs = 31_000, nowMs = 30_999))
        assertTrue(pictureCopyAllowed(lowMemory = false, trimmedUntilMs = 31_000, nowMs = 31_000))
    }

    @Suppress("DEPRECATION")
    @Test
    fun onlyTheForegroundLowAndCriticalWarningsPauseCopies() {
        assertTrue(pictureCopyTrimPauses(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertTrue(pictureCopyTrimPauses(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertFalse(pictureCopyTrimPauses(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertFalse(pictureCopyTrimPauses(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
    }
}
