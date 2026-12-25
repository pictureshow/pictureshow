/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.test.Test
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
import kotlinx.serialization.json.put

/** Executes spec/vectors/detail-family.json: series years and network, person facts, filmography, trailers, chapters. */
class DetailFamilyVectorsTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun text(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

    @Test fun vectors() {
        val source = requireNotNull(javaClass.classLoader.getResourceAsStream("parity-vectors/detail-family.json"))
            .bufferedReader().use { it.readText() }
        val cases = Json.parseToJsonElement(source).jsonObject.getValue("cases").jsonArray
        assertTrue(cases.isNotEmpty())
        val failures = mutableListOf<String>()
        for (case in cases.map { it.jsonObject }) {
            val id = case.getValue("id").jsonPrimitive.content
            val input = case.getValue("input").jsonObject
            fun item(key: String = "item") = json.decodeFromJsonElement<MediaItem>(input.getValue(key))
            val actual: JsonElement = when (val operation = case.getValue("operation").jsonPrimitive.content) {
                "series-years" -> text(seriesYears(item()))
                "series-network" -> text(seriesNetwork(item()))
                "person-facts" -> text(personFacts(item(), input.getValue("today").jsonPrimitive.content))
                "trailer-thumbnail" -> text(trailerThumbnailUrl(input.getValue("url").jsonPrimitive.content))
                "air-date" -> text(airDateLabel(item()))
                "chapter-cards" -> JsonArray(
                    chapterCards(json.decodeFromJsonElement<List<Chapter>>(input.getValue("chapters"))).map {
                        buildJsonObject {
                            put("index", it.index)
                            put("name", it.name)
                            put("start", it.start)
                        }
                    }
                )
                "filmography-rows" -> JsonArray(
                    filmographyRows(json.decodeFromJsonElement<List<MediaItem>>(input.getValue("items"))).map { (title, items, captions) ->
                        buildJsonObject {
                            put("title", title)
                            put("ids", JsonArray(items.map { JsonPrimitive(it.id) }))
                            if (captions.isNotEmpty()) put("captions", JsonObject(captions.mapValues { JsonPrimitive(it.value) }))
                            val art = items.mapNotNull { item -> item.imageTags["Primary"]?.let { item.id to JsonPrimitive(it) } }.toMap()
                            if (art.isNotEmpty()) put("art", JsonObject(art))
                        }
                    }
                )
                "server-text" -> text(decodeServerText(input.getValue("text").jsonPrimitive.content))
                "server-text-item" -> item().let { decoded ->
                    buildJsonObject {
                        put("name", decoded.name)
                        put("overview", decoded.overview)
                        put("taglines", JsonArray(decoded.taglines.map(::JsonPrimitive)))
                        put("people", JsonArray(decoded.people.map { JsonPrimitive("${it.name} / ${it.role}") }))
                    }
                }
                "episode-marker" -> text(episodeMarker(item()))
                "episode-title" -> text(episodeTitle(item()))
                "season-title" -> text(seasonTitle(item()))
                "numbered-episode-title" -> text(numberedEpisodeTitle(item()))
                "catalog-announcement" -> text(catalogAnnouncement(item()))
                "card-caption" -> text(cardCaption(item()))
                "next-caption" -> text(nextCaption(item()))
                "home-card-subtitle" -> text(homeCardSubtitle(item(), null, null))
                "detail-play-label" -> {
                    val playItem = input["playItem"]?.takeUnless { it is JsonNull }?.let { json.decodeFromJsonElement<MediaItem>(it) }
                    JsonPrimitive(detailPlayLabel(item(), playItem))
                }
                "detail-primary-label" -> {
                    val playItem = input["playItem"]?.takeUnless { it is JsonNull }?.let { json.decodeFromJsonElement<MediaItem>(it) }
                    JsonPrimitive(detailPrimaryLabel(item(), playItem))
                }
                "chapter-art-source" -> JsonPrimitive(
                    chapterArtSource(item(), input.getValue("chapterIndex").jsonPrimitive.content.toInt()).name
                )
                "player-strip" -> text(
                    playerStrip(
                        item(),
                        List(input.getValue("chapters").jsonPrimitive.content.toInt()) { Chapter(it * 10_000_000L) },
                        input.getValue("alone").jsonPrimitive.content.toBoolean(),
                        input["inList"]?.jsonPrimitive?.content.toBoolean()
                    )?.name
                )
                "chapter-row-times-only" -> JsonPrimitive(chapterRowTimesOnly(item()))
                "person-credit" -> text(personCredit(json.decodeFromJsonElement<MediaPerson>(input.getValue("person"))))
                "chapter-fallback-backdrop" -> chapterFallbackBackdrop(item())?.let { ref ->
                    buildJsonObject {
                        put("itemId", ref.itemId)
                        put("type", ref.type)
                        put("tag", ref.tag)
                    }
                } ?: JsonNull
                else -> error("$id: unknown operation $operation")
            }
            if (case.getValue("expected") != actual) failures += "$id => $actual"
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }
}
