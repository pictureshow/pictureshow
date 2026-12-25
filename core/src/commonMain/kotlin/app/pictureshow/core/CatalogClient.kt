/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import io.ktor.client.HttpClient
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.URLBuilder
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

interface CatalogService {
    suspend fun displayPreferences(account: Account): ClientResult<JsonObject> =
        // Not shown: the layout is then this device's own (HomePreferencesStore).
        ClientResult.Failure(ClientError(ErrorKind.SERVER, "Server display preferences are unavailable."))

    suspend fun saveDisplayPreferences(account: Account, document: JsonObject): ClientResult<Unit> =
        // Not shown: the layout is then this device's own (HomePreferencesStore).
        ClientResult.Failure(ClientError(ErrorKind.SERVER, "Server display preferences are unavailable."))

    suspend fun facets(account: Account, parentId: String): ClientResult<LibraryFacets> = ClientResult.Success(LibraryFacets())

    /** The audio and subtitle languages [library] holds. Servers before 12 don't say. */
    suspend fun languages(account: Account, library: MediaItem): ClientResult<LibraryLanguages> = ClientResult.Success(LibraryLanguages())

    suspend fun namedItems(
        account: Account,
        kind: String,
        parentId: String = "",
        term: String = "",
        startIndex: Int = 0
    ): ClientResult<ItemPage> = ClientResult.Success(ItemPage())

    suspend fun views(account: Account): ClientResult<ItemPage>

    suspend fun resume(account: Account): ClientResult<ItemPage>

    /** Resumable titles scoped to one library (Movies or TV Shows Recommended tab). */
    suspend fun libraryResume(account: Account, parentId: String): ClientResult<ItemPage> = ClientResult.Success(ItemPage())

    suspend fun nextUp(account: Account, seriesId: String? = null): ClientResult<ItemPage>

    /** Next up episodes scoped to one TV library (TV Shows Recommended tab). */
    suspend fun libraryNextUp(account: Account, parentId: String): ClientResult<ItemPage> = ClientResult.Success(ItemPage())

    /** SET-29: Next up by the viewer's own rule, everywhere or in one TV library. */
    suspend fun nextUpRow(account: Account, rule: NextUpRule, parentId: String = ""): ClientResult<ItemPage> =
        if (parentId.isBlank()) nextUp(account) else libraryNextUp(account, parentId)

    /** SET-28: a film's or show's own theme songs; a season's are its show's. */
    suspend fun themeSongs(account: Account, itemId: String): ClientResult<ItemPage> = ClientResult.Success(ItemPage())

    /** Favorite people for the Favorites destination (View 26). */
    suspend fun favoritePeople(account: Account, limit: Int = 60): ClientResult<ItemPage> = ClientResult.Success(ItemPage())

    suspend fun latest(account: Account, parentId: String): ClientResult<List<MediaItem>>

    suspend fun items(account: Account, query: BrowseQuery): ClientResult<ItemPage>

    /**
     * BROWSE-05: every title's id and sort name under [query]'s scope, filters and sort, in the grid's order, for the
     * letter rail. No images or user data; the rail never filters, so the grid itself keeps paging normally.
     */
    suspend fun sortNames(account: Account, query: BrowseQuery): ClientResult<ItemPage> = ClientResult.Success(ItemPage())

    suspend fun item(account: Account, id: String): ClientResult<MediaItem>

    suspend fun seasons(account: Account, seriesId: String): ClientResult<ItemPage>

    suspend fun episodes(account: Account, seriesId: String, seasonId: String): ClientResult<ItemPage>

    /** CAT-36: up to [limit] episodes that follow [itemId] in its season; a season can hold thousands, so never all of it. */
    suspend fun episodesAfter(account: Account, seriesId: String, seasonId: String, itemId: String, limit: Int): ClientResult<ItemPage> =
        ClientResult.Success(ItemPage())

    /**
     * [at] is when the viewer marked it watched (ISO 8601, UTC). Without it the server leaves an older date alone, and another device
     * can't tell whether the mark or a place it still holds is newer. The end of a playback sends none: the server dated its start.
     */
    suspend fun played(account: Account, id: String, value: Boolean, at: String? = null): ClientResult<ItemUserData>

