/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** PLAY-68 vectors: when a file with an invalid Dolby Vision layer may be offered as it is, and which answer counts. */
class Hdr10BaseVectorsTest {
    @Test fun decisionsMatchThePortableRule() {
        val text = requireNotNull(javaClass.classLoader.getResourceAsStream("parity-vectors/hdr10-base.json"))
            .bufferedReader().use { it.readText() }
        val document = PlaybackJson.parseToJsonElement(text).jsonObject
        assertEquals("hdr10-base", document.getValue("suite").jsonPrimitive.content)
        val cases = document.getValue("cases").jsonArray
        assertTrue(cases.isNotEmpty())
        for (element in cases) {
            val case = element.jsonObject
            val input = case.getValue("input").jsonObject
            val actual = when (val operation = case.getValue("operation").jsonPrimitive.content) {
                "ask" -> "ask" to Hdr10Base.plays(stream(input.getValue("stream").jsonObject), device(input))
                "keep" -> "keep" to Hdr10Base.keep(
                    MediaSourceInfo(
                        supportsDirectPlay = input.getValue("supportsDirectPlay").jsonPrimitive.boolean,
                        supportsDirectStream = input.getValue("supportsDirectStream").jsonPrimitive.boolean
                    )
                )
                else -> error("Unknown operation $operation")
            }
            assertEquals(
                case.getValue("expected"),
                JsonObject(mapOf(actual.first to JsonPrimitive(actual.second))),
                case.getValue("id").jsonPrimitive.content
            )
        }
    }

    private fun stream(input: JsonObject) = MediaStream(
        type = MediaStreamType.Video,
        codec = input.text("codec"),
        videoRangeType = input.text("videoRangeType")?.let(VideoRangeType::valueOf),
        colorTransfer = input.text("colorTransfer"),
        dvProfile = input.text("dvProfile")?.toInt(),
        dvBlSignalCompatibilityId = input.text("dvBlSignalCompatibilityId")?.toInt(),
        bitDepth = input.text("bitDepth")?.toInt(),
        width = input.text("width")?.toInt(),
        height = input.text("height")?.toInt()
    )

    private fun device(input: JsonObject): DeviceCapabilities {
        val decoder = input.getValue("decoder").jsonObject
        return CapabilityFixtures.projector.copy(
            videoDecoders = listOf(
                VideoDecoder(
                    codec = VideoCodec.HEVC,
                    profiles = setOf("Main", "Main 10"),
                    maxLevel = CodecLevel(5, 1),
                    maxWidth = decoder.getValue("maxWidth").jsonPrimitive.int,
                    maxHeight = decoder.getValue("maxHeight").jsonPrimitive.int,
                    maxFrameRate = 60.0,
                    maxBitDepth = decoder.getValue("maxBitDepth").jsonPrimitive.int,
                    hdrFormats = formats(decoder.getValue("hdrFormats").jsonArray),
                    hardware = decoder.getValue("hardware").jsonPrimitive.boolean
                )
            ),
            display = CapabilityFixtures.projector.display.copy(hdrFormats = formats(input.getValue("display").jsonArray))
        )
    }

    private fun formats(input: JsonArray) = input.map { HdrFormat.valueOf(it.jsonPrimitive.content) }.toSet()

    private fun JsonObject.text(name: String) = getValue(name).takeUnless { it is JsonNull }?.jsonPrimitive?.content
}
