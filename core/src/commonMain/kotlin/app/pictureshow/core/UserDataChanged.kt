/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** PLAY-62: one `UserDataChanged` socket message, the viewer's new watch state for each item it names. */
data class UserDataChange(val userId: String, val items: Map<String, ItemUserData>)

private val UserDataJson = Json { ignoreUnknownKeys = true }

/** Jellyfin writes ids without dashes in REST and may write either form elsewhere; compare them in that one form. */
fun normalizedItemId(id: String): String = id.replace("-", "").lowercase()

/**
 * Reads Jellyfin's `{"MessageType":"UserDataChanged","Data":{"UserId":..,"UserDataList":[{"ItemId":..,..}]}}`.
 * Anything else, or a malformed one, is null; an entry without an ItemId is skipped.
 */
fun parseUserDataChanged(text: String): UserDataChange? {
    if (text.length > 1_000_000) return null
    val root = try {
        UserDataJson.parseToJsonElement(text) as? JsonObject
    } catch (_: SerializationException) {
        null
    } ?: return null
    if ((root["MessageType"] as? JsonPrimitive)?.contentOrNull != "UserDataChanged") return null
    val data = root["Data"] as? JsonObject ?: return null
    val userId = (data["UserId"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf(String::isNotBlank) ?: return null
    val list = data["UserDataList"] as? JsonArray ?: return null
    val items = buildMap {
        for (entry in list) {
            val body = entry as? JsonObject ?: continue
            val id = (body["ItemId"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf(String::isNotBlank) ?: continue
            val userData = try {
                UserDataJson.decodeFromJsonElement(ItemUserData.serializer(), body)
            } catch (_: SerializationException) {
                continue
            } catch (_: IllegalArgumentException) {
                continue
            }
            put(normalizedItemId(id), userData)
        }
    }
    return UserDataChange(normalizedItemId(userId), items)
}
