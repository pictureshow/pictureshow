/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.PlaybackJson
import app.pictureshow.core.playback.detailMediaFacts
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Executes spec/vectors/detail-facts.json: CAT-05a/05b Detail file facts, credits, tagline and Resume progress. */
class DetailFactsVectorsTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun summary(value: TrackSummary?): JsonElement = value?.let {
        buildJsonObject {
            put("label", it.label)
            put("others", it.others)
            put("text", it.text)
        }
    } ?: JsonNull

    @Test fun vectors() {
        val source = requireNotNull(javaClass.classLoader.getResourceAsStream("parity-vectors/detail-facts.json"))
            .bufferedReader().use { it.readText() }
        val cases = Json.parseToJsonElement(source).jsonObject.getValue("cases").jsonArray
        assertTrue(cases.isNotEmpty())
        val failures = mutableListOf<String>()
        for (case in cases.map { it.jsonObject }) {
            val id = case.getValue("id").jsonPrimitive.content
            val input = case.getValue("input").jsonObject
            val actual: JsonElement = when (val operation = case.getValue("operation").jsonPrimitive.content) {
                "detail-media-facts" -> {
                    val media = input.getValue("source").takeUnless { it is JsonNull }
                        ?.let { PlaybackJson.decodeFromJsonElement<MediaSourceInfo>(it) }
                    val facts = detailMediaFacts(
                        media,
                        input.getValue("preferredLanguage").jsonPrimitive.content,
                        // PLAY-10: the system-captions language, absent while the TV's captions are off.
                        input["captionLanguage"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content
                    )
                    buildJsonObject {
                        put("badges", JsonArray(facts.badges.map(::JsonPrimitive)))
                        put("audio", summary(facts.audio))
                        put("subtitle", summary(facts.subtitle))
                        put("spoken", detailMediaFactsSpoken(facts))
                    }
                }
                "detail-credits" -> JsonPrimitive(
                    detailCreditsLine(json.decodeFromJsonElement<List<MediaPerson>>(input.getValue("people")))
                )
                "detail-credits-choices" -> JsonArray(
                    detailCreditsChoices(json.decodeFromJsonElement<List<MediaPerson>>(input.getValue("people"))).map(::JsonPrimitive)
                )
                "detail-tagline" -> JsonPrimitive(
                    detailTagline(MediaItem(id = "t", taglines = input.getValue("taglines").jsonArray.map { it.jsonPrimitive.content }))
                )
                "resume-progress" -> resumeProgress(json.decodeFromJsonElement<MediaItem>(input.getValue("item")))?.let {
                    buildJsonObject {
                        // Three decimals keep the comparison exact across float formatting on every platform.
                        put("fraction", kotlin.math.round(it.fraction * 1000) / 1000.0)
                        put("remaining", it.remaining)
                    }
                } ?: JsonNull
                else -> error("$id: unknown operation $operation")
            }
            if (case.getValue("expected") != actual) failures += "$id => $actual"
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }
}