    suspend fun favorite(account: Account, id: String, value: Boolean): ClientResult<ItemUserData>

    /** HOME-32: moves the resume point and nothing else: played, the play count and the dates stay as they are. */
    suspend fun resumePoint(account: Account, id: String, positionTicks: Long): ClientResult<ItemUserData> =
        ClientResult.Failure(ClientError(ErrorKind.SERVER, tr("The server can't change where you stopped.")))

    /** CAT-30..32. Optional rows: a server without them answers with nothing rather than an error page. */
    suspend fun localTrailers(account: Account, id: String): ClientResult<List<MediaItem>> = ClientResult.Success(emptyList())

    suspend fun specialFeatures(account: Account, id: String): ClientResult<List<MediaItem>> = ClientResult.Success(emptyList())

    suspend fun similar(account: Account, id: String): ClientResult<ItemPage> = ClientResult.Success(ItemPage())

    /** SAVER-01: titles with backdrops, in the server's random order. */
    suspend fun screensaverItems(account: Account): ClientResult<ItemPage> = ClientResult.Success(ItemPage())

    /** The server's parental rating names and their ages, for a rating ceiling (SAVER-01). */
    suspend fun parentalRatings(account: Account): ClientResult<List<ParentalRating>> = ClientResult.Success(emptyList())

    /** PHOTO-01: the photos in one folder, in the folder's browse order. */
    suspend fun photos(account: Account, parentId: String, sortBy: String, descending: Boolean): ClientResult<ItemPage> =
        ClientResult.Success(ItemPage())

    /** HOME-15: viewer-scoped movie recommendation rows (`/Movies/Recommendations`). */
    suspend fun movieRecommendations(
        account: Account,
        parentId: String = "",
        categoryLimit: Int = 4,
        itemLimit: Int = 12
    ): ClientResult<List<MovieRecommendation>> = ClientResult.Success(emptyList())

    /** Viewer-scoped library suggestions (`/Items/Suggestions`, e.g. empty Search before typing). */
    suspend fun suggestions(account: Account, itemTypes: String = "Movie,Series", limit: Int = 16): ClientResult<ItemPage> =
        ClientResult.Success(ItemPage())

    /** Viewer-scoped watch/favorite history items including People and Genres for personal discovery. */
    suspend fun historyItems(
        account: Account,
        parentId: String = "",
        includeItemTypes: String,
        filters: String = "IsPlayed",
        sortBy: String = "DatePlayed",
        limit: Int = 24
    ): ClientResult<ItemPage> = ClientResult.Success(ItemPage())

    /** Viewer-scoped batch item lookup including Genres and People (e.g. hydrating started series). */
    suspend fun itemsWithPeople(account: Account, ids: List<String>): ClientResult<ItemPage> = ClientResult.Success(ItemPage())

    /** Viewer-scoped Next Up without the default recency cutoff, to find shows started and left. */
    suspend fun nextUpAll(account: Account, parentId: String = "", limit: Int = 30): ClientResult<ItemPage> =
        ClientResult.Success(ItemPage())
}

@kotlinx.serialization.Serializable
data class ParentalRating(
    @kotlinx.serialization.SerialName("Name") val name: String = "",
    @kotlinx.serialization.SerialName("Value") val value: Int? = null
)

internal class CatalogClient(private val client: HttpClient, private val identity: ClientIdentity) : CatalogService {
    // Jellyfin's optional DTO properties may be omitted or explicitly null.
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    override suspend fun displayPreferences(account: Account): ClientResult<JsonObject> =
        request(account, "DisplayPreferences/usersettings", mapOf("client" to "pictureshow"))

    override suspend fun saveDisplayPreferences(account: Account, document: JsonObject): ClientResult<Unit> =
        request(account, "DisplayPreferences/usersettings", mapOf("client" to "pictureshow"), HttpMethod.Post, document.toString())

    override suspend fun facets(account: Account, parentId: String): ClientResult<LibraryFacets> {
        // Metadata endpoints can enumerate a denied parent on Jellyfin 12. Check the item route first.
        val parent = request<MediaItem>(account, "Items/${parentId.encodeURLPathPart()}")
        if (parent is ClientResult.Failure) return parent
        return request(account, "Items/Filters", mapOf("parentId" to parentId))
    }

