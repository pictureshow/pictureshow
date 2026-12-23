/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.playback.PlaybackTuning
import kotlin.test.*

/** PLAY-26 on this player: what the relay counted and how far the player has loaded decide, two seconds at a time. */
class DesktopNetworkQualityTest {
    private val ceiling = 120_000_000
    private fun cap(estimate: Long) = PlaybackTuning.automaticCap(ceiling, estimate)

    /** Plays [seconds] on a line of [mbps] with a title of [stream] bits a second; the first reduction and when it came. */
    private fun play(quality: DesktopNetworkQuality, mbps: Double, stream: Int, seconds: Int, aheadMs: Long = 3_000, from: Long = 1_000_000): Pair<Int, DesktopLowered>? {
        val arrivesMs = (2_000 * mbps * 1_000_000 / stream).toLong()
        var buffered = aheadMs; var position = 0L
        for (t in 2..seconds step 2) {
            buffered += arrivesMs
            // It stops when it runs out.
            position = minOf(position + 2_000, buffered)
            quality.look(DesktopArrived((mbps * 1_000_000 / 8 * 2).toLong(), 2_000_000_000), buffered, position, 1f, ceiling, from + t * 1_000L, ::cap)?.let { return t to it }
        }
        return null
    }

    @Test fun aLineTooSlowForTheFileLowersItAfterALastingShortage() {
        val (at, lowered) = assertNotNull(play(DesktopNetworkQuality(20_000_000), 8.0, 20_000_000, 60))
        assertTrue(at in 10..20, "after $at s")
        assertEquals(20_000_000, lowered.streamBitrate)
        assertTrue(cap(lowered.estimate) < 8_000_000)
    }

    @Test fun aLineThatCarriesItOrAFullBufferChangesNothing() {
        assertNull(play(DesktopNetworkQuality(5_700_000), 8.0, 5_700_000, 120))
        assertNull(play(DesktopNetworkQuality(20_000_000), 8.0, 20_000_000, 20, aheadMs = 60_000))
    }

    @Test fun aPauseStartsTheCountOver() {
        val quality = DesktopNetworkQuality(20_000_000)
        assertNull(play(quality, 8.0, 20_000_000, 8))
        quality.interrupt()
        assertNull(play(quality, 8.0, 20_000_000, 8, from = 1_008_000))
    }

    @Test fun aConversionIsWeighedByWhatArrives() {
        assertNotNull(play(DesktopNetworkQuality(null), 4.0, 10_000_000, 60)?.second?.streamBitrate)
    }

    @Test fun aListOfPiecesIsNoEvidence() {
        val quality = DesktopNetworkQuality(20_000_000)
        assertNull(quality.look(DesktopArrived(2_000, 2_000_000_000), 1_000, 0, 1f, ceiling, 1_000, ::cap))
    }
}
