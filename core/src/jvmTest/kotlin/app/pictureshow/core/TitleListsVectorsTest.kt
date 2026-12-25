/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/** Executes spec/vectors/title-lists.json: the season page's episode, Next up's repeats, and playlist and collection rules. */
class TitleListsVectorsTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test fun everyTitleListFollowsItsRule() {
        val text = requireNotNull(javaClass.classLoader.getResourceAsStream("parity-vectors/title-lists.json"))
            .bufferedReader().use { it.readText() }
        for (element in Json.parseToJsonElement(text).jsonObject.getValue("cases").jsonArray) {
            val case = element.jsonObject
            val actual = execute(case.getValue("operation").jsonPrimitive.content, case.getValue("input").jsonObject)
            assertEquals(case.getValue("expected"), actual, case.getValue("id").jsonPrimitive.content)
        }
    }

    private fun JsonObject.items(name: String): List<MediaItem> = json.decodeFromJsonElement(getValue(name))
    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.contentOrNull
    private fun JsonObject.number(name: String) = getValue(name).jsonPrimitive.int
    private fun ids(items: List<MediaItem>) = JsonArray(items.map { JsonPrimitive(it.id) })

    private fun execute(operation: String, input: JsonObject): JsonElement = when (operation) {
        "season-page-episode" -> JsonPrimitive(
            seasonPageEpisode(
                json.decodeFromJsonElement<MediaItem>(input.getValue("season")),
                input.items("episodes"),
                input.text("shown"),
                input["nextUp"]?.jsonArray?.map { json.decodeFromJsonElement<MediaItem>(it) }.orEmpty()
            )?.id
        )
        "show-page-episode" -> JsonPrimitive(
            showPageEpisode(
                json.decodeFromJsonElement<MediaItem>(input.getValue("title")),
                input["season"]?.let { json.decodeFromJsonElement<MediaItem>(it) },
                input.items("episodes"),
                input.text("shown"),
                input.items("nextUp")
            )?.id
        )
        "series-next-up" -> input.items("nextUp").let { next ->
            ids(seriesNextUp(next, next.firstOrNull { it.id == input.text("playing") }))
        }
        "next-up-beside-resume" -> ids(nextUpBesideResume(input.items("resume"), input.items("nextUp")))
        "collection-rows" -> JsonArray(
            collectionRows(input.items("items")).map { row ->
                buildJsonObject {
                    put("title", row.title)
                    put("ids", ids(row.items))
                }
            }
        )
        "list-queue" -> ids(listQueue(input.items("items"), input.number("from")))
        "list-read" -> kotlinx.coroutines.runBlocking {
            val pages = input.getValue("pages").jsonObject.mapValues { it.value.jsonArray.toMutableList() }
            val asked = mutableListOf<Int>()
            val reader = ListReader(input.items("titles")) { title, offset ->
                asked += offset
                (pages.getValue(title.id).removeAt(0) as? JsonObject)?.let { ItemPage(it.items("items"), it.number("total")) }
            }
            var read = reader.read(300)
            val again = (input["again"] as? JsonPrimitive)?.int
            repeat(again ?: 0) { read = reader.read(300) }
            buildJsonObject {
                put("ids", ids(read))
                put("failed", reader.failed)
                if (again != null) put("asked", JsonArray(asked.map { JsonPrimitive(it) }))
            }
        }
        "list-place" -> JsonPrimitive(
            listPlace(
                input.getValue("queue").jsonArray.map { it.jsonPrimitive.content },
                input.number("at"),
                requireNotNull(input.text("playing"))
            )
        )
        "list-count" -> JsonPrimitive(listCountLabel(input.items("items"), input.number("total")))
        "list-length" -> JsonPrimitive(listLengthLabel(input.getValue("ticks").jsonPrimitive.long))
        else -> error("Unhandled title-lists operation $operation")
    }
}