    override suspend fun languages(account: Account, library: MediaItem): ClientResult<LibraryLanguages> = request(
        account,
        "Items/Filters2",
        mapOf(
            "parentId" to library.id,
            "recursive" to "true",
            "includeItemTypes" to when (library.collectionType) {
                "movies" -> "Movie"
                "tvshows" -> "Series"
                else -> null
            }
        )
    )

    override suspend fun namedItems(
        account: Account,
        kind: String,
        parentId: String,
        term: String,
        startIndex: Int
    ): ClientResult<ItemPage> {
        if (parentId.isNotBlank()) {
            val parent = request<MediaItem>(account, "Items/${parentId.encodeURLPathPart()}")
            if (parent is ClientResult.Failure) return parent
        }
        require(kind in setOf("Genres", "Studios", "Persons", "BoxSet", "Playlist"))
        val path = if (kind in setOf("BoxSet", "Playlist")) "Items" else kind
        return request(
            account,
            path,
            mapOf(
                "parentId" to parentId.takeIf { it.isNotBlank() },
                "searchTerm" to term.takeIf { it.isNotBlank() },
                "startIndex" to startIndex.coerceAtLeast(0).toString(),
                "limit" to "60",
                "recursive" to "true",
                "includeItemTypes" to kind.takeIf { path == "Items" },
                "fields" to "Settings".takeIf { kind == "BoxSet" },
                "sortBy" to "SortName"
            )
        )
    }

    override suspend fun views(account: Account): ClientResult<ItemPage> = request(
        account,
        "UserViews",
        mapOf(
            "fields" to CARD_FIELDS,
            "includeHidden" to "true"
        )
    )

    override suspend fun resume(account: Account): ClientResult<ItemPage> = request(
        account,
        "UserItems/Resume",
        mapOf("mediaTypes" to "Video", "limit" to "24", "fields" to RESUME_CARD_FIELDS)
    )

    override suspend fun libraryResume(account: Account, parentId: String): ClientResult<ItemPage> = request(
        account,
        "UserItems/Resume",
        mapOf("parentId" to parentId, "mediaTypes" to "Video", "limit" to "20", "fields" to RESUME_CARD_FIELDS)
    )

    override suspend fun nextUp(account: Account, seriesId: String?): ClientResult<ItemPage> = request(
        account,
        "Shows/NextUp",
        // Trickplay: a Next up episode with a saved position joins Continue watching as a resume (HOME-12) and shows
        // its resume frame there (CAT-02c).
        mapOf("limit" to "24", "fields" to RESUME_CARD_FIELDS, "seriesId" to seriesId)
    )

    override suspend fun libraryNextUp(account: Account, parentId: String): ClientResult<ItemPage> = request(
        account,
        "Shows/NextUp",
        mapOf("parentId" to parentId, "limit" to "20", "fields" to CARD_FIELDS)
    )

    override suspend fun nextUpRow(account: Account, rule: NextUpRule, parentId: String): ClientResult<ItemPage> = request(
        account,
        "Shows/NextUp",
        if (parentId.isBlank()) {
            mapOf("limit" to "24", "fields" to RESUME_CARD_FIELDS)
        } else {
            mapOf("parentId" to parentId, "limit" to "20", "fields" to CARD_FIELDS)
        } + rule.parameters(Clock.System.now())
    )

    override suspend fun themeSongs(account: Account, itemId: String): ClientResult<ItemPage> =
        request(account, "Items/${itemId.encodeURLPathPart()}/ThemeSongs", mapOf("inheritFromParent" to "true"))

    override suspend fun favoritePeople(account: Account, limit: Int): ClientResult<ItemPage> = request(
        account,
        "Persons",
        mapOf(
            "isFavorite" to "true",
            "limit" to limit.coerceIn(1, 200).toString(),
            "enableTotalRecordCount" to "true",
            "fields" to CARD_FIELDS
        )
    )

