/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlaybackExtrasTest {
    private val intro = MediaSegment("intro", SegmentType.Intro, 100_000_000, 200_000_000)
    private val outro = MediaSegment("credits", SegmentType.Outro, 900_000_000, 1_000_000_000)

    @Test
    fun implausibleSegmentsCannotSkipOrTriggerNextEpisode() {
        val overflowIntro = MediaSegment("bad", SegmentType.Intro, 0, 5_153_978_750_000)
        val overflowOutro = MediaSegment("bad-end", SegmentType.Outro, 42_949_722_950_000, 42_949_822_950_000)
        assertNull(activeSegment(listOf(overflowIntro), 0))
        assertNull(activeSegment(listOf(overflowOutro), overflowOutro.startMs))
        assertNull(creditsStartMs(4_294_982_295, listOf(overflowOutro)))
        for ((type, minutes) in listOf(
            SegmentType.Intro to 11,
            SegmentType.Recap to 11,
            SegmentType.Preview to 11,
            SegmentType.Commercial to 31,
            SegmentType.Outro to 31
        )) {
            val bad = MediaSegment("long", type, 0, minutes * 60L * 10_000_000)
            assertNull(activeSegment(listOf(bad), 0), "$type must not skip $minutes minutes")
            if (type == SegmentType.Outro) {
                assertNull(creditsStartMs(7_200_000, listOf(bad)))
                assertEquals(7_190_000, nextEpisodeTriggerMs(7_200_000, listOf(bad)))
            }
        }
    }

    @Test
    fun ordinarySegmentsRetainAskAutomaticOffAndCreditsBehavior() {
        for ((type, seconds) in listOf(
            SegmentType.Intro to 7,
            SegmentType.Recap to 90,
            SegmentType.Preview to 120,
            SegmentType.Commercial to 240,
            SegmentType.Outro to 600
        )) {
            val segment = MediaSegment("ordinary", type, 0, seconds * 10_000_000L)
            assertEquals(segment, activeSegment(listOf(segment), 1))
            assertEquals(segment, activeSegment(listOf(segment), 1, mapOf(type to SegmentMode.Automatic)))
            assertNull(activeSegment(listOf(segment), 1, mapOf(type to SegmentMode.Off)))
            assertNull(activeSegment(listOf(segment), segment.endMs))
            if (type == SegmentType.Outro) assertEquals(0, creditsStartMs(600_000, listOf(segment)))
        }
    }

    @Test
    fun activeSegmentUsesHalfOpenBoundariesAndIgnoresOffUnknownAndInvalidSegments() {
        val segments = listOf(intro.copy(type = SegmentType.Unknown), intro.copy(endTicks = 0), intro)
        assertNull(activeSegment(segments, 9_999))
        assertEquals(intro, activeSegment(segments, 10_000))
        assertEquals(intro, activeSegment(segments, 19_999))
        assertNull(activeSegment(segments, 20_000))
        assertNull(activeSegment(segments, 15_000, mapOf(SegmentType.Intro to SegmentMode.Off)))
        assertEquals(intro, activeSegment(segments, 15_000, mapOf(SegmentType.Intro to SegmentMode.Automatic)))
    }

    @Test
    fun nextEpisodeUsesOutroStartOtherwiseLastTenSecondsAndRequiresKnownDuration() {
        assertEquals(90_000, nextEpisodeTriggerMs(100_000, listOf(outro)))
        assertEquals(90_000, nextEpisodeTriggerMs(100_000, listOf(intro)))
        assertEquals(7_200, nextEpisodeTriggerMs(8_000, emptyList()))
        assertNull(nextEpisodeTriggerMs(0, listOf(outro)))
        assertEquals(90_000, nextEpisodeTriggerMs(100_000, listOf(outro.copy(startTicks = 2_000_000_000))))
    }

    @Test
    fun shortClipCardTakesAtMostATenthWithOrWithoutEarlyNext() {
        // An 81 s TikTok: the card came up with 27 s left (30 s KeepScenes lead), a third of the clip.
        assertEquals(72_900, nextEpisodeTriggerMs(81_000, emptyList()))
        assertEquals(72_900, nextEpisodeTriggerMs(81_000, emptyList(), earlyNext = false))
        // Long items keep their leads: 10 s with early next, 30 s under KeepScenes, which ignores credits.
        assertEquals(1_310_000, nextEpisodeTriggerMs(1_320_000, emptyList()))
        assertEquals(1_290_000, nextEpisodeTriggerMs(1_320_000, emptyList(), earlyNext = false))
        assertEquals(70_000, nextEpisodeTriggerMs(100_000, listOf(outro.copy(startTicks = 700_000_000))))
        assertEquals(90_000, nextEpisodeTriggerMs(100_000, listOf(outro.copy(startTicks = 700_000_000)), earlyNext = false))
    }

    @Test
    fun nextCardLeavesOutAnIdForAnOverview() {
        assertNull(nextCardOverview("vid:v0f044gc0000cuf107fog65gu7mvlelg"))
        assertNull(nextCardOverview("  7f3a9c2e1b8d4f60a1e2  "))
        assertNull(nextCardOverview("https://example.com/v/123456"))
        assertNull(nextCardOverview("   "))
        assertNull(nextCardOverview(null))
        assertEquals("Finn and Jake visit Lumpy Space.", nextCardOverview(" Finn and Jake visit Lumpy Space. "))
        assertEquals("Ninja2", nextCardOverview("Ninja2"))
        assertEquals("Untitled", nextCardOverview("Untitled"))
    }

    @Test
    fun nextCardStripsIdsInsideASummaryAndKeepsRealWords() {
        assertEquals("Real summary", nextCardOverview("vid:abc12345 Real summary"))
        assertEquals("Finn meets Jake.", nextCardOverview("Finn meets Jake. 7f3a9c2e1b8d4f60a1e2"))
        assertEquals("A summary", nextCardOverview("vid:v0f044gc0000cuf107fog65gu7mvlelg | A summary"))
        assertEquals("Watch it", nextCardOverview("Watch it (3f2a9c1e-7b8d-4f60-a1e2-9c0d5e6f7a8b)"))
        assertNull(nextCardOverview("vid:abc12345 · 7f3a9c2e1b8d4f60a1e2"))
        val real = "COVID-19 in 4K: S01E02 of 2046 with R2-D2, then Blade Runner 2049 and state-of-the-art-2024 effects."
        assertEquals(real, nextCardOverview(real))
        assertEquals("2046 Note: the end", nextCardOverview("2046 Note: the end"))
    }

    @Test
    fun creditsStartComesOnlyFromAnOutroInsideTheItem() {
        assertEquals(90_000, creditsStartMs(100_000, listOf(intro, outro)))
        assertEquals(90_000, creditsStartMs(100_000, listOf(outro.copy(endTicks = 1_050_000_000))))
        assertNull(creditsStartMs(100_000, listOf(intro)))
        assertNull(creditsStartMs(100_000, listOf(outro.copy(startTicks = 2_000_000_000))))
        assertNull(creditsStartMs(100_000, listOf(outro.copy(endTicks = 0))))
    }

    @Test
    fun tilesUseMillisecondsRowMajorSheetsAndClampTheLastPartialSheet() {
        val info = TrickplayInfo(320, 180, 3, 2, 14, 1_000)
        assertEquals(TrickplayTile(info, 0, 0, 0), trickplayTile(info, -10))
        assertEquals(TrickplayTile(info, 0, 2, 1), trickplayTile(info, 5_999))
        assertEquals(TrickplayTile(info, 1, 0, 0), trickplayTile(info, 6_000))
        assertEquals(TrickplayTile(info, 2, 1, 0), trickplayTile(info, Long.MAX_VALUE))
        assertNull(trickplayTile(info.copy(interval = 0), 10))
        assertNull(trickplayTile(info.copy(tileWidth = Int.MAX_VALUE), 10))
    }

    @Test
    fun nextCardNumberIsRealTimeAndOnlyWhileRunning() {
        fun card(
            wall: Long,
            credits: Boolean,
            left: Long,
            speed: Double,
            auto: Boolean = true,
            ended: Boolean = false,
            suspended: Boolean = false
        ) = nextEpisodeCardSeconds(wall, credits, left, speed, auto, ended, suspended)
        assertEquals(1, card(10, true, 2_000, 2.0))
        assertEquals(5, card(10, false, 10_000, 2.0))
        assertEquals(10, card(5, false, 5_000, 0.5))
        assertNull(card(7, true, 60_000, 1.0, suspended = true))
        assertNull(card(7, true, 60_000, 1.0, auto = false))
        assertEquals(3, card(3, true, 0, 1.0, ended = true, suspended = true))
    }
}
