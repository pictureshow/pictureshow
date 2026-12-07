/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import app.pictureshow.core.playback.MediaStream
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.StreamDefaults
import app.pictureshow.core.playback.trackMenuRows
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Executes spec/vectors/track-lists.json: uniform audio/subtitle labels and subtitle ordering. */
class TrackListsVectorsTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test fun vectors() {
        val source = requireNotNull(javaClass.classLoader.getResourceAsStream("parity-vectors/track-lists.json"))
            .bufferedReader().use { it.readText() }
        val cases = Json.parseToJsonElement(source).jsonObject.getValue("cases").jsonArray
        assertTrue(cases.isNotEmpty())
        val failures = mutableListOf<String>()
        for (case in cases.map { it.jsonObject }) {
            val id = case.getValue("id").jsonPrimitive.content
            val input = case.getValue("input").jsonObject
            val actual: JsonElement = when (val operation = case.getValue("operation").jsonPrimitive.content) {
                "track-menu-rows" -> {
                    val type = MediaStreamType.valueOf(input.getValue("type").jsonPrimitive.content)
                    val streams = json.decodeFromJsonElement<List<MediaStream>>(input.getValue("streams"))
                    val preferred = input["preferredLanguages"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
                    JsonArray(
                        trackMenuRows(type, streams, preferred).map { (index, label) ->
                            buildJsonObject {
                                put("index", index)
                                put("label", label)
                            }
                        }
                    )
                }
                "language-preference-option" -> JsonPrimitive(
                    StreamDefaults.languagePreferenceOption(
                        input.getValue("saved").jsonPrimitive.content,
                        input.getValue("options").jsonArray.map { it.jsonPrimitive.content }
                    )
                )
                else -> error("Unknown track-lists operation $operation in $id")
            }
            val expected = case.getValue("expected")
            if (actual != expected) failures += "$id: expected $expected, got $actual"
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }
}
