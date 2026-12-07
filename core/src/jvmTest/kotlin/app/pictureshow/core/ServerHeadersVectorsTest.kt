/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Executes spec/vectors/server-headers.json: AUTH-21 per-server custom HTTP headers. */
class ServerHeadersVectorsTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test fun vectors() {
        val source = requireNotNull(javaClass.classLoader.getResourceAsStream("parity-vectors/server-headers.json"))
            .bufferedReader().use { it.readText() }
        val cases = Json.parseToJsonElement(source).jsonObject.getValue("cases").jsonArray
        assertTrue(cases.isNotEmpty())
        for (case in cases.map { it.jsonObject }) {
            val id = case.getValue("id").jsonPrimitive.content
            val input = case.getValue("input").jsonObject
            val actual: JsonElement = when (val operation = case.getValue("operation").jsonPrimitive.content) {
                "validate" -> when (
                    val result = validateCustomHeader(
                        input.getValue("name").jsonPrimitive.content,
                        input.getValue("value").jsonPrimitive.content,
                        input.getValue("existingCount").jsonPrimitive.int,
                        input.getValue("replacingExisting").jsonPrimitive.boolean
                    )
                ) {
                    is HeaderValidationResult.Valid -> buildJsonObject {
                        put("valid", true)
                        put("name", result.header.name)
                        put("value", result.header.value)
                    }
                    is HeaderValidationResult.Invalid -> buildJsonObject {
                        put("valid", false)
                        put("error", result.error.name)
                    }
                }
                "origin" -> serverHeaderOrigin(input.getValue("url").jsonPrimitive.content)?.let(::JsonPrimitive) ?: JsonNull
                "for-request" -> {
                    val map = input.getValue("headersByOrigin").jsonObject.mapValues { (_, list) ->
                        json.decodeFromJsonElement<List<CustomHeader>>(list)
                    }
                    val headers = customHeadersForRequest(input.getValue("requestUrl").jsonPrimitive.content, map)
                    JsonArray(
                        headers.map {
                            buildJsonObject {
                                put("name", it.name)
                                put("value", it.value)
                            }
                        }
                    )
                }
                "retain-origins" -> {
                    val saved = input.getValue("savedOrigins").jsonArray.map { it.jsonPrimitive.content }.toSet()
                    val servers = json.decodeFromJsonElement<List<Server>>(input.getValue("rememberedServers"))
                    JsonArray(retainedServerHeaderOrigins(saved, servers).sorted().map(::JsonPrimitive))
                }
                "pending-origins" -> {
                    val address = input.getValue("address").jsonPrimitive.content
                    val fromDiscovery = input["fromDiscovery"]?.jsonPrimitive?.boolean ?: false
                    JsonArray(pendingHeaderOrigins(address, fromDiscovery).sorted().map(::JsonPrimitive))
                }
                "sign-in-origin" -> {
                    val attempt = SignInHeaders(
                        input.getValue("origin").jsonPrimitive.content,
                        listOf(CustomHeader("X-Access", "test-value"))
                    )
                    JsonPrimitive(attempt.matches(input.getValue("serverUrl").jsonPrimitive.content))
                }
                "sanitize-saved" -> {
                    val stored = json.decodeFromJsonElement<List<CustomHeader>>(input.getValue("stored"))
                    val sanitized = sanitizeSavedHeaders(stored)
                    buildJsonObject {
                        put(
                            "sendable",
                            JsonArray(
                                sanitized.sendable.map {
                                    buildJsonObject {
                                        put("name", it.name)
                                        put("value", it.value)
                                    }
                                }
                            )
                        )
                        put("droppedAny", sanitized.droppedAny)
                    }
                }
                else -> error("Unhandled operation $operation in $id")
            }
            assertEquals(case.getValue("expected"), actual, id)
        }
    }

    @Test fun toStringRedactsSecretValue() {
        val header = CustomHeader("CF-Access-Client-Secret", "super-secret-value")
        assertFalse(header.toString().contains("super-secret-value"))
        assertTrue(header.toString().contains("CF-Access-Client-Secret"))
    }
}