    override suspend fun latest(account: Account, parentId: String): ClientResult<List<MediaItem>> = when (
        // /Items/Latest can return children from an inaccessible parent on Jellyfin 12.
        // The ordinary browse query enforces parent access, tags and rating policy.
        val result =
            items(
                account,
                BrowseQuery(
                    parentId,
                    includeItemTypes = "Movie,Series",
                    recursive = true,
                    sortBy = "DateCreated",
                    descending = true,
                    limit = 24
                )
            )
    ) {
        is ClientResult.Success -> ClientResult.Success(result.value.items)
        is ClientResult.Failure -> result
    }

    override suspend fun items(account: Account, query: BrowseQuery): ClientResult<ItemPage> = request(
        account,
        "Items",
        if (query.ids.isNotEmpty()) {
            mapOf(
                "ids" to query.ids.joinToString(","),
                "limit" to query.limit.coerceIn(1, 200).toString(),
                "enableUserData" to "true",
                "fields" to (query.fields ?: "ChildCount,RecursiveItemCount"),
                "enableImages" to "false".takeIf { query.fields != null }
            )
        } else {
            mapOf(
                "parentId" to query.parentId.takeIf { it.isNotBlank() },
                "recursive" to query.recursive.toString(),
                "includeItemTypes" to query.includeItemTypes,
                // Blank asks for the parent's own order: a playlist's as it was made, a collection's as its owner chose.
                "sortBy" to query.sortBy.takeIf(String::isNotBlank),
                "sortOrder" to if (query.descending) "Descending" else "Ascending",
                "startIndex" to query.startIndex.coerceAtLeast(0).toString(),
                "limit" to query.limit.coerceIn(1, 200).toString(),
                "enableTotalRecordCount" to (query.fields == null).toString(),
                "enableUserData" to "true".takeIf { query.fields != null },
                "fields" to (query.fields ?: if (includesBoxSet(query.includeItemTypes)) "$CARD_FIELDS,Settings" else CARD_FIELDS),
                "enableImages" to "false".takeIf { query.fields != null }
            ) + query.filters.parameters(shows = query.includeItemTypes == "Series")
        }
    )

    override suspend fun sortNames(account: Account, query: BrowseQuery): ClientResult<ItemPage> = request(
        account,
        "Items",
        mapOf(
            "parentId" to query.parentId.takeIf { it.isNotBlank() },
            "recursive" to query.recursive.toString(),
            "includeItemTypes" to query.includeItemTypes,
            "sortBy" to query.sortBy,
            "sortOrder" to if (query.descending) "Descending" else "Ascending",
            "fields" to "SortName",
            "enableImages" to "false",
            "enableUserData" to "false",
            "limit" to SORT_NAME_LIMIT.toString()
        ) + query.filters.parameters(shows = query.includeItemTypes == "Series")
    )

    override suspend fun item(account: Account, id: String): ClientResult<MediaItem> {
        val detail = request<MediaItem>(account, "Items/${id.encodeURLPathPart()}")
        if (detail !is ClientResult.Success ||
            detail.value.type !in
            listOf(
                "Movie", "Episode", "Video", "Series", "Season", "BoxSet", "Playlist", "Folder", "CollectionFolder",
                "MusicAlbum", "Audio"
            )
        ) {
            return detail
        }
        // Jellyfin 12 can project a different UserData key for a single item. Use the same batch
        // projection as catalog grids and Continue watching, including parent counts.
        // Scope it to this item without a row limit; keep the full detail metadata.
        return when (val batch = request<ItemPage>(account, "Items", mapOf("ids" to id))) {
            // Playable resume/watched state is just as sensitive as parent counts. The primary
            // projection may be ambiguous, so any failed batch read must retain the Retry barrier.
            is ClientResult.Failure -> batch

            is ClientResult.Success -> batch.value.items.firstOrNull { it.id == id }?.let {
                ClientResult.Success(detail.value.copy(userData = it.userData))
            } ?: catalogFailure(ErrorKind.INVALID_RESPONSE, tr("The server did not return this item's current state. Try again."))
        }
    }

    override suspend fun seasons(account: Account, seriesId: String): ClientResult<ItemPage> = request(
        account,
        "Shows/${seriesId.encodeURLPathPart()}/Seasons",
        mapOf("fields" to CARD_FIELDS)
    )

