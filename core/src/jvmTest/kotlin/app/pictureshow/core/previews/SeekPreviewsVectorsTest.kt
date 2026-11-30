/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.previews

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Executes spec/vectors/seek-previews.json: SET-24 mode, upgrade options, eligibility, progress and pace. */
class SeekPreviewsVectorsTest {
    @Test fun seekPreviewRulesMatchPortableVectors() {
        val text = requireNotNull(javaClass.classLoader.getResourceAsStream("parity-vectors/seek-previews.json"))
            .bufferedReader().use { it.readText() }
        val document = Json.parseToJsonElement(text).jsonObject
        assertEquals("seek-previews", document.getValue("suite").jsonPrimitive.content)
        val cases = document.getValue("cases").jsonArray
        assertTrue(cases.size >= 40)
        for (element in cases) {
            val case = element.jsonObject
            val input = case.getValue("input").jsonObject
            val actual: JsonElement = when (case.getValue("operation").jsonPrimitive.content) {
                "library-kind" -> JsonPrimitive(SeekPreviewPolicy.isVideoLibrary(input["collectionType"]?.jsonPrimitive?.contentOrNull))
                "mode" -> JsonPrimitive(
                    SeekPreviewPolicy.mode(
                        options(input),
                        input.getValue("libraries").jsonArray.map {
                            library(it.jsonObject)
                        }
                    ).name
                )
                "options-for" -> encode(
                    SeekPreviewPolicy.optionsFor(
                        SeekPreviewMode.valueOf(input.getValue("target").jsonPrimitive.content),
                        options(input),
                        SeekPreviewMode.valueOf(input.getValue("currentMode").jsonPrimitive.content)
                    )
                )
                "eligible" -> JsonPrimitive(
                    SeekPreviewPolicy.eligible(item(input.getValue("item").jsonObject), input.getValue("intervalMs").jsonPrimitive.int)
                )
                "progress" -> SeekPreviewPolicy.progress(
                    input.getValue("items").jsonArray.map { item(it.jsonObject) },
                    options(input),
                    SeekPreviewMode.valueOf(input.getValue("mode").jsonPrimitive.content)
                ).let {
                    buildJsonObject {
                        put("eligible", it.eligible)
                        put("made", it.made)
                        put("exact", it.exact)
                    }
                }
                "percent" -> SeekPreviewPolicy.percent(input.getValue("done").jsonPrimitive.int, input.getValue("total").jsonPrimitive.int)
                    ?.let(::JsonPrimitive) ?: JsonNull
                "days-left" -> SeekPreviewPolicy.daysLeft(
                    snapshot(input["earlier"]),
                    snapshot(input["now"])!!,
                    input.getValue("remaining").jsonPrimitive.int
                )?.let(::JsonPrimitive) ?: JsonNull
                "kept-snapshot" -> SeekPreviewPolicy.keptSnapshot(
                    snapshot(input["stored"]),
                    input["storedMode"]?.jsonPrimitive?.contentOrNull?.let(SeekPreviewMode::valueOf),
                    SeekPreviewMode.valueOf(input.getValue("mode").jsonPrimitive.content),
                    snapshot(input["now"])!!
                ).let {
                    buildJsonObject {
                        put("epochMs", it.epochMs)
                        put("done", it.done)
                    }
                }
                else -> error("Unhandled seek-previews operation")
            }
            assertEquals(case.getValue("expected"), actual, case.getValue("id").jsonPrimitive.content)
        }
    }

    private fun grid(o: JsonObject) = PreviewGrid(o.getValue("tileWidth").jsonPrimitive.int, o.getValue("tileHeight").jsonPrimitive.int)

    private fun options(input: JsonObject): PreviewOptions {
        val o = input.getValue("options").jsonObject
        return PreviewOptions(
            o["keyframeOnly"]?.jsonPrimitive?.booleanOrNull,
            grid(o.getValue("grid").jsonObject),
            o.getValue("intervalMs").jsonPrimitive.int
        )
    }

    private fun encode(o: PreviewOptions) = buildJsonObject {
        put("keyframeOnly", o.keyframeOnly)
        put(
            "grid",
            buildJsonObject {
                put("tileWidth", o.grid.tileWidth)
                put("tileHeight", o.grid.tileHeight)
            }
        )
        put("intervalMs", o.intervalMs)
    }

    private fun library(o: JsonObject) = PreviewLibrary(
        o.getValue("id").jsonPrimitive.content,
        o.getValue("name").jsonPrimitive.content,
        o["collectionType"]?.jsonPrimitive?.contentOrNull,
        o.getValue("enabled").jsonPrimitive.booleanOrNull == true
    )

    private fun item(o: JsonObject) = PreviewItem(
        o["runTimeTicks"]?.jsonPrimitive?.longOrNull,
        o["videoType"]?.jsonPrimitive?.contentOrNull,
        o.getValue("grids").jsonArray.map { grid(it.jsonObject) }
    )

    private fun snapshot(e: JsonElement?): PreviewSnapshot? =
        (e as? JsonObject)?.let { PreviewSnapshot(it.getValue("epochMs").jsonPrimitive.long, it.getValue("done").jsonPrimitive.int) }
}
