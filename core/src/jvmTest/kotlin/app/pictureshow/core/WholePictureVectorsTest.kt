/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Executes spec/vectors/whole-picture.json. */
class WholePictureVectorsTest {
    @Test fun vectors() {
        val source = requireNotNull(javaClass.classLoader.getResourceAsStream("parity-vectors/whole-picture.json"))
            .bufferedReader().use { it.readText() }
        val cases = Json.parseToJsonElement(source).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
        assertTrue(cases.isNotEmpty())
        cases.forEach { case ->
            val hex = case.getValue("input").jsonObject.getValue("hex").jsonPrimitive.content
            val bytes = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            val whole = case.getValue("expected").jsonObject.getValue("whole").jsonPrimitive.boolean
            assertEquals(whole, isWholePicture(bytes), case.getValue("id").jsonPrimitive.content)
        }
    }
}
