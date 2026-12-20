/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

class CatalogReturnVectorsTest {
    @Test fun returnRefreshAndLocalContinuity() {
        val source = requireNotNull(javaClass.classLoader.getResourceAsStream("parity-vectors/catalog-return.json"))
            .bufferedReader().use { it.readText() }
        for (case in Json.parseToJsonElement(source).jsonObject.getValue("cases").jsonArray) {
            val c = case.jsonObject
            val i = c.getValue("input").jsonObject
            val expected = c.getValue("expected")
            when (c.getValue("operation").jsonPrimitive.content) {
                "refresh" -> assertEquals(
                    expected.jsonPrimitive.content,
                    catalogReturnRefresh(i.getValue("page").jsonPrimitive.content).name
                )
                "progress" -> {
                    val previous = Json.decodeFromJsonElement<ItemUserData>(i.getValue("previous"))
                    val result =
                        playbackReturnData(
                            previous,
                            i.getValue("positionTicks").jsonPrimitive.long,
                            i.getValue("ended").jsonPrimitive.boolean
                        )
                    assertEquals(Json.decodeFromJsonElement<ItemUserData>(expected), result)
                }
                "watching-place" -> {
                    val place = watchingPlace(
                        i["seenFirst"]?.jsonPrimitive?.contentOrNull,
                        i.getValue("ids").jsonArray.map { it.jsonPrimitive.content },
                        i["savedId"]?.jsonPrimitive?.contentOrNull,
                        i.getValue("savedIndex").jsonPrimitive.int,
                        i.getValue("along").jsonPrimitive.boolean
                    )
                    val e = expected.jsonObject
                    assertEquals(
                        WatchingPlace(e.getValue("index").jsonPrimitive.int, e.getValue("fromStart").jsonPrimitive.boolean),
                        place,
                        c.getValue("id").jsonPrimitive.content
                    )
                }
                else -> error("Unknown catalog return operation")
            }
        }
    }
}
