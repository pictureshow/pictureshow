/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import kotlinx.serialization.json.*

/** Called under the player's monitor. An accepted aid can still leave the demuxer
 * waiting for the new track's first packets. Watch only until playback advances. */
internal class DesktopAudioSwitch {
    private var expected: String? = null
    private var firstPosition: Double? = null
    private var frame: Double? = null
    private var emptySince: Long? = null

    fun select(id: Int, set: (String, String) -> Unit) {
        set("aid", id.toString())
        expected = id.toString()
        firstPosition = null
        frame = null
        emptySince = null
    }

    fun cancel() { expected = null }

    fun poll(now: Long, get: (String) -> String?, reload: (Double, String) -> Unit) {
        val id = expected ?: return
        val position = get("time-pos")?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
        if (position == null || get("aid") != id || get("seekable") != "yes" ||
            get("seeking") != "no" || get("eof-reached") != "no") return cancel()

        // A queued frame can still be presented before buffering starts.
        val first = firstPosition ?: position.also { firstPosition = it }
        if (position > first + 0.25) return cancel()
        if (position != frame) emptySince = null

        frame = position
        if (get("pause") != "no" || get("paused-for-cache") != "yes" || !emptyCache(get("demuxer-cache-state"))) {
            emptySince = null
            return
        }
        val since = emptySince ?: now.also { emptySince = it }
        if (now - since >= 2_000_000_000L) {
            cancel()
            reload(position, "start=$position,aid=$id")
        }
    }

    private fun emptyCache(raw: String?): Boolean = runCatching {
        val cache = Json.parseToJsonElement(raw ?: return false).jsonObject
        cache["underrun"]?.jsonPrimitive?.booleanOrNull == true &&
            cache["cache-duration"]?.jsonPrimitive?.doubleOrNull == 0.0 &&
            cache["eof"]?.jsonPrimitive?.booleanOrNull == false
    }.getOrDefault(false)
}
