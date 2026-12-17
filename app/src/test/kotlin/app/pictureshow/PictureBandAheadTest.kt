// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
package app.pictureshow

import app.pictureshow.core.playback.LumaFrame
import app.pictureshow.core.playback.PictureBandWatch
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class PictureBandAheadTest {
    private val current = "https://media.example/jf/Videos/0f1e2d3c4b5a69788796a5b4c3d2e1f0/stream?static=true" +
        "&mediaSourceId=0f1e2d3c4b5a69788796a5b4c3d2e1f0&playSessionId=abc&tag=9f"

    @Test fun theNextFileIsTheSameServersOriginalFileByItsId() {
        assertEquals(
            "https://media.example/jf/Videos/aa11bb22cc33dd44ee55ff6677889900/stream?static=true&mediaSourceId=aa11bb22cc33dd44ee55ff6677889900",
            nextFileAddress(current, "0f1e2d3c4b5a69788796a5b4c3d2e1f0", "aa11bb22cc33dd44ee55ff6677889900")
        )
    }

    @Test fun onlyAWholeFileAddressIsReadAhead() {
        val hls = "https://media.example/Videos/0f1e2d3c4b5a69788796a5b4c3d2e1f0/master.m3u8?mediaSourceId=0f1e"
        assertNull(nextFileAddress(hls, "0f1e2d3c4b5a69788796a5b4c3d2e1f0", "aa11"), "a conversion")
        assertNull(nextFileAddress(current.replace("static=true", "static=false"), "0f1e2d3c4b5a69788796a5b4c3d2e1f0", "aa11"))
        assertNull(nextFileAddress(current, "another", "aa11"), "not this item's file")
        assertNull(nextFileAddress(current, "0f1e2d3c4b5a69788796a5b4c3d2e1f0", "../x"), "not an id")
    }

    @Test fun theFrameTheScreenOpensOnComesLastSoItsBandZoomsFromTheFirstFrame() {
        val start = frame(1)
        val ahead = listOf(frame(2), frame(3), frame(4))
        val looks = PictureLooksAhead(0.5625f, 12_000, start, ahead)
        val opens = assertNotNull(pictureAheadReplay(looks, 0.5625f, 12_000))
        assertTrue(opens.confirmed)
        assertSame(start, opens.frames.last())
        assertEquals(4, opens.frames.size)
        // Opening elsewhere (from the start instead of the resume point): the watch has its answer, the screen confirms it.
        val elsewhere = assertNotNull(pictureAheadReplay(looks, 0.5625f, 0))
        assertFalse(elsewhere.confirmed)
        assertEquals(ahead + ahead, elsewhere.frames, "too few to decide once, so twice over, never the opening frame")
        // Another shape (another version, a conversion): nothing read applies.
        assertNull(pictureAheadReplay(looks, 1.7778f, 12_000))
    }

    @Test fun framesReadAheadGiveTheWatchTheAnswerItWouldReachWatching() {
        val case = Json.parseToJsonElement(vectors().readText()).jsonObject.getValue("cases").jsonArray
            .map { it.jsonObject }
            .first { it.getValue("id").jsonPrimitive.content == "picture-band.watch-zooms-on-second-agreement" }
        val input = case.getValue("input").jsonObject
        val aspect = input.getValue("frameAspect").jsonPrimitive.float
        val frames = input.getValue("frames").jsonArray.map { decode(it as JsonArray) }
        val expected = case.getValue("expected").jsonArray.last().jsonObject
        val looks = PictureLooksAhead(aspect, 0, frames.last(), frames.dropLast(1))
        val replay = assertNotNull(pictureAheadReplay(looks, aspect, 0))
        val watch = PictureBandWatch(aspect)
        val decided = replay.frames.map(watch::offer).last()
        val band = assertNotNull(decided)
        assertEquals(expected.getValue("top").jsonPrimitive.float, band.top, 0.0005f)
        assertEquals(expected.getValue("bottom").jsonPrimitive.float, band.bottom, 0.0005f)
        assertTrue(replay.confirmed)
    }

    @Test fun aFileWithFewKeyFramesStillDecidesFromTwoOfThem() {
        val (aspect, frames) = banded()
        val looks = PictureLooksAhead(aspect, 0, frames.last(), listOf(frames[frames.size - 2]))
        val replay = assertNotNull(pictureAheadReplay(looks, aspect, 0))
        val watch = PictureBandWatch(aspect)
        replay.frames.forEach(watch::offer)
        assertNotNull(watch.band)
        assertTrue(watch.agrees)
        // One frame alone never decides.
        val single = assertNotNull(pictureAheadReplay(PictureLooksAhead(aspect, 0, frames.last(), emptyList()), aspect, 0))
        assertNull(PictureBandWatch(aspect).also { single.frames.forEach(it::offer) }.band)
    }

    @Test fun aVideoThatOpensUprightIsNotZoomedByABandFurtherIn() {
        val (aspect, frames) = banded()
        val upright = frames.last().let { LumaFrame(it.width, it.height, IntArray(it.luma.size) { at -> 70 + at * 37 % 120 }) }
        val replay = assertNotNull(pictureAheadReplay(PictureLooksAhead(aspect, 0, upright, frames), aspect, 0))
        val watch = PictureBandWatch(aspect)
        replay.frames.forEach(watch::offer)
        assertNotNull(watch.band, "one frame without bars doesn't drop a band on its own")
        assertFalse(watch.agrees, "but the opening frame has no bars, so nothing zooms on it")
    }

    @Test fun theStepGrowsWhileKeyFramesRepeat() {
        assertEquals(2_000L, pictureAheadStepMs(2_000, repeat = false))
        assertEquals(4_000L, pictureAheadStepMs(2_000, repeat = true))
        assertEquals(8_000L, pictureAheadStepMs(8_000, repeat = true))
    }

    private fun banded(): Pair<Float, List<LumaFrame>> {
        val input = Json.parseToJsonElement(vectors().readText()).jsonObject.getValue("cases").jsonArray
            .map { it.jsonObject }
            .first { it.getValue("id").jsonPrimitive.content == "picture-band.watch-zooms-on-second-agreement" }
            .getValue("input").jsonObject
        return input.getValue("frameAspect").jsonPrimitive.float to input.getValue("frames").jsonArray.map { decode(it as JsonArray) }
    }

    private fun frame(value: Int) = LumaFrame(2, 2, IntArray(4) { value })

    private fun decode(rows: JsonArray): LumaFrame {
        val lines = rows.map { it.jsonPrimitive.content }
        val width = lines.first().length / 2
        return LumaFrame(
            width,
            lines.size,
            IntArray(width * lines.size) {
                lines[it / width].substring(it % width * 2, it % width * 2 + 2).toInt(16)
            }
        )
    }

    private fun vectors(): File =
        listOf(File("../spec/vectors/picture-band.json"), File("spec/vectors/picture-band.json")).first { it.exists() }
}
