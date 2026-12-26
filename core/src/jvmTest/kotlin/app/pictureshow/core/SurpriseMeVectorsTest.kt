/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** BROWSE-13 (`surprise-me.json`). */
class SurpriseMeVectorsTest {
    @Test fun surpriseMe() {
        val file = generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
            .map { File(it, "spec/vectors/surprise-me.json") }.first { it.isFile }
        val cases = Json.parseToJsonElement(file.readText()).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
        assertEquals(4, cases.size)
        cases.forEach { case ->
            val filters = Json.decodeFromJsonElement<LibraryFilters>(case.getValue("input").jsonObject.getValue("filters"))
            val shown = BrowseQuery("library", "Movie", true, "DateCreated", descending = true, startIndex = 60, filters = filters)
            val asked = surpriseQueries(shown)
            val id = case.getValue("id").jsonPrimitive.content
            assertEquals(
                case.getValue("expected").jsonObject.getValue("watchStates").jsonArray.map { it.jsonPrimitive.content },
                asked.map {
                    when {
                        it.filters.unwatched -> "unwatched"
                        it.filters.watched -> "watched"
                        it.filters.inProgress -> "in-progress"
                        else -> "any"
                    }
                },
                id
            )
            asked.forEach {
                val plain = it.copy(filters = it.filters.copy(unwatched = filters.unwatched))
                assertEquals(shown.copy(sortBy = "Random", descending = false, startIndex = 0, limit = 1), plain, id)
            }
        }
    }
}