    override suspend fun episodes(account: Account, seriesId: String, seasonId: String): ClientResult<ItemPage> = request(
        account,
        "Shows/${seriesId.encodeURLPathPart()}/Episodes",
        mapOf("seasonId" to seasonId, "fields" to RESUME_CARD_FIELDS)
    )

    override suspend fun episodesAfter(
        account: Account,
        seriesId: String,
        seasonId: String,
        itemId: String,
        limit: Int
    ): ClientResult<ItemPage> = when (
        val page = request<ItemPage>(
            account,
            "Shows/${seriesId.encodeURLPathPart()}/Episodes",
            // The server starts at the named episode itself, so one more is read and that one dropped.
            mapOf(
                "seasonId" to seasonId,
                "startItemId" to itemId,
                "limit" to (limit + 1).toString(),
                "isMissing" to "false",
                "fields" to CARD_FIELDS
            )
        )
    ) {
        is ClientResult.Failure -> page
        is ClientResult.Success -> ClientResult.Success(page.value.copy(items = page.value.items.filter { it.id != itemId }.take(limit)))
    }

    override suspend fun played(account: Account, id: String, value: Boolean, at: String?): ClientResult<ItemUserData> = request(
        account,
        "UserPlayedItems/${id.encodeURLPathPart()}",
        if (value && at != null) mapOf("datePlayed" to at) else emptyMap(),
        method = if (value) HttpMethod.Post else HttpMethod.Delete
    )

    override suspend fun favorite(account: Account, id: String, value: Boolean): ClientResult<ItemUserData> = request(
        account,
        "UserFavoriteItems/${id.encodeURLPathPart()}",
        method = if (value) HttpMethod.Post else HttpMethod.Delete
    )

    override suspend fun resumePoint(account: Account, id: String, positionTicks: Long): ClientResult<ItemUserData> = request(
        account,
        "UserItems/${id.encodeURLPathPart()}/UserData",
        method = HttpMethod.Post,
        body = buildJsonObject { put("PlaybackPositionTicks", positionTicks) }.toString()
    )

    override suspend fun localTrailers(account: Account, id: String): ClientResult<List<MediaItem>> =
        request(account, "Items/${id.encodeURLPathPart()}/LocalTrailers")

    override suspend fun specialFeatures(account: Account, id: String): ClientResult<List<MediaItem>> =
        request(account, "Items/${id.encodeURLPathPart()}/SpecialFeatures")

    override suspend fun similar(account: Account, id: String): ClientResult<ItemPage> =
        request(account, "Items/${id.encodeURLPathPart()}/Similar", mapOf("limit" to "16", "fields" to CARD_FIELDS))

    override suspend fun screensaverItems(account: Account): ClientResult<ItemPage> = request(
        account,
        "Items",
        mapOf(
            "includeItemTypes" to "Movie,Series",
            "recursive" to "true",
            "imageTypes" to "Backdrop",
            "sortBy" to "Random",
            "limit" to "40",
            "fields" to "OfficialRating"
        )
    )

    override suspend fun parentalRatings(account: Account): ClientResult<List<ParentalRating>> =
        request(account, "Localization/ParentalRatings")

    override suspend fun photos(account: Account, parentId: String, sortBy: String, descending: Boolean): ClientResult<ItemPage> = request(
        account,
        "Items",
        mapOf(
            "parentId" to parentId,
            "includeItemTypes" to "Photo",
            "sortBy" to sortBy,
            "sortOrder" to if (descending) "Descending" else "Ascending",
            "limit" to "1000"
        )
    )

    override suspend fun movieRecommendations(
        account: Account,
        parentId: String,
        categoryLimit: Int,
        itemLimit: Int
    ): ClientResult<List<MovieRecommendation>> = request(
        account,
        "Movies/Recommendations",
        mapOf(
            "parentId" to parentId.takeIf { it.isNotBlank() },
            "categoryLimit" to categoryLimit.coerceIn(1, 10).toString(),
            "itemLimit" to itemLimit.coerceIn(1, 30).toString(),
            "fields" to CARD_FIELDS
        )
    )

    override suspend fun suggestions(account: Account, itemTypes: String, limit: Int): ClientResult<ItemPage> = request(
        account,
        "Items/Suggestions",
        mapOf(
            "type" to itemTypes,
            "limit" to limit.coerceIn(1, 50).toString(),
            "fields" to CARD_FIELDS
        )
    )

