/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Executes spec/vectors/shell.json: SHELL-01, what a server is called on viewer-facing screens. */
class ShellVectorsTest {
    @Test fun vectors() {
        val source = requireNotNull(javaClass.classLoader.getResourceAsStream("parity-vectors/shell.json"))
            .bufferedReader().use { it.readText() }
        val cases = Json.parseToJsonElement(source).jsonObject.getValue("cases").jsonArray
        assertTrue(cases.isNotEmpty())
        for (case in cases.map { it.jsonObject }) {
            val id = case.getValue("id").jsonPrimitive.content
            val input = case.getValue("input").jsonObject
            val actual: JsonElement = when (val operation = case.getValue("operation").jsonPrimitive.content) {
                "server-display-name" -> serverDisplayName(
                    Json.decodeFromJsonElement<Server>(input.getValue("server")),
                    Json.decodeFromJsonElement<List<Server>>(input.getValue("all"))
                )?.let(::JsonPrimitive) ?: JsonNull
                "quick-connect-approval-url" -> quickConnectApprovalUrl(
                    input.getValue("serverUrl").jsonPrimitive.content,
                    input.getValue("code").jsonPrimitive.content
                )?.let(::JsonPrimitive) ?: JsonNull
                "live-tv-offered" -> JsonPrimitive(
                    app.pictureshow.core.livetv.liveTvOffered(
                        input["info"]?.takeUnless { it is JsonNull }?.let {
                            Json { ignoreUnknownKeys = true }.decodeFromJsonElement<app.pictureshow.core.livetv.LiveInfo>(it)
                        },
                        input["userId"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content
                    )
                )
                else -> error("Unhandled operation $operation in $id")
            }
            assertEquals(case.getValue("expected"), actual, id)
        }
    }
}
