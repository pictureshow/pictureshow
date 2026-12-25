/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.playback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

class FrameRateMatchVectorsTest {
    @Test fun frameModesAndStartProvenanceMatchPortableRules() {
        for (suite in listOf("frame-rate-match", "playback-start")) {
            val text = requireNotNull(javaClass.classLoader.getResourceAsStream("parity-vectors/$suite.json"))
                .bufferedReader().use { it.readText() }
            val document = PlaybackJson.parseToJsonElement(text).jsonObject
            assertEquals(suite, document.getValue("suite").jsonPrimitive.content)
            for (element in document.getValue("cases").jsonArray) {
                val case = element.jsonObject
                val input = case.getValue("input").jsonObject
                val actual = when (case.getValue("operation").jsonPrimitive.content) {
                    "frame-rate-mode" -> FrameRateMatch.select(
                        input.getValue("receivedFrameRate").jsonPrimitive.float,
                        mode(input.getValue("current").jsonObject),
                        input.getValue("supported").jsonArray.map { mode(it.jsonObject) }
                    )?.let { JsonPrimitive(it.id) } ?: JsonNull
                    "start-position" -> JsonPrimitive(
                        PlaybackStartPosition.of(
                            input.getValue("positionMs").jsonPrimitive.long,
                            PlaybackStartOrigin.valueOf(input.getValue("origin").jsonPrimitive.content),
                            PlaybackTuning(rewindSeconds = input.getValue("rewindSeconds").jsonPrimitive.int)
                        )
                    )
                    "start-wait" -> {
                        val patience = StartPatience(
                            input["neededKbps"]?.jsonPrimitive?.longOrNull?.times(1_000),
                            input["stuckMs"]?.jsonPrimitive?.int?.div(1_000) ?: StartPatience.STUCK_SECONDS
                        )
                        var next = StartPatience.Next.Wait
                        var after = 0
                        for (part in input.getValue("seconds").jsonArray.map { it.jsonObject }) {
                            repeat(part.getValue("times").jsonPrimitive.int) {
                                if (next != StartPatience.Next.Wait) return@repeat
                                after++
                                next = patience.second(
                                    part.getValue("answered").jsonPrimitive.boolean,
                                    part.getValue("opened").jsonPrimitive.boolean,
                                    part.getValue("taking").jsonPrimitive.boolean,
                                    part["kbps"]?.jsonPrimitive?.longOrNull?.times(125)
                                )
                            }
                        }
                        buildJsonObject {
                            put("next", next.name)
                            put("after", after)
                        }
                    }
                    "start-tries" -> {
                        val tries = StartTries()
                        val next = input.getValue("tries").jsonArray.map { it.jsonObject }.map {
                            tries.next(
                                StartTries.Stream.valueOf(it.getValue("stream").jsonPrimitive.content),
                                StartTries.End.valueOf(it.getValue("end").jsonPrimitive.content),
                                it.getValue("sent").jsonPrimitive.boolean
                            )
                        }
                        buildJsonObject {
                            put("next", JsonArray(next.map { JsonPrimitive(it.name) }))
                            put("stuckMs", tries.stuckSeconds * 1_000)
                        }
                    }
                    "press-start" -> JsonPrimitive(
                        app.pictureshow.core.pressStartPositionMs(
                            when (val action = input.getValue("action").jsonPrimitive.content) {
                                "resume" -> false
                                "from-start" -> true
                                else -> error("Unknown press-start action $action")
                            },
                            input.getValue("cardTicks").jsonPrimitive.long,
                            input.getValue("freshTicks").takeUnless { it == JsonNull }?.jsonPrimitive?.long
                        )
                    )
                    "press-resumes" -> JsonPrimitive(
                        app.pictureshow.core.pressResumes(
                            input.getValue("playsAgain").jsonPrimitive.boolean,
                            input.getValue("played").jsonPrimitive.boolean,
                            input.getValue("cardTicks").jsonPrimitive.long
                        )
                    )
                    "stop-report" -> JsonPrimitive(
                        PlaybackStops.reports(
                            input.getValue("started").jsonPrimitive.boolean,
                            input.getValue("failed").jsonPrimitive.boolean,
                            input.getValue("live").jsonPrimitive.boolean
                        )
                    )
                    "stop-failed" -> JsonPrimitive(
                        PlaybackStops.failed(
                            input.getValue("started").jsonPrimitive.boolean,
                            input.getValue("failed").jsonPrimitive.boolean,
                            input.getValue("live").jsonPrimitive.boolean,
                            input.getValue("runtimeTicks").takeUnless { it == JsonNull }?.jsonPrimitive?.long
                        )
                    )
                    "ended-early" -> JsonPrimitive(
                        PlaybackStops.endedEarly(
                            input.getValue("played").jsonPrimitive.boolean,
                            input.getValue("requestedTicks").jsonPrimitive.long,
                            input.getValue("runtimeTicks").takeUnless { it == JsonNull }?.jsonPrimitive?.long
                        )
                    )
                    "broke-off" -> JsonPrimitive(
                        PlaybackStops.brokeOff(
                            input.getValue("cut").jsonPrimitive.boolean,
                            input.getValue("playedToTicks").jsonPrimitive.long,
                            input.getValue("runtimeTicks").takeUnless { it == JsonNull }?.jsonPrimitive?.long
                        )
                    )
                    "reconnect-wait" -> PlaybackReconnect.waitMs(
                        input.getValue("tries").jsonPrimitive.int,
                        input.getValue("played").jsonPrimitive.boolean,
                        input.getValue("live").jsonPrimitive.boolean
                    )?.let(::JsonPrimitive) ?: JsonNull
                    "server-reach" -> JsonPrimitive(
                        app.pictureshow.core.serverReach(
                            input.getValue("connected").jsonPrimitive.boolean,
                            input.getValue("status").takeUnless { it == JsonNull }?.jsonPrimitive?.int,
                            input.getValue("network").jsonPrimitive.boolean
                        ).name
                    )
                    "reach-text" -> app.pictureshow.core.playbackReachText(
                        app.pictureshow.core.ServerReach.valueOf(input.getValue("reach").jsonPrimitive.content),
                        input.getValue("failed").jsonPrimitive.boolean,
                        input.getValue("played").jsonPrimitive.boolean,
                        input.getValue("watching").jsonPrimitive.boolean,
                        input.getValue("device").jsonPrimitive.content,
                        input.getValue("serverName").jsonPrimitive.content
                    )?.let(::JsonPrimitive) ?: JsonNull
                    "look-wait" -> PlaybackReconnect.lookMs(
                        input.getValue("looks").jsonPrimitive.int,
                        input.getValue("forMs").jsonPrimitive.long,
                        input.getValue("network").jsonPrimitive.boolean
                    )?.let(::JsonPrimitive) ?: JsonNull
                    "unanswered" -> JsonPrimitive(
                        PlaybackReconnect.unanswered(
                            input.getValue("network").jsonPrimitive.boolean,
                            input.getValue("status").takeUnless { it == JsonNull }?.jsonPrimitive?.int
                        )
                    )
                    "played" -> JsonPrimitive(
                        input.getValue("clock").jsonArray.map { it.jsonObject }.fold(PlayedClock()) { clock, look ->
                            clock.next(
                                look.getValue("positionMs").jsonPrimitive.long,
                                look.getValue("playing").jsonPrimitive.boolean
                            )
                        }.played
                    )
                    else -> error("Unhandled frame/start vector operation")
                }
                assertEquals(case.getValue("expected"), actual, case.getValue("id").jsonPrimitive.content)
            }
        }
    }

    private fun mode(input: JsonObject) = FrameRateDisplayMode(
        input.getValue("id").jsonPrimitive.int,
        input.getValue("width").jsonPrimitive.int,
        input.getValue("height").jsonPrimitive.int,
        input.getValue("refreshRate").jsonPrimitive.float,
        input["hdrFormats"]?.jsonArray?.map { HdrFormat.valueOf(it.jsonPrimitive.content) }?.toSet() ?: emptySet()
    )
}
