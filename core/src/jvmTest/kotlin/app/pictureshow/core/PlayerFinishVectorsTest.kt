/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import app.pictureshow.core.playback.DialogueBoost
import app.pictureshow.core.playback.DialogueBoostMode
import app.pictureshow.core.playback.DialogueBoostTuning
import app.pictureshow.core.playback.SleepTimer
import app.pictureshow.core.playback.SleepTimerChoice
import app.pictureshow.core.playback.dialogueBoostAvailability
import kotlin.math.roundToLong
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Executes spec/vectors/player-finish.json: PLAY-34 sleep timer, PLAY-35 dialogue boost and PLAY-18 next-advance rules. */
class PlayerFinishVectorsTest {
    @Test fun vectors() {
        val source = requireNotNull(javaClass.classLoader.getResourceAsStream("parity-vectors/player-finish.json"))
            .bufferedReader().use { it.readText() }
        val cases = Json.parseToJsonElement(source).jsonObject.getValue("cases").jsonArray
        assertTrue(cases.isNotEmpty())
        val failures = mutableListOf<String>()
        for (case in cases.map { it.jsonObject }) {
            val id = case.getValue("id").jsonPrimitive.content
            val input = case.getValue("input").jsonObject
            val actual: JsonElement = when (val operation = case.getValue("operation").jsonPrimitive.content) {
                "sleep-timer" -> {
                    var timer = SleepTimer()
                    JsonArray(
                        input.getValue("steps").jsonArray.map { raw ->
                            val step = raw.jsonObject
                            val at = step.getValue("at").jsonPrimitive.long
                            val item = step.getValue("item").jsonPrimitive.content
                            step["choose"]?.let { timer = timer.choose(SleepTimerChoice.valueOf(it.jsonPrimitive.content), at) }
                            if (step["wake"]?.jsonPrimitive?.boolean == true) timer = timer.wake()
                            val fired = timer.due(at, step["ended"]?.jsonPrimitive?.boolean == true)
                            if (fired) timer = timer.fire(item)
                            buildJsonObject {
                                put("fired", fired)
                                put("asleep", timer.asleep)
                                put("allowsAutomaticNext", timer.allowsAutomaticNext(item))
                                put("caption", timer.caption(at)?.let(::JsonPrimitive) ?: JsonNull)
                            }
                        }
                    )
                }

                "dialogue-boost-availability" -> JsonArray(
                    input.getValue("cases").jsonArray.map {
                        val c = it.jsonObject
                        JsonPrimitive(
                            dialogueBoostAvailability(
                                c.getValue("encodedAudio").jsonPrimitive.boolean,
                                c.getValue("engineSupports").jsonPrimitive.boolean
                            ).name
                        )
                    }
                )

                "dialogue-boost-compressor" -> {
                    val levels = input.getValue("levelsDb").jsonArray.map { it.jsonPrimitive.double }
                    buildJsonObject {
                        for (mode in listOf(DialogueBoostMode.Dialogue, DialogueBoostMode.Night)) {
                            val tuning = requireNotNull(DialogueBoostTuning.of(mode))
                            put(
                                mode.name,
                                buildJsonObject {
                                    putJsonArray("gainDb") {
                                        levels.forEach {
                                            add(JsonPrimitive((DialogueBoost.compressorGainDb(it, tuning) * 100).roundToLong() / 100.0))
                                        }
                                    }
                                    put("makeupDb", tuning.makeupDb)
                                }
                            )
                        }
                        put("ceilingDbtp", DialogueBoostTuning.CEILING_DBTP)
                    }
                }

                "next-advance" -> JsonPrimitive(
                    nextAdvanceCompletes(
                        input.getValue("positionMs").jsonPrimitive.long,
                        (input.getValue("triggerMs") as? JsonPrimitive)?.takeUnless { it is JsonNull }?.long,
                        input.getValue("ended").jsonPrimitive.boolean
                    )
                )

                else -> error("Unknown player-finish operation $operation in $id")
            }
            val expected = case.getValue("expected")
            if (actual != expected) failures += "$id: expected $expected, got $actual"
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }
}
