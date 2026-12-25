/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.livetv

import app.pictureshow.core.ItemUserData
import app.pictureshow.core.tr
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

@Serializable
data class LivePage<T>(
    @SerialName("Items") val items: List<T> = emptyList(),
    @SerialName("TotalRecordCount") val totalRecordCount: Int = 0,
    @SerialName("StartIndex") val startIndex: Int = 0
)

@Serializable
data class LiveProgram(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String = tr("Untitled program"),
    @SerialName("ChannelId") val channelId: String = "",
    @SerialName("ChannelName") val channelName: String? = null,
    @SerialName("StartDate") val startDate: String? = null,
    @SerialName("EndDate") val endDate: String? = null,
    @SerialName("Overview") val overview: String? = null,
    @SerialName("IsSeries") val isSeries: Boolean = false,
    @SerialName("IsRepeat") val isRepeat: Boolean? = null,
    @SerialName("TimerId") val timerId: String? = null,
    @SerialName("SeriesTimerId") val seriesTimerId: String? = null,
    @SerialName("EpisodeTitle") val episodeTitle: String? = null,
    @SerialName("IndexNumber") val episodeNumber: Int? = null,
    @SerialName("ParentIndexNumber") val seasonNumber: Int? = null,
    @SerialName("ImageTags") val imageTags: Map<String, String> = emptyMap(),
    @SerialName("BackdropImageTags") val backdropImageTags: List<String> = emptyList()
)

@Serializable
data class LiveChannel(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String = tr("Unnamed channel"),
    @SerialName("ChannelNumber") val number: String? = null,
    @SerialName("ImageTags") val imageTags: Map<String, String> = emptyMap(),
    @SerialName("UserData") val userData: ItemUserData = ItemUserData(),
    @SerialName("CurrentProgram") val currentProgram: LiveProgram? = null
)

/** A missing policy flag does not establish permission. The server remains authoritative after every call. */
data class LivePolicy(
    val access: Boolean = false,
    val manage: Boolean = false,
    val deleteContent: Boolean = false,
    val userData: Boolean = false
)

@Serializable
data class LiveInfo(
    @SerialName("IsEnabled") val enabled: Boolean = false,
    @SerialName("Services") val services: List<JsonObject> = emptyList(),
    /** The users the server itself would let watch Live TV: access allowed and a tuner configured (absent on old servers). */
    @SerialName("EnabledUsers") val enabledUsers: List<String>? = null
)

/**
 * HOME-24: whether the TV rail offers Live TV. Hidden only when the server says it has nothing to tune: Live TV is
 * off, or every service lists its tuners and none has any. Jellyfin reports its built-in service as enabled with
 * `"Tuners": []` on a server with no tuner, so `IsEnabled` alone is not enough. An unknown answer (no reply yet, a
 * failed read, a service that doesn't list tuners) keeps it. When the server lists `EnabledUsers` (Jellyfin: users with
 * Live TV access on a server with a tuner host), a viewer not in it is not offered Live TV, so a viewer without access
 * never sees an entry that only opens a denial. Ids compare without dashes or case. Executed by `shell.json`
 * (`live-tv-offered`).
 */
fun liveTvOffered(info: LiveInfo?, userId: String? = null): Boolean {
    if (info == null) return true
    if (!info.enabled) return false
    val enabled = info.enabledUsers
    if (enabled != null && userId != null) {
        fun plain(id: String) = id.replace("-", "").lowercase()
        if (enabled.none { plain(it) == plain(userId) }) return false
    }
    val tuners = info.services.map { it["Tuners"] as? kotlinx.serialization.json.JsonArray }
    return tuners.any { it == null || it.isNotEmpty() }
}

@Serializable
data class LiveGuideInfo(@SerialName("StartDate") val startDate: String? = null, @SerialName("EndDate") val endDate: String? = null)

/** A timer/rule is kept intact, including provider-specific fields the editor cannot understand. */
data class LiveSchedule(val fields: JsonObject, val dirtyFields: Set<String> = emptySet()) {
    val id: String get() = string("Id").orEmpty()

    // For translators: stands where a TV recording's own name would.
    val name: String get() = string("Name") ?: tr("Recording")
    val channelId: String get() = string("ChannelId").orEmpty()
    val channelName: String? get() = string("ChannelName")
    val programId: String get() = string("ProgramId").orEmpty()
    val startDate: String? get() = string("StartDate")
    val endDate: String? get() = string("EndDate")

    // Not shown: a status like the server's own.
    val status: String get() = string("Status") ?: "Unknown"
    val errorMessage: String? get() = string("ErrorMessage") ?: string("Error")
    val seriesTimerId: String? get() = string("SeriesTimerId")
    fun string(key: String): String? = (fields[key] as? JsonPrimitive)?.contentOrNull
    fun boolean(key: String): Boolean? = (fields[key] as? JsonPrimitive)?.booleanOrNull

    // Not shown: for logs.
    override fun toString(): String = "LiveSchedule(id=$id, status=$status, fields=${fields.keys})"
}

/** "unknown" means a write may have reached the server: reconcile it, never silently resubmit. */
data class LiveWrite(val outcome: String, val schedule: LiveSchedule? = null, val message: String? = null)
