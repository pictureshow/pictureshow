/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** PLAY-63: spec/vectors/picture-band.json. Band edges compare within 0.0001, zoom geometry within 0.1. */
class PictureBandVectorsTest {
    @Test fun bandsWatchDecisionsAndZoomGeometryMatchPortableRules() {
        val text = requireNotNull(javaClass.classLoader.getResourceAsStream("parity-vectors/picture-band.json"))
            .bufferedReader().use { it.readText() }
        val document = PlaybackJson.parseToJsonElement(text).jsonObject
        assertEquals("picture-band", document.getValue("suite").jsonPrimitive.content)
        val failures = mutableListOf<String>()
        for (element in document.getValue("cases").jsonArray) {
            val case = element.jsonObject
            val id = case.getValue("id").jsonPrimitive.content
            val input = case.getValue("input").jsonObject
            val expected = case.getValue("expected")
            when (case.getValue("operation").jsonPrimitive.content) {
                "find" -> {
                    val aspect = input.getValue("frameAspect").jsonPrimitive.float
                    val actual = PictureBandRules.find(frames(input), aspect)
                    if (!sameBand(expected, actual)) failures += "$id: expected $expected, got $actual"
                }
                "watch" -> {
                    val watch = PictureBandWatch(input.getValue("frameAspect").jsonPrimitive.float)
                    val decisions = frames(input).map { watch.offer(it) }
                    val wanted = expected.jsonArray
                    if (wanted.size != decisions.size || wanted.indices.any { !sameBand(wanted[it], decisions[it]) }) {
                        failures += "$id: expected $wanted, got $decisions"
                    }
                }
                "zoom-frame" -> {
                    val container = input.getValue("container").jsonArray.map { it.jsonPrimitive.float }
                    val frame = input.getValue("frame").jsonArray.map { it.jsonPrimitive.float }
                    val band = input.getValue("band").let { if (it == JsonNull) null else band(it.jsonObject) }
                    val actual = pictureZoomFrame(
                        container[0],
                        container[1],
                        frame[0],
                        frame[1],
                        band,
                        input.getValue("progress").jsonPrimitive.float
                    )
                    val wanted = expected.jsonArray.map { it.jsonPrimitive.float }
                    if (wanted.indices.any { abs(wanted[it] - actual[it]) > 0.1f }) {
                        failures += "$id: expected $wanted, got ${actual.toList()}"
                    }
                }
                "orientation" -> {
                    val aspect = input.getValue("frameAspect").let { if (it == JsonNull) null else it.jsonPrimitive.float }
                    val band = input.getValue("band").let { if (it == JsonNull) null else band(it.jsonObject) }
                    val actual = pictureOrientation(aspect, band, input.getValue("zoomed").jsonPrimitive.boolean)
                    val wanted = if (expected == JsonNull) null else expected.jsonPrimitive.content
                    if (wanted != actual?.name?.lowercase()) failures += "$id: expected $wanted, got $actual"
                }
                "display-aspect" -> {
                    val rotation = input.getValue("rotation").let { if (it == JsonNull) null else it.jsonPrimitive.int }
                    val actual = frameDisplayAspect(
                        input.getValue("width").jsonPrimitive.int,
                        input.getValue("height").jsonPrimitive.int,
                        input.getValue("pixelRatio").jsonPrimitive.float,
                        rotation
                    )
                    val wanted = if (expected == JsonNull) null else expected.jsonPrimitive.float
                    val same = if (wanted == null || actual == null) wanted == actual else abs(wanted - actual) <= 0.001f
                    if (!same) failures += "$id: expected $wanted, got $actual"
                }
                else -> failures += "$id: unknown operation"
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    private fun frames(input: JsonObject): List<LumaFrame> = input.getValue("frames").jsonArray.map { rows ->
        val lines = (rows as JsonArray).map { it.jsonPrimitive.content }
        val width = lines.first().length / 2
        val luma = IntArray(width * lines.size) { index ->
            lines[index / width].substring(index % width * 2, index % width * 2 + 2).toInt(16)
        }
        LumaFrame(width, lines.size, luma)
    }

    private fun band(value: JsonObject) =
        PictureBand(value.getValue("top").jsonPrimitive.float, value.getValue("bottom").jsonPrimitive.float)

    private fun sameBand(expected: JsonElement, actual: PictureBand?): Boolean {
        if (expected == JsonNull || actual == null) return expected == JsonNull && actual == null
        val wanted = band(expected.jsonObject)
        return abs(wanted.top - actual.top) <= 1e-4f && abs(wanted.bottom - actual.bottom) <= 1e-4f
    }
}
