/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Executes spec/vectors/personal-discovery.json: HOME-15 personal rows, Search suggestions, Music Recommended. */
class PersonalDiscoveryVectorsTest {
    private val wire = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    @Test fun vectors() {
        val source = requireNotNull(javaClass.classLoader.getResourceAsStream("parity-vectors/personal-discovery.json"))
        val cases = Json.parseToJsonElement(source.bufferedReader().readText()).jsonObject.getValue("cases").jsonArray
        assertTrue(cases.isNotEmpty())
        for (case in cases.map { it.jsonObject }) {
            val id = case.getValue("id").jsonPrimitive.content
            val input = case.getValue("input").jsonObject
            val actual = when (val op = case.getValue("operation").jsonPrimitive.content) {
                "home-row-visible" -> JsonPrimitive(
                    isHomeRowVisible(
                        input.getValue("key").jsonPrimitive.content,
                        wire.decodeFromJsonElement<HomePreferences>(input.getValue("preferences"))
                    )
                )

                "toggle-home-row" -> {
                    val key = input.getValue("key").jsonPrimitive.content
                    val updated = toggleHomeRowVisibility(
                        wire.decodeFromJsonElement<HomePreferences>(input.getValue("preferences")),
                        key
                    )
                    buildJsonObject {
                        put("visible", isHomeRowVisible(key, updated))
                        put("optionalRows", Json.encodeToJsonElement(updated.optionalRows.sorted()))
                        put("hidden", Json.encodeToJsonElement(updated.hidden.sorted()))
                    }
                }

                "movie-recommendation-title" -> JsonPrimitive(
                    movieRecommendationTitle(
                        input.getValue("type").jsonPrimitive.content,
                        input["baseline"]?.jsonPrimitive?.contentOrNull
                    )
                )

                "movie-recommendation-rows" -> {
                    val recs = wire.decodeFromJsonElement<List<MovieRecommendation>>(input.getValue("recommendations"))
                    val rows = movieRecommendationRows(
                        recs,
                        maxRows = input["maxRows"]?.jsonPrimitive?.int ?: 2,
                        maxItems = input["maxItems"]?.jsonPrimitive?.int ?: 12
                    )
                    buildJsonArray {
                        rows.forEach { row ->
                            add(
                                buildJsonObject {
                                    put("key", row.key)
                                    put("title", row.title)
                                    put("ids", Json.encodeToJsonElement(row.items.map(MediaItem::id)))
                                }
                            )
                        }
                    }
                }

                "top-genres" -> Json.encodeToJsonElement(
                    topGenresFromHistory(
                        wire.decodeFromJsonElement<List<MediaItem>>(input.getValue("history")),
                        limit = input["limit"]?.jsonPrimitive?.int ?: 2
                    )
                )

                "unwatched-genre-picks" -> Json.encodeToJsonElement(
                    unwatchedGenrePicks(
                        wire.decodeFromJsonElement<List<MediaItem>>(input.getValue("items")),
                        excludeIds = input["excludeIds"]?.let { wire.decodeFromJsonElement<Set<String>>(it) }.orEmpty()
                    ).map(MediaItem::id)
                )

                "continue-series-ids" -> Json.encodeToJsonElement(
                    continueSeriesIds(
                        wire.decodeFromJsonElement<List<MediaItem>>(input.getValue("nextUp")),
                        wire.decodeFromJsonElement<List<MediaItem>>(input.getValue("playedEpisodes")),
                        wire.decodeFromJsonElement<List<MediaItem>>(input.getValue("resume")),
                        hiddenSeries = input["hiddenSeries"]?.let { wire.decodeFromJsonElement<Set<String>>(it) }.orEmpty()
                    )
                )

                "continue-series-items" -> {
                    val activeResume = input["activeResumeSeriesIds"]
                        ?.let { wire.decodeFromJsonElement<Set<String>>(it) }
                        .orEmpty()
                    Json.encodeToJsonElement(
                        continueSeriesItems(
                            wire.decodeFromJsonElement<List<MediaItem>>(input.getValue("series")),
                            activeResumeSeriesIds = activeResume
                        ).map(MediaItem::id)
                    )
                }

                "top-cast" -> {
                    val (people, captions, heroTitles) = topCastFromHistory(
                        wire.decodeFromJsonElement<List<MediaItem>>(input.getValue("history")),
                        limit = input["limit"]?.jsonPrimitive?.int ?: 16,
                        perTitle = input["perTitle"]?.jsonPrimitive?.int ?: 2
                    )
                    buildJsonArray {
                        people.forEach { person ->
                            add(
                                buildJsonObject {
                                    put("id", person.id)
                                    put("name", person.name)
                                    put("caption", captions[person.id] ?: "")
                                    put("hasImage", person.imageTags["Primary"]?.isNotBlank() == true)
                                    put("heroId", heroTitles[person.id]?.id ?: "")
                                }
                            )
                        }
                    }
                }

                "search-suggestions" -> Json.encodeToJsonElement(
                    searchSuggestionItems(
                        wire.decodeFromJsonElement<List<MediaItem>>(input.getValue("suggestions")),
                        wire.decodeFromJsonElement<List<MediaItem>>(input.getValue("popularUnwatched")),
                        wire.decodeFromJsonElement<List<MediaItem>>(input.getValue("nextUp"))
                    ).map(MediaItem::id)
                )

                "music-most-played-albums" -> Json.encodeToJsonElement(
                    musicMostPlayedAlbumIds(wire.decodeFromJsonElement<List<MediaItem>>(input.getValue("tracks")))
                )

                "music-most-played-artists" -> Json.encodeToJsonElement(
                    musicMostPlayedArtistIds(wire.decodeFromJsonElement<List<MediaItem>>(input.getValue("tracks")))
                )

                "music-instant-mix-seed" -> {
                    val seed = musicInstantMixSeed(
                        wire.decodeFromJsonElement<List<MediaItem>>(input.getValue("played")),
                        wire.decodeFromJsonElement<List<MediaItem>>(input.getValue("favorites")),
                        wire.decodeFromJsonElement<List<MediaItem>>(input.getValue("recentAlbums"))
                    )
                    seed?.id?.let(::JsonPrimitive) ?: JsonNull
                }

                else -> error("Unknown personal-discovery operation $op in $id")
            }
            assertEquals(case.getValue("expected"), actual, id)
        }
    }
}