    override suspend fun historyItems(
        account: Account,
        parentId: String,
        includeItemTypes: String,
        filters: String,
        sortBy: String,
        limit: Int
    ): ClientResult<ItemPage> = request(
        account,
        "Items",
        mapOf(
            "parentId" to parentId.takeIf { it.isNotBlank() },
            "recursive" to "true",
            "includeItemTypes" to includeItemTypes,
            "filters" to filters.takeIf { it.isNotBlank() },
            "sortBy" to sortBy,
            "sortOrder" to "Descending",
            "limit" to limit.coerceIn(1, 100).toString(),
            "fields" to "$CARD_FIELDS,People"
        )
    )

    override suspend fun itemsWithPeople(account: Account, ids: List<String>): ClientResult<ItemPage> {
        val clean = ids.filter(String::isNotBlank).distinct().take(50)
        if (clean.isEmpty()) return ClientResult.Success(ItemPage())
        return request(
            account,
            "Items",
            mapOf(
                "ids" to clean.joinToString(","),
                "limit" to clean.size.toString(),
                "fields" to "$CARD_FIELDS,People"
            )
        )
    }

    override suspend fun nextUpAll(account: Account, parentId: String, limit: Int): ClientResult<ItemPage> = request(
        account,
        "Shows/NextUp",
        mapOf(
            "parentId" to parentId.takeIf { it.isNotBlank() },
            "nextUpDateCutoff" to "1970-01-01T00:00:00Z",
            "enableResumable" to "false",
            "limit" to limit.coerceIn(1, 50).toString(),
            "fields" to CARD_FIELDS
        )
    )

    internal suspend inline fun <reified T> request(
        account: Account,
        path: String,
        parameters: Map<String, String?> = emptyMap(),
        method: HttpMethod = HttpMethod.Get,
        body: String? = null
    ): ClientResult<T> = try {
        withTimeoutOrNull(ApiTimeouts.REQUEST_MILLIS) {
            val response = client.request("${account.server.url.trimEnd('/')}/$path") {
                this.method = method
                if (body != null) {
                    contentType(ContentType.Application.Json)
                    setBody(body)
                }
                headers.append(HttpHeaders.Authorization, AuthorizationHeader.build(identity.forAccount(account), account.accessToken))
                url.parameters.append("userId", account.user.id)
                parameters.forEach { (name, value) -> if (value != null) url.parameters.append(name, value) }
            }
            when (response.status.value) {
                in 200..299 -> ClientResult.Success(
                    if (T::class == Unit::class) Unit as T else json.decodeFromString<T>(response.bodyAsText())
                )

                401 -> catalogFailure(ErrorKind.EXPIRED, tr("Your session has expired. Sign in again."))

                else -> ClientResult.Failure(
                    ClientError(
                        ErrorKind.SERVER,
                        tr("The server could not complete the request ({status}).", "status" to response.status.value),
                        response.status.value
                    )
                )
            }
        } ?: catalogFailure(ErrorKind.NETWORK, tr("The server took too long to respond. Try again."))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: SerializationException) {
        catalogFailure(ErrorKind.INVALID_RESPONSE, tr("The server returned an unreadable response."))
    } catch (_: IllegalArgumentException) {
        catalogFailure(ErrorKind.INVALID_RESPONSE, tr("The server returned an incomplete response."))
    } catch (_: Exception) {
        catalogFailure(ErrorKind.NETWORK, tr("Could not reach the server. Check your connection and try again."))
    }

    private companion object {
        const val CARD_FIELDS = "Overview,Genres,PrimaryImageAspectRatio,ChildCount,RecursiveItemCount,MediaSourceCount"
        const val RESUME_CARD_FIELDS = "$CARD_FIELDS,Trickplay"
        const val SORT_NAME_LIMIT = 10000
    }
}

private fun catalogFailure(kind: ErrorKind, message: String) = ClientResult.Failure(ClientError(kind, message))

