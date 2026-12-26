/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import io.ktor.client.HttpClient
import io.ktor.client.request.headers
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** AUTH-30: what the viewer may change about their own user. [allowed] is the server's `EnableUserPreferenceAccess`. */
@Serializable
data class OwnUser(
    @SerialName("HasPassword") val hasPassword: Boolean = true,
    @SerialName("PrimaryImageTag") val pictureTag: String? = null,
    @SerialName("Policy") private val policy: OwnPolicy = OwnPolicy()
) {
    val allowed: Boolean get() = policy.preferences
    val hasPicture: Boolean get() = !pictureTag.isNullOrBlank()
}

@Serializable
data class OwnPolicy(@SerialName("EnableUserPreferenceAccess") val preferences: Boolean = false)

/** AUTH-30: the viewer's own password and picture on the server. */
class OwnAccountClient(private val http: HttpClient, private val identity: ClientIdentity) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun read(account: Account): ClientResult<OwnUser> =
        request(account, HttpMethod.Get, "Users/Me") { json.decodeFromString<OwnUser>(it) }

    /** The server signs every other device of this viewer out; this one stays. A wrong [current] changes nothing. */
    suspend fun changePassword(account: Account, current: String, new: String): ClientResult<Unit> {
        val body = buildJsonObject {
            put("CurrentPw", current)
            put("NewPw", new)
        }.toString()
        return request(account, HttpMethod.Post, PASSWORD, TextContent(body, ContentType.Application.Json)) { }
    }

    /** [type] is the picture's own, such as `image/jpeg`; the server takes the bytes as base64. */
    @OptIn(ExperimentalEncodingApi::class)
    suspend fun setPicture(account: Account, picture: ByteArray, type: String): ClientResult<Unit> =
        request(account, HttpMethod.Post, "UserImage", TextContent(Base64.encode(picture), ContentType.parse(type))) { }

    suspend fun removePicture(account: Account): ClientResult<Unit> = request(account, HttpMethod.Delete, "UserImage") { }

    private suspend fun <T> request(
        account: Account,
        method: HttpMethod,
        path: String,
        body: TextContent? = null,
        decode: (String) -> T
    ): ClientResult<T> = try {
        withTimeoutOrNull(ApiTimeouts.REQUEST_MILLIS) {
            val response = http.request("${account.server.url.trimEnd('/')}/$path") {
                this.method = method
                headers { append(HttpHeaders.Authorization, AuthorizationHeader.build(identity.forAccount(account), account.accessToken)) }
                parameter("userId", account.user.id)
                if (body != null) setBody(body)
            }
            when (val status = response.status.value) {
                in 200..299 -> ClientResult.Success(decode(response.bodyAsText()))

                // Jellyfin answers a wrong current password and "you may not" alike, but for the sentence. The page only stands where
                // the server allows it, so when the sentence says neither (a proxy put its own there) it's the password typed.
                403 -> if (path == PASSWORD && !response.bodyAsText().contains("is not allowed", ignoreCase = true)) {
                    failure(ErrorKind.INVALID_CREDENTIALS, tr("That isn't your current password."), status)
                } else {
                    failure(ErrorKind.SERVER, tr("Your server doesn't let you change this."), status)
                }

                401 -> failure(ErrorKind.EXPIRED, tr("Your session has expired. Sign in again."), status)
                else -> failure(
                    ErrorKind.SERVER,
                    tr("The server could not complete the request ({status}).", "status" to status),
                    status
                )
            }
        } ?: failure(ErrorKind.NETWORK, tr("The server took too long to respond. Try again."))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: IllegalArgumentException) {
        failure(ErrorKind.INVALID_RESPONSE, tr("The server returned an unreadable response."))
    } catch (_: Exception) {
        failure(ErrorKind.NETWORK, tr("Could not reach the server. Check your connection and try again."))
    }

    private fun failure(kind: ErrorKind, message: String, status: Int? = null) = ClientResult.Failure(ClientError(kind, message, status))

    private companion object {
        const val PASSWORD = "Users/Password"
    }
}
