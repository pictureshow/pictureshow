/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import app.pictureshow.core.offline.OFFLINE_DOWNLOAD_SET_PREFIX
import app.pictureshow.core.offline.offlineDownloadSetDevice
import io.ktor.client.HttpClient
import io.ktor.http.HttpMethod
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * A device signed in to the server. [lastHere] is the server's own time, as it wrote it; [user] who used it last. The server lists the
 * sign-in its downloads have of their own (OFF-10) as a device too.
 */
data class SignedInDevice(
    val id: String,
    val name: String,
    val app: String,
    val user: String,
    val lastHere: String?,
    val userId: String = ""
) {
    /** The sign-in of some device's downloads alone. */
    val onlyDownloads get() = id.startsWith(OFFLINE_DOWNLOAD_SET_PREFIX)
}

@Serializable
internal data class DeviceRow(
    @SerialName("Id") val id: String? = null,
    @SerialName("Name") val name: String? = null,
    @SerialName("CustomName") val given: String? = null,
    @SerialName("AppName") val app: String? = null,
    @SerialName("LastUserName") val user: String? = null,
    @SerialName("LastUserId") val userId: String? = null,
    @SerialName("DateLastActivity") val lastHere: String? = null
)

@Serializable
internal data class DeviceRows(@SerialName("Items") val items: List<DeviceRow> = emptyList())

@Serializable
internal data class SessionRow(
    @SerialName("DeviceId") val device: String? = null,
    @SerialName("DeviceName") val name: String? = null,
    @SerialName("Client") val app: String? = null,
    @SerialName("UserId") val userId: String? = null,
    @SerialName("UserName") val user: String? = null,
    @SerialName("LastActivityDate") val lastHere: String? = null
)

/** The devices on a server: all of them for its owner, everybody else's own signed-in ones. */
class DevicesClient(http: HttpClient, identity: ClientIdentity) {
    private val catalog = CatalogClient(http, identity)

    /**
     * Newest first. [lately]: only those that were here lately. The whole list costs a server about 17 ms a device, a thousand of them
     * 17 seconds. Not on the thread that draws: each device's downloads have an id that is worked out here.
     */
    suspend fun list(account: Account, owner: Boolean, lately: Boolean = false): ClientResult<List<SignedInDevice>> =
        withContext(Dispatchers.Default) {
            if (owner && !lately) {
                when (val answer = catalog.request<DeviceRows>(account, "Devices")) {
                    is ClientResult.Failure -> answer
                    is ClientResult.Success -> ClientResult.Success(signedInDevices(answer.value.items).withDownloads(account.server.id))
                }
            } else {
                when (val answer = catalog.request<List<SessionRow>>(account, "Sessions")) {
                    is ClientResult.Failure -> answer
                    is ClientResult.Success -> {
                        val devices = devicesLately(answer.value, viewer = account.user.id.takeUnless { owner })
                        ClientResult.Success(devices.withDownloads(account.server.id))
                    }
                }
            }
        }

    /** Signs the device out on the server, whoever is on it, and its downloads with it. For the server's owner alone. */
    suspend fun remove(account: Account, device: SignedInDevice): ClientResult<Unit> {
        // Its downloads first, whether or not the list named them.
        val downloads = device.downloadsDevice(account.server.id).takeUnless { device.onlyDownloads }
        listOfNotNull(downloads, device.id).forEach { id ->
            val answer = catalog.request<Unit>(account, "Devices", mapOf("id" to id), HttpMethod.Delete)
            // One that has gone by now, or never was there, is what was asked for.
            if (answer is ClientResult.Failure && !isGone(account, id, answer)) return answer
        }
        return ClientResult.Success(Unit)
    }

    /** Jellyfin 10 says 404 to removing one it doesn't have. Jellyfin 12 says 400, which something in front of it may say too. */
    private suspend fun isGone(account: Account, id: String, answer: ClientResult.Failure): Boolean {
        if (answer.error.status != 400) return answer.error.status == 404
        val there = catalog.request<JsonElement>(account, "Devices/Info", mapOf("id" to id))
        return there is ClientResult.Failure && there.error.status == 404
    }
}

/**
 * Each download sign-in joined to its device, which its id tells. Any other stays a row of its own, as those from older versions do: a
 * name says too little to sign somebody out by it.
 */
internal fun List<SignedInDevice>.withDownloads(server: String): List<SignedInDevice> {
    val (downloads, homes) = partition { it.onlyDownloads }
    val left = downloads.associateBy { it.id }.toMutableMap()
    if (left.isEmpty()) return this
    val joined = homes.map { home ->
        val own = left.remove(home.downloadsDevice(server)) ?: return@map home
        home.copy(lastHere = listOfNotNull(home.lastHere, own.lastHere).maxOrNull())
    }
    return (joined + left.values).sortedByDescending { it.lastHere.orEmpty() }
}

private fun SignedInDevice.downloadsDevice(server: String) = offlineDownloadSetDevice(id, server, userId)

/** Names come from strangers: one line, nothing invisible, not longer than a row. */
internal expect fun cleanName(name: String?): String

private fun firstName(vararg names: String?) = names.firstNotNullOfOrNull { cleanName(it).ifEmpty { null } }.orEmpty()

private fun plain(id: String?) = id.orEmpty().replace("-", "").lowercase()

internal fun signedInDevices(rows: List<DeviceRow>): List<SignedInDevice> = rows.mapNotNull { row ->
    val id = row.id?.takeIf(String::isNotBlank) ?: return@mapNotNull null
    SignedInDevice(id, firstName(row.given, row.name, row.app), row.app.orEmpty(), row.user.orEmpty(), row.lastHere, plain(row.userId))
}.sortedByDescending { it.lastHere.orEmpty() }

/**
 * Everybody's, or one [viewer]'s. The server may show a viewer more than their own, such as devices they may control: those are left out.
 */
internal fun devicesLately(rows: List<SessionRow>, viewer: String?): List<SignedInDevice> = rows.mapNotNull { row ->
    val id = row.device?.takeIf(String::isNotBlank) ?: return@mapNotNull null
    // A session nobody is signed in to has no user.
    val user = plain(row.userId).ifEmpty { return@mapNotNull null }
    if (viewer != null && user != plain(viewer)) return@mapNotNull null
    SignedInDevice(id, firstName(row.name, row.app), row.app.orEmpty(), row.user.orEmpty(), row.lastHere, user)
}.sortedByDescending { it.lastHere.orEmpty() }.distinctBy { it.id }
