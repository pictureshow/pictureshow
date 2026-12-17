/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Play-through 2026-12-17 (tv66-68): a clip held its last frame at -0:00 reading Pause, with no end from the engine. */
class EndStallTest {
    private fun run(samples: List<Pair<Long?, Boolean>>, durationMs: Long = 81_000): EndStall =
        samples.fold(EndStall()) { stall, (position, playing) -> stall.next(position, durationMs, playing) }

    private fun held(count: Int, position: Long?, playing: Boolean = true) = List<Pair<Long?, Boolean>>(count) { position to playing }

    @Test fun aClockFrozenAtTheEndForThreeSecondsIsTheEnd() {
        assertFalse(run(held(6, 80_900L)).due)
        assertTrue(run(held(7, 80_900L)).due)
    }

    @Test fun aClockStillMovingNearTheEndIsNot() = assertFalse(run(List(10) { (80_600L + it * 40) to true }).due)

    @Test fun aPauseOrAPositionAwayFromTheEndIsNot() {
        assertFalse(run(held(10, 80_900L, playing = false)).due)
        assertFalse(run(held(10, 40_000L)).due)
        assertFalse(run(held(6, 80_900L) + held(1, null) + held(1, 80_900L)).due)
    }

    @Test fun waitingOnTheNetworkForTheLastBytesNeverCounts() {
        assertFalse(endStallCounts(wantsPlaying = true, ready = false, bufferedMs = 79_000, durationMs = 81_015), "buffering")
        assertTrue(endStallCounts(wantsPlaying = true, ready = false, bufferedMs = 81_015, durationMs = 81_015), "all loaded")
        assertTrue(endStallCounts(wantsPlaying = true, ready = true, bufferedMs = 79_000, durationMs = 81_015))
        assertFalse(endStallCounts(wantsPlaying = false, ready = true, bufferedMs = 81_015, durationMs = 81_015), "paused")
        assertFalse(endStallCounts(wantsPlaying = true, ready = false, bufferedMs = 0, durationMs = 0), "length unknown")
    }
}
