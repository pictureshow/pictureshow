/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import app.pictureshow.core.playback.PlaybackPreferenceJson
import app.pictureshow.core.playback.PlaybackTuning
import app.pictureshow.core.playback.SeekSteps
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/** SET-25 and after: the settings every platform shares (spec/features/settings.md, "The nine groups"). */
class ViewerSettingsVectorsTest {
    @Test fun everyViewerSettingFollowsItsRule() {
        val text = requireNotNull(javaClass.classLoader.getResourceAsStream("parity-vectors/viewer-settings.json"))
            .bufferedReader().use { it.readText() }
        for (element in Json.parseToJsonElement(text).jsonObject.getValue("cases").jsonArray) {
            val case = element.jsonObject
            val actual = execute(case.getValue("operation").jsonPrimitive.content, case.getValue("input").jsonObject)
            assertEquals(case.getValue("expected"), actual, case.getValue("id").jsonPrimitive.content)
        }
    }

    private fun execute(operation: String, input: JsonObject): JsonElement {
        fun text(key: String) = input.getValue(key).jsonPrimitive.content
        fun long(key: String) = input.getValue(key).jsonPrimitive.long
        return when (operation) {
            "player-choices" -> PlaybackPreferenceJson.tuning(text("raw")).let { tuning ->
                buildJsonObject {
                    put("skipBackSeconds", tuning.skipBackSeconds)
                    put("skipForwardSeconds", tuning.skipForwardSeconds)
                    put("controlsSeconds", tuning.controlsSeconds?.let(::JsonPrimitive) ?: JsonNull)
                    put("arrows", tuning.arrows.name)
                    put("defaultSpeed", tuning.defaultSpeed)
                }
            }

            "held-step" -> JsonPrimitive(SeekSteps.heldStepMs(long("heldMs"), long("durationMs"), long("baseMs")))

            "controls-timeout" -> JsonPrimitive(
                PlaybackTuning(controlsSeconds = input.getValue("controlsSeconds").jsonPrimitive.intOrNull)
                    .controlsTimeoutMs(long("automaticMs"))
            )

            else -> error("Unhandled viewer-settings operation $operation")
        }
    }
}
