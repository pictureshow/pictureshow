/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import app.pictureshow.core.offline.offlineStartingCap
import app.pictureshow.core.playback.AudioCodec
import app.pictureshow.core.playback.AudioDecoder
import app.pictureshow.core.playback.AudioOutput
import app.pictureshow.core.playback.CodecLevel
import app.pictureshow.core.playback.CodecType
import app.pictureshow.core.playback.ConvertVideo
import app.pictureshow.core.playback.ConvertedFormat
import app.pictureshow.core.playback.DeviceCapabilities
import app.pictureshow.core.playback.DisplayCapabilities
import app.pictureshow.core.playback.DlnaProfileType
import app.pictureshow.core.playback.PlaybackClient
import app.pictureshow.core.playback.PlaybackPreferenceJson
import app.pictureshow.core.playback.PlaybackRequest
import app.pictureshow.core.playback.PlaybackSettings
import app.pictureshow.core.playback.PlaybackTuning
import app.pictureshow.core.playback.ProfileConditionValue
import app.pictureshow.core.playback.SeekSteps
import app.pictureshow.core.playback.VideoCodec
import app.pictureshow.core.playback.VideoDecoder
import app.pictureshow.core.playback.raisedSample
import kotlin.math.round
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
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

            "downloads-starting-limit" ->
                offlineStartingCap(input.getValue("storageBytes").jsonPrimitive.longOrNull)?.let(::JsonPrimitive) ?: JsonNull

            "discovered-server-label" -> JsonPrimitive(
                discoveredServerLabel(
                    Json.decodeFromJsonElement(input.getValue("server")),
                    Json.decodeFromJsonElement(input.getValue("all"))
                )
            )

            "server-choices" -> {
                val remembered = Json.decodeFromJsonElement<List<Server>>(input.getValue("remembered"))
                val choices = serverChoices(
                    remembered,
                    remembered.getOrNull(input.getValue("last").jsonPrimitive.intOrNull ?: -1),
                    Json.decodeFromJsonElement(input.getValue("discovered"))
                )
                buildJsonObject {
                    put("order", JsonArray((choices.used.map { it.url } + choices.found.map { it.address }).map(::JsonPrimitive)))
                    put("start", JsonPrimitive(choices.start))
                }
            }

            "held-step" -> JsonPrimitive(SeekSteps.heldStepMs(long("heldMs"), long("durationMs"), long("baseMs")))

            "controls-timeout" -> JsonPrimitive(
                PlaybackTuning(controlsSeconds = input.getValue("controlsSeconds").jsonPrimitive.intOrNull)
                    .controlsTimeoutMs(long("automaticMs"))
            )

            "settings-groups" -> JsonArray(
                settingsGroups(input.getValue("downloads").jsonPrimitive.boolean).map { JsonPrimitive(it.title) }
            )

            "next-up-query" -> buildJsonObject {
                NextUpRule(input.getValue("days").jsonPrimitive.intOrNull, input.getValue("rewatches").jsonPrimitive.boolean)
                    .parameters(Instant.parse(text("now"))).forEach { (key, value) -> put(key, value) }
            }

            "louder-sample" -> JsonPrimitive(
                round(raisedSample(text("sample").toFloat(), long("gainDb").toInt()) * 10_000.0) / 10_000
            )

            "conversion" -> conversion(input)

            "search-types" -> {
                val rows = input.getValue("titles").jsonArray.map { it.jsonPrimitive.content }.map { title ->
                    HomeRow(SearchKind.entries.find { it.title == title }?.name ?: title, title, emptyList())
                }
                buildJsonObject {
                    put("types", JsonArray(searchTypes(rows).map { JsonPrimitive(it.label) }))
                    put("rows", JsonArray(narrowedSearch(rows, SearchType.valueOf(text("chosen"))).map { JsonPrimitive(it.title) }))
                }
            }

            "library-filter-query" -> buildJsonObject {
                Json.decodeFromJsonElement<LibraryFilters>(input.getValue("filters"))
                    .parameters(input.getValue("shows").jsonPrimitive.boolean)
                    .forEach { (key, value) -> if (value != null) put(key, value) }
            }

            "watch-state" -> Json.encodeToJsonElement(
                Json.decodeFromJsonElement<LibraryFilters>(input.getValue("filters"))
                    .withWatchState(text("key"), input.getValue("on").jsonPrimitive.boolean)
            )

            "filter-languages" -> Json.encodeToJsonElement(
                filterLanguages(Json.decodeFromJsonElement<List<LanguageFacet>>(input.getValue("facets"))) { null }
            )

            else -> error("Unhandled viewer-settings operation $operation")
        }
    }

    /** A 4K screen that decodes H.264, HEVC and AV1 itself, asked for a video the way the choices say. */
    private fun conversion(input: JsonObject): JsonElement {
        fun flag(key: String) = input.getValue(key).jsonPrimitive.boolean
        fun text(key: String) = input.getValue(key).jsonPrimitive.content
        val device = DeviceCapabilities(
            "TV",
            listOf(VideoCodec.H264 to "High", VideoCodec.HEVC to "Main", VideoCodec.AV1 to "Main").map { (codec, profile) ->
                VideoDecoder(codec, setOf(profile), CodecLevel(5, 1), 3840, 2160, 60.0)
            },
            DisplayCapabilities(3840, 2160, 60.0),
            listOf(AudioDecoder(AudioCodec.AAC, 2)),
            AudioOutput(2),
            PlaybackSettings(
                tuning = PlaybackTuning(
                    convert = ConvertVideo.valueOf(text("convert")),
                    playOriginals = flag("playOriginals"),
                    convertedFormat = ConvertedFormat.valueOf(text("convertedFormat"))
                )
            )
        )
        val account = Account(Server("s", "Server", "https://server.example", "10.11.0"), User("viewer", "Viewer"), "token")
        val request = PlaybackClient.playbackInfoRequest(
            account,
            device,
            PlaybackRequest(audio = flag("audio"), requireVideoStreamCopy = flag("requireVideoStreamCopy"))
        )
        val profile = requireNotNull(request.deviceProfile)
        val widest = profile.codecProfiles.filter { it.type == CodecType.Video && it.codec == null }.flatMap { it.conditions }
            .filter { it.property == ProfileConditionValue.Width }.minOfOrNull { it.value!!.toInt() } ?: 3840
        val converted = profile.transcodingProfiles.first { it.type == DlnaProfileType.Video }
        assertEquals(widest.toString(), converted.conditions.first { it.property == ProfileConditionValue.Width }.value)
        return buildJsonObject {
            put("directPlay", request.enableDirectPlay)
            put("directStream", request.enableDirectStream)
            put("copyVideo", request.allowVideoStreamCopy)
            put("playsAv1", profile.directPlayProfiles.any { "av1" in it.videoCodec.orEmpty().split(',') })
            put("widest", widest)
            put("firstConverted", converted.videoCodec!!.substringBefore(','))
        }
    }
}
