/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class SearchPresentationVectorsTest {
    @Test fun vectors() {
        val text = requireNotNull(javaClass.classLoader.getResourceAsStream("grid-vectors/search-presentation.json"))
            .bufferedReader().use { it.readText() }
        val cases = Json.parseToJsonElement(text).jsonObject.getValue("cases").jsonArray
        assertTrue(cases.isNotEmpty())
        for (case in cases.map { it.jsonObject }) {
            val input = case.getValue("input").jsonObject
            fun items(key: String) = Json.decodeFromJsonElement<List<MediaItem>>(input.getValue(key))
            val actual = when (case.getValue("operation").jsonPrimitive.content) {
                "search-correction" -> correctedSearch(
                    input.getValue("query").jsonPrimitive.content,
                    input.getValue("titles").jsonArray.map { it.jsonPrimitive.content }
                )?.let { JsonPrimitive(it) } ?: JsonNull
                "search-duplicate-ids" -> JsonArray(searchDuplicateIds(items("items")).sorted().map { JsonPrimitive(it) })
                "search-library-name" -> searchLibraryName(items("ancestors"), items("libraries"))?.let { JsonPrimitive(it) } ?: JsonNull
                "search-group-order" -> JsonArray(
                    searchGroupOrder(
                        input.getValue("query").jsonPrimitive.content,
                        input.getValue("groups").jsonArray.map { group ->
                            SearchGroup(
                                group.jsonObject.getValue("type").jsonPrimitive.content,
                                group.jsonObject.getValue("names").jsonArray.map { it.jsonPrimitive.content }
                            )
                        }
                    ).map { JsonPrimitive(it) }
                )
                "voice-search-query" -> voiceSearchQuery(
                    input.getValue("results").jsonArray.map { it.jsonPrimitive.content }
                )?.let { JsonPrimitive(it) } ?: JsonNull
                else -> error("Unknown search operation")
            }
            assertEquals(case.getValue("expected"), actual, case.getValue("id").jsonPrimitive.content)
        }
    }
}
