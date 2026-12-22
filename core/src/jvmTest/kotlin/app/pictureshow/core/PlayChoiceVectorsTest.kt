/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.PlayChoice
import app.pictureshow.core.playback.PlayChoices
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/** PLAY-65: the version, audio and subtitles picked before playing (spec/features/player.md). */
class PlayChoiceVectorsTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test fun everyChoiceFollowsItsRule() {
        val text = requireNotNull(javaClass.classLoader.getResourceAsStream("parity-vectors/play-choice.json"))
            .bufferedReader().use { it.readText() }
        for (element in Json.parseToJsonElement(text).jsonObject.getValue("cases").jsonArray) {
            val case = element.jsonObject
            val actual = execute(case.getValue("operation").jsonPrimitive.content, case.getValue("input").jsonObject)
            assertEquals(case.getValue("expected"), actual, case.getValue("id").jsonPrimitive.content)
        }
    }

    private fun source(element: JsonElement) = json.decodeFromJsonElement<MediaSourceInfo>(element)
    private fun user(element: JsonElement) = json.decodeFromJsonElement<ItemUserData>(element)

    private fun execute(operation: String, input: JsonObject): JsonElement {
        val sources = input["sources"]?.jsonArray?.map(::source).orEmpty()
        fun picked(from: List<MediaSourceInfo>): PlayChoice {
            val pick = input.getValue("pick").jsonObject
            fun number(key: String) = pick.getValue(key).jsonPrimitive.intOrNull
            return PlayChoices.of(
                from.first { it.id == pick.getValue("source").jsonPrimitive.content },
                number("audio"),
                number("subtitle")
            )
        }
        return when (operation) {
            "offered" -> JsonPrimitive(PlayChoices.offered(sources))
            "line" -> JsonPrimitive(PlayChoices.line(picked(sources), sources) { it })
            "resolve" -> shown(
                PlayChoices.resolve(picked(listOf(source(input.getValue("was")))), input.getValue("now").jsonArray.map(::source))
            )
            "on-version" -> {
                val from = picked(sources)
                shown(
                    PlayChoices.onVersion(
                        from,
                        sources.first { it.id == from.sourceId },
                        sources.first { it.id == input.getValue("to").jsonPrimitive.content },
                        "eng"
                    )
                )
            }
            "choosable" -> JsonArray(PlayChoices.choosable(sources).map { JsonPrimitive(it.id) })
            "pick" -> {
                val from = marked(picked(sources), input)
                val file = sources.first { it.id == from.sourceId }
                val key = input.getValue("key").jsonPrimitive.content
                val next = when (input.getValue("row").jsonPrimitive.content) {
                    "version" -> PlayChoices.onVersion(from, file, sources.first { it.id == key }, "eng")
                    "audio" -> PlayChoices.onAudio(from, file, key.toInt())
                    else -> PlayChoices.onSubtitle(from, file, key.toInt())
                }
                JsonObject(shown(next).jsonObject + ("picked" to marks(next)) + ("handed" to handed(next)))
            }
            "handed" -> handed(marked(picked(sources), input))
            "saved" -> marks(json.decodeFromJsonElement<PlayChoice>(input.getValue("saved")))
            "start" -> JsonPrimitive(
                PlayChoices.start(
                    input.getValue("page").jsonPrimitive.long,
                    input.getValue("title").takeUnless { it is JsonNull }?.let(::user),
                    input.getValue("version").takeUnless { it is JsonNull }?.let(::user)
                )
            )
            "position" -> JsonPrimitive(PlayChoices.position(user(input.getValue("title")), user(input.getValue("version"))))
            else -> error("Unhandled play-choice operation $operation")
        }
    }

    private fun marked(choice: PlayChoice, input: JsonObject): PlayChoice {
        val picked = input.getValue("picked").jsonObject
        fun mark(row: String) = picked.getValue(row).jsonPrimitive.boolean
        return choice.copy(versionPicked = mark("version"), audioPicked = mark("audio"), subtitlePicked = mark("subtitle"))
    }

    private fun marks(choice: PlayChoice) = buildJsonObject {
        put("version", choice.versionPicked)
        put("audio", choice.audioPicked)
        put("subtitle", choice.subtitlePicked)
    }

    private fun handed(choice: PlayChoice) = buildJsonObject {
        val rows = PlayChoices.picked(choice)
        put("source", rows.sourceId)
        put("audio", rows.audioIndex)
        put("subtitle", rows.subtitleIndex)
    }

    private fun shown(choice: PlayChoice?): JsonElement = choice?.let {
        buildJsonObject {
            put("source", it.sourceId)
            put("audio", it.audioIndex)
            put("subtitle", it.subtitleIndex)
        }
    } ?: JsonNull
}
