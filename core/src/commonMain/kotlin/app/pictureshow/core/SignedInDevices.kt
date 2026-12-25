/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import io.ktor.client.HttpClient
import io.ktor.http.HttpMethod
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A device signed in to the server. [lastHere] is the server's own time, as it wrote it; [user] who used it last. */
data class SignedInDevice(val id: String, val name: String, val app: String, val user: String, val lastHere: String?)

@Serializable
internal data class DeviceRow(
    @SerialName("Id") val id: String? = null,
    @SerialName("Name") val name: String? = null,
    @SerialName("CustomName") val given: String? = null,
    @SerialName("AppName") val app: String? = null,
    @SerialName("LastUserName") val user: String? = null,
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

    /** Newest first. */
    suspend fun list(account: Account, owner: Boolean): ClientResult<List<SignedInDevice>> = if (owner) {
        when (val answer = catalog.request<DeviceRows>(account, "Devices")) {
            is ClientResult.Failure -> answer
            is ClientResult.Success -> ClientResult.Success(signedInDevices(answer.value.items))
        }
    } else {
        when (val answer = catalog.request<List<SessionRow>>(account, "Sessions")) {
            is ClientResult.Failure -> answer
            is ClientResult.Success -> ClientResult.Success(ownDevices(answer.value, account.user.id))
        }
    }

    /** Signs the device out on the server, whoever is on it. For the server's owner alone. */
    suspend fun remove(account: Account, device: String): ClientResult<Unit> =
        catalog.request(account, "Devices", mapOf("id" to device), HttpMethod.Delete)
}

internal fun signedInDevices(rows: List<DeviceRow>): List<SignedInDevice> = rows.mapNotNull { row ->
    val id = row.id?.takeIf(String::isNotBlank) ?: return@mapNotNull null
    val name = row.given?.takeIf(String::isNotBlank) ?: row.name.orEmpty()
    SignedInDevice(id, name.ifBlank { row.app.orEmpty() }, row.app.orEmpty(), row.user.orEmpty(), row.lastHere)
}.sortedByDescending { it.lastHere.orEmpty() }

/** The server may show a viewer more than their own, such as devices they may control: those are left out. */
internal fun ownDevices(rows: List<SessionRow>, viewer: String): List<SignedInDevice> = rows.mapNotNull { row ->
    val id = row.device?.takeIf(String::isNotBlank) ?: return@mapNotNull null
    if (row.userId == null || row.userId.replace("-", "") != viewer.replace("-", "")) return@mapNotNull null
    SignedInDevice(id, row.name.orEmpty().ifBlank { row.app.orEmpty() }, row.app.orEmpty(), row.user.orEmpty(), row.lastHere)
}.sortedByDescending { it.lastHere.orEmpty() }.distinctBy { it.id }
