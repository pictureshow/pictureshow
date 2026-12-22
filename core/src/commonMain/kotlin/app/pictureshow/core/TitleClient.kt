/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import io.ktor.client.HttpClient
import io.ktor.http.HttpMethod
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

@Serializable
internal data class Viewer(@SerialName("Policy") val policy: ViewerPolicy? = null)

@Serializable
internal data class ViewerPolicy(
    @SerialName("IsAdministrator") val administrator: Boolean = false,
    @SerialName("EnableCollectionManagement") val collections: Boolean = false
)

@Serializable
internal data class PlaylistRight(@SerialName("CanEdit") val canEdit: Boolean = false)

private const val PLAYLISTS_ASKED = 8

/** How the server says a playlist isn't this viewer's to change. */
private val REFUSED = setOf(403, 404)

/** What a title's More menu asks of the server: the lists it can join, and this viewer's rating of it. */
class TitleClient(http: HttpClient, identity: ClientIdentity) {
    private val catalog = CatalogClient(http, identity)

    /** Whether the server lets this viewer change its collections. False when it won't say. */
    suspend fun managesCollections(account: Account): Boolean {
        val policy = (catalog.request<Viewer>(account, "Users/Me") as? ClientResult.Success)?.value?.policy ?: return false
        return policy.administrator || policy.collections
    }

    /** The viewer's playlists for video, or the server's collections, by name. */
    suspend fun lists(account: Account, collections: Boolean): ClientResult<List<MediaItem>> {
        val answer = catalog.request<ItemPage>(
            account,
            "Items",
            mapOf(
                "includeItemTypes" to if (collections) "BoxSet" else "Playlist",
                "recursive" to "true",
                "sortBy" to "SortName",
                "sortOrder" to "Ascending",
                "limit" to "500",
                "enableUserData" to "false"
            )
        )
        return when (answer) {
            is ClientResult.Failure -> answer
            is ClientResult.Success -> ClientResult.Success(
                if (collections) {
                    answer.value.items
                } else {
                    editable(account, answer.value.items.filterNot { it.mediaType.equals("Audio", ignoreCase = true) })
                }
            )
        }
    }

    /** Without the playlists someone else made and only shows this viewer; one the server gives no answer for stays. */
    private suspend fun editable(account: Account, playlists: List<MediaItem>): List<MediaItem> =
        playlists.chunked(PLAYLISTS_ASKED).flatMap { some ->
            coroutineScope { some.map { async { it.takeIf { list -> mayEdit(account, list.id) } } }.awaitAll() }.filterNotNull()
        }

    private suspend fun mayEdit(account: Account, playlist: String): Boolean {
        val path = "Playlists/${playlist.encodeURLPathPart()}/Users/${account.user.id.encodeURLPathPart()}"
        return when (val answer = catalog.request<PlaylistRight>(account, path)) {
            is ClientResult.Success -> answer.value.canEdit
            is ClientResult.Failure -> answer.error.status !in REFUSED
        }
    }

    suspend fun add(account: Account, collections: Boolean, list: String, item: String): ClientResult<Unit> = catalog.request(
        account,
        "${if (collections) "Collections" else "Playlists"}/${list.encodeURLPathPart()}/Items",
        mapOf("ids" to item),
        HttpMethod.Post
    )

    /** A new playlist is its maker's alone (MUS-09); a collection belongs to the server, for everyone who can see the title. */
    suspend fun create(account: Account, collections: Boolean, name: String, item: String): ClientResult<Unit> = if (collections) {
        catalog.request(account, "Collections", mapOf("name" to name, "ids" to item), HttpMethod.Post)
    } else {
        val body = buildJsonObject {
            put("Name", JsonPrimitive(name))
            put("MediaType", JsonPrimitive("Video"))
            put("UserId", JsonPrimitive(account.user.id))
            put("Ids", JsonArray(listOf(JsonPrimitive(item))))
            put("IsPublic", JsonPrimitive(false))
        }
        catalog.request(account, "Playlists", method = HttpMethod.Post, body = body.toString())
    }

    /** Null takes the rating away. */
    suspend fun rate(account: Account, item: String, likes: Boolean?): ClientResult<ItemUserData> = catalog.request(
        account,
        "UserItems/${item.encodeURLPathPart()}/Rating",
        if (likes == null) emptyMap() else mapOf("likes" to likes.toString()),
        if (likes == null) HttpMethod.Delete else HttpMethod.Post
    )

    /** Episode one of season one, past the specials and anything the library doesn't have. */
    suspend fun firstEpisode(account: Account, series: String): ClientResult<MediaItem?> {
        val seasons = when (val answer = catalog.seasons(account, series)) {
            is ClientResult.Failure -> return answer
            is ClientResult.Success -> answer.value.items
        }
        for (season in seasons.sortedBy { it.indexNumber?.takeIf { number -> number > 0 } ?: Int.MAX_VALUE }) {
            when (val answer = catalog.episodes(account, series, season.id)) {
                is ClientResult.Failure -> return answer
                is ClientResult.Success -> answer.value.items.firstOrNull { !it.isMissing }?.let { return ClientResult.Success(it) }
            }
        }
        return ClientResult.Success(null)
    }
}
