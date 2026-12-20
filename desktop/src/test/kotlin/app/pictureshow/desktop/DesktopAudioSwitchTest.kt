/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import kotlin.test.*

class DesktopAudioSwitchTest {
    private val switch = DesktopAudioSwitch()
    private val reloads = mutableListOf<String>()
    private val properties = mutableMapOf(
        "aid" to "1", "time-pos" to "31.750000", "pause" to "no", "paused-for-cache" to "yes",
        "eof-reached" to "no", "seekable" to "yes", "seeking" to "no",
        "demuxer-cache-state" to """{"underrun":true,"idle":false,"eof":false,"cache-duration":0.000000}"""
    )
    private fun select() = switch.select(2) { key, value -> properties[key] = value }
    private fun poll(ms: Long) = switch.poll(ms * 1_000_000, properties::get) { _, options -> reloads.add(options) }

    @Test fun stalledDirectPlayReprimesOnceAtTheFrozenFrame() {
        select()
        assertEquals("2", properties["aid"])
        poll(0)
        poll(500)
        assertTrue(reloads.isEmpty())
        poll(2000)
        poll(4000)
        poll(45000)
        assertEquals(listOf("start=31.75,aid=2"), reloads)
    }

    @Test fun oneQueuedFrameBeforeTheUnderrunIsNotSustainedPlayback() {
        select()
        properties["time-pos"] = "32.042"
        poll(0)
        properties["time-pos"] = "32.083"
        poll(500)
        poll(2000)
        assertTrue(reloads.isEmpty())
        poll(2500)
        assertEquals(listOf("start=32.083,aid=2"), reloads)
    }

    @Test fun advancingPlaybackDisarmsRecoveryBeforeLaterBuffering() {
        select()
        properties["paused-for-cache"] = "no"
        poll(0)
        properties["time-pos"] = "32.75"
        poll(500)
        properties["paused-for-cache"] = "yes"
        poll(1000)
        poll(4000)
        assertTrue(reloads.isEmpty())
    }

    @Test fun changingLanguageAgainRestartsTheGracePeriodAndUsesTheNewTrack() {
        select()
        poll(0)
        switch.select(1) { key, value -> properties[key] = value }
        properties["time-pos"] = "32.292"
        poll(1900)
        poll(2100)
        assertTrue(reloads.isEmpty())
        poll(3900)
        assertEquals(listOf("start=32.292,aid=1"), reloads)
    }

    @Test fun userSeekCancelsPendingRecovery() {
        select()
        poll(0)
        switch.cancel()
        poll(2500)
        assertTrue(reloads.isEmpty())
    }

    @Test fun leaveOtherStatesAlone() {
        for ((key, value) in listOf("pause" to "yes", "seeking" to "yes", "seekable" to "no",
            "eof-reached" to "yes", "aid" to "1", "paused-for-cache" to "no",
            "demuxer-cache-state" to """{"underrun":true,"eof":false,"cache-duration":0.5}""")) {
            select()
            val previous = properties.put(key, value)
            poll(0)
            poll(3000)
            assertTrue(reloads.isEmpty(), key)
            properties[key] = requireNotNull(previous)
        }
    }
}
