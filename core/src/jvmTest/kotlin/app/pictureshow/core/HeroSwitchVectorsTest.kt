/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/** Executes spec/vectors/hero-switch.json: HOME-29, a TV hero that changes as one unit. */
class HeroSwitchVectorsTest {
    private val wire = Json { ignoreUnknownKeys = true }

    private fun ref(value: ImageRef): JsonElement = buildJsonObject {
        put("itemId", value.itemId)
        put("type", value.type)
        put("tag", value.tag)
    }

    @Test fun vectors() {
        val source = requireNotNull(javaClass.classLoader.getResourceAsStream("parity-vectors/hero-switch.json"))
            .bufferedReader().use { it.readText() }
        val root = Json.parseToJsonElement(source).jsonObject
        val items = root.getValue("items").jsonObject.mapValues { wire.decodeFromJsonElement<MediaItem>(it.value) }
        val cases = root.getValue("cases").jsonArray
        assertTrue(cases.isNotEmpty())
        for (case in cases.map { it.jsonObject }) {
            val id = case.getValue("id").jsonPrimitive.content
            assertEquals("hero-switch", case.getValue("operation").jsonPrimitive.content, id)
            val steps = case.getValue("input").jsonObject.getValue("steps").jsonArray.map { it.jsonObject }
            val expected = case.getValue("expected").jsonObject.getValue("steps").jsonArray
            assertEquals(steps.size, expected.size, id)
            var state = HeroSwitch()
            steps.forEachIndexed { index, step ->
                val now = step.getValue("at").jsonPrimitive.long
                state = when {
                    "focus" in step -> state.focus(items.getValue(step.getValue("focus").jsonPrimitive.content), now)
                    "art" in step -> step.getValue("art").jsonObject.let {
                        val art = ImageRef(
                            it.getValue("itemId").jsonPrimitive.content,
                            it.getValue("type").jsonPrimitive.content,
                            it.getValue("tag").jsonPrimitive.content
                        )
                        state.artSettled(art, now)
                    }
                    else -> state.tick(now)
                }
                val actual = buildJsonObject {
                    put("shown", state.shown?.id?.let(::JsonPrimitive) ?: JsonNull)
                    put("pending", state.pending?.id?.let(::JsonPrimitive) ?: JsonNull)
                    put("wanted", JsonArray(state.wantedArt(now).map(::ref)))
                    put("wake", state.nextWakeMillis(now)?.let(::JsonPrimitive) ?: JsonNull)
                }
                assertEquals(normalize(expected[index]), normalize(actual), "$id step $index")
            }
        }
    }

    private fun normalize(value: JsonElement): JsonElement = when (value) {
        is JsonObject -> JsonObject(value.mapValues { normalize(it.value) })
        is JsonArray -> JsonArray(value.map(::normalize))
        is JsonPrimitive -> {
            val number = if (value.isString) null else value.content.toDoubleOrNull()
            if (number != null) JsonPrimitive(number) else value
        }
        JsonNull -> value
    }
}