/** Image GET is public in the server API; no access token is put in URLs or image cache keys. */
fun imageUrl(server: Server, item: MediaItem, width: Int, height: Int? = null, wide: Boolean = false): String? {
    if (artworkWithheld(item)) return null
    val image = cardImage(item, wide) ?: return null
    return URLBuilder("${server.url.trimEnd('/')}/Items/${image.itemId.encodeURLPathPart()}/Images/${image.type}").apply {
        parameters.append("tag", image.tag)
        parameters.append("maxWidth", width.coerceAtLeast(1).toString())
        if (height != null) parameters.append("maxHeight", height.coerceAtLeast(1).toString())
        parameters.append("quality", "85")
    }.buildString()
}

/**
 * CAT-30a: the title's second backdrop, for its online trailers' cards; null when the server has only the one behind the
 * page, which would make the card look like the page.
 */
fun secondBackdropUrl(server: Server, title: MediaItem, width: Int): String? {
    if (artworkWithheld(title)) return null
    val tag = title.backdropImageTags.getOrNull(1)?.takeIf { it.isNotBlank() && it != title.backdropImageTags.first() } ?: return null
    return URLBuilder("${server.url.trimEnd('/')}/Items/${title.id.encodeURLPathPart()}/Images/Backdrop/1").apply {
        parameters.append("tag", tag)
        parameters.append("maxWidth", width.coerceAtLeast(1).toString())
        parameters.append("quality", "85")
    }.buildString()
}

/**
 * ACCESS-01: aggregate library/metadata containers get neutral artwork because Jellyfin can auto-generate collages
 * containing children this viewer cannot access, and public image GET does not enforce viewer policy. Jellyfin's
 * `CollectionImageProvider` builds an unfiltered child collage only for locked collections (`LockData == true`), never
 * for unlocked ones (`LockData == false`), so a BoxSet shows its artwork only when the server explicitly reports
 * `LockData == false` (locked or missing fails closed to neutral art).
 */
fun artworkWithheld(item: MediaItem): Boolean =
    item.type in setOf("CollectionFolder", "UserView", "Folder", "Playlist", "Genre", "MusicGenre", "Studio") ||
        (item.type == "BoxSet" && item.lockData != false) ||
        !item.collectionType.isNullOrBlank()

internal fun includesBoxSet(includeItemTypes: String?): Boolean =
    includeItemTypes?.split(',')?.any { it.trim().equals("BoxSet", ignoreCase = true) } == true

private typealias ItemImage = ImageRef

/** The image a card shows (before the container rule in [imageUrl]); also picks the BlurHash its placeholder draws. */
fun cardImage(item: MediaItem, wide: Boolean): ImageRef? {
    fun own(type: String) = item.imageTags[type]?.takeIf(String::isNotBlank)?.let { ItemImage(item.id, type, it) }
    fun backdrop(): ItemImage? {
        val ownTag = item.backdropImageTags.firstOrNull()?.takeIf(String::isNotBlank)
        if (ownTag != null) return ItemImage(item.id, "Backdrop", ownTag)
        val parent = item.parentBackdropItemId
        val tag = item.parentBackdropImageTags.firstOrNull()?.takeIf(String::isNotBlank)
        return if (parent != null && tag != null) ItemImage(parent, "Backdrop", tag) else null
    }
    fun parentThumb(): ItemImage? {
        val id = item.parentThumbItemId
        val tag = item.parentThumbImageTag?.takeIf(String::isNotBlank)
        return if (id != null && tag != null) ItemImage(id, "Thumb", tag) else null
    }
    val wideCard = wide || item.type == "Episode"
    if (wideCard) {
        val ownImage = own("Thumb") ?: if (item.type == "Episode") own("Primary") else null
        return ownImage ?: backdrop() ?: parentThumb() ?: own("Primary")
    }
    val primary = own("Primary")
    if (primary != null) return primary
    // A track usually has no art of its own and shows its album's.
    if (!item.albumId.isNullOrBlank() && !item.albumPrimaryImageTag.isNullOrBlank()) {
        return ItemImage(item.albumId, "Primary", item.albumPrimaryImageTag)
    }
    if (item.seriesId != null && !item.seriesPrimaryImageTag.isNullOrBlank()) {
        return ItemImage(item.seriesId, "Primary", item.seriesPrimaryImageTag)
    }
    return backdrop() ?: own("Thumb")
}
