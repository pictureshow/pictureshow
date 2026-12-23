/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.float
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** CAT-02a and BROWSE-08 (`browse-cards.json`). Web, Apple and desktop owe them. */
class BrowseCardsVectorsTest {
    private val wire = Json { ignoreUnknownKeys = true }

    private fun value(operation: String, input: JsonObject): JsonElement {
        fun item() = wire.decodeFromJsonElement<MediaItem>(input.getValue("item"))
        return when (operation) {
            "card-badge" -> buildJsonObject {
                when (val badge = cardBadge(item())) {
                    null -> put("badge", JsonNull)
                    CardBadge.Watched -> put("badge", "watched")
                    is CardBadge.Unplayed -> {
                        put("badge", "unplayed")
                        put("label", badge.label)
                    }
                    is CardBadge.Titles -> {
                        put("badge", "titles")
                        put("label", badge.label)
                    }
                }
            }

            "card-progress" -> buildJsonObject {
                put("progress", cardProgress(item(), input["override"]?.jsonPrimitive?.floatOrNull)?.let(::JsonPrimitive) ?: JsonNull)
            }

            "episode-code" -> buildJsonObject { put("code", episodeCode(item())?.let(::JsonPrimitive) ?: JsonNull) }
            "card-caption" -> buildJsonObject { put("caption", cardCaption(item())?.let(::JsonPrimitive) ?: JsonNull) }

            "library-tabs" -> buildJsonObject {
                val tabs = libraryTabs(
                    input["collectionType"]?.jsonPrimitive?.takeIf { it !is JsonNull }?.content,
                    input["collections"]?.jsonPrimitive?.intOrNull,
                    input["genres"]?.jsonPrimitive?.intOrNull
                )
                put("tabs", JsonArray(tabs.map { JsonPrimitive(it.label) }))
            }

            "library-rail-icon" -> buildJsonObject {
                val icon = libraryRailIconKind(
                    input["collectionType"]?.jsonPrimitive?.takeIf { it !is JsonNull }?.content,
                    input["name"]?.jsonPrimitive?.takeIf { it !is JsonNull }?.content
                )
                put("icon", icon)
            }

            "music-landing-request" -> buildJsonObject {
                val lib = input.getValue("library").jsonPrimitive.content
                val req = when (input.getValue("shelf").jsonPrimitive.content) {
                    "recently-added" -> app.pictureshow.core.music.musicRecentlyAddedRequest(lib)
                    "recently-played" -> app.pictureshow.core.music.musicRecentlyPlayedRequest(lib)
                    "recently-released" -> app.pictureshow.core.music.musicRecentlyReleasedRequest(lib)
                    else -> error("Unknown music landing shelf")
                }
                put("path", req.path)
                put("sortBy", req.parameters.getValue("sortBy"))
                put("sortOrder", req.parameters.getValue("sortOrder"))
                put("includeItemTypes", req.parameters.getValue("includeItemTypes"))
            }

            "library-tab-count" -> buildJsonObject {
                val count = libraryTabCount(
                    input.getValue("heldAny").jsonPrimitive.boolean,
                    input.getValue("total").jsonPrimitive.int,
                    input.getValue("settled").jsonPrimitive.boolean
                )
                put("count", count?.let(::JsonPrimitive) ?: JsonNull)
            }

            "playlist-collage" -> buildJsonObject {
                put("needsCollage", playlistNeedsCollage(item()))
                val children = wire.decodeFromJsonElement<List<MediaItem>>(input.getValue("children"))
                put("tiles", JsonArray(playlistCollage(children).map { JsonPrimitive("${it.itemId}/${it.type}/${it.tag}") }))
            }

            "library-art" -> buildJsonObject {
                val query = libraryArtQuery(item())
                put("types", query?.includeItemTypes?.let(::JsonPrimitive) ?: JsonNull)
                put("sortBy", query?.sortBy?.let(::JsonPrimitive) ?: JsonNull)
                val titles = wire.decodeFromJsonElement<List<MediaItem>>(input.getValue("titles"))
                put("tiles", JsonArray(libraryArt(titles).map { JsonPrimitive("${it.itemId}/${it.type}/${it.tag}") }))
            }

            "letter-rail-shown" -> buildJsonObject {
                put(
                    "shown",
                    letterRailShown(
                        input.getValue("sortBy").jsonPrimitive.content,
                        input.getValue("available").jsonArray.map { it.jsonPrimitive.content },
                        input["total"]?.jsonPrimitive?.content?.toInt()
                    )
                )
            }

            "resume-trickplay" -> {
                val target = resumeTrickplayTarget(item(), input["preferredWidth"]?.jsonPrimitive?.intOrNull ?: 320)
                if (target == null) {
                    buildJsonObject { put("target", JsonNull) }
                } else {
                    buildJsonObject {
                        put("sourceId", target.sourceId)
                        put("width", target.tile.info.width)
                        put("sheet", target.tile.sheet)
                        put("column", target.tile.column)
                        put("row", target.tile.row)
                        put("positionMs", target.positionMs)
                    }
                }
            }

            else -> error("Unknown operation $operation")
        }
    }

    @Test fun vectors() {
        val text = requireNotNull(javaClass.classLoader.getResourceAsStream("grid-vectors/browse-cards.json"))
            .bufferedReader().use { it.readText() }
        val cases = Json.parseToJsonElement(text).jsonObject.getValue("cases").jsonArray
        assertTrue(cases.isNotEmpty())
        for (case in cases.map { it.jsonObject }) {
            val id = case.getValue("id").jsonPrimitive.content
            val operation = case.getValue("operation").jsonPrimitive.content
            val expected = case.getValue("expected").jsonObject
            val actual = value(operation, case.getValue("input").jsonObject).jsonObject
            if (operation == "card-progress" && expected["progress"] !is JsonNull) {
                val want = expected.getValue("progress").jsonPrimitive.float
                val got = actual["progress"]?.jsonPrimitive?.floatOrNull
                assertTrue(got != null && abs(got - want) < 1e-6f, "$id: $got")
            } else {
                assertEquals(expected, actual, id)
            }
        }
    }

    /** The rail's letters are computed once per name list; a large library must not make it quadratic. */
    @Test fun aLargeLibrarysLettersStayLinear() {
        val names = List(20_000) { "${('A' + it % 26)}title $it" }
        assertEquals(26, letterJump(names, "").available.size)
        assertEquals(1, letterJump(names, "B").index)
    }
}
