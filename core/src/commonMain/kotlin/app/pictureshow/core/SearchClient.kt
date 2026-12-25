/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import io.ktor.client.HttpClient
import io.ktor.http.encodeURLPathPart

const val SEARCH_QUERY_LIMIT = 200
fun normalizeSearch(query: String): String = query.trim().take(SEARCH_QUERY_LIMIT).trimEnd()

enum class SearchKind(val itemType: String) {
    MOVIES("Movie"),
    SHOWS("Series"),
    EPISODES("Episode"),
    PEOPLE("Person"),
    COLLECTIONS("BoxSet"),
    PLAYLISTS("Playlist"),

    // Music groups come after every video and people group, so video results always lead on TV.
    ALBUMS("MusicAlbum"),
    ARTISTS("MusicArtist"),
    SONGS("Audio");

    val title: String
        get() = when (this) {
            MOVIES -> tr("Movies")
            // For translators: series on television, a heading over them.
            SHOWS -> tr("Shows")
            EPISODES -> tr("Episodes")
            PEOPLE -> tr("People")
            COLLECTIONS -> tr("Collections")
            PLAYLISTS -> tr("Playlists")
            ALBUMS -> tr("Albums")
            ARTISTS -> tr("Artists")
            SONGS -> tr("Songs")
        }
}

interface SearchService {
    suspend fun searchAncestors(account: Account, itemId: String): ClientResult<List<MediaItem>> =
        // Not shown: the cards then go without their library's name.
        ClientResult.Failure(ClientError(ErrorKind.SERVER, "Library information is unavailable."))

    suspend fun search(account: Account, query: String, kind: SearchKind): ClientResult<ItemPage>

    suspend fun personItems(account: Account, personId: String, startIndex: Int = 0, limit: Int = 60): ClientResult<ItemPage>
}

/** Separate queries prevent music and high-volume types from crowding video results out of the limit. */
internal class SearchClient(client: HttpClient, identity: ClientIdentity) : SearchService {
    private val transport = CatalogClient(client, identity)

    override suspend fun searchAncestors(account: Account, itemId: String): ClientResult<List<MediaItem>> =
        transport.request(account, "Items/${itemId.encodeURLPathPart()}/Ancestors")

    override suspend fun search(account: Account, query: String, kind: SearchKind): ClientResult<ItemPage> {
        val term = normalizeSearch(query)
        if (term.length < 2) return ClientResult.Success(ItemPage())
        val parameters = mutableMapOf("searchTerm" to term, "limit" to "24")
        if (kind == SearchKind.ARTISTS) {
            parameters += mapOf("enableTotalRecordCount" to "true", "fields" to SEARCH_CARD_FIELDS)
        } else if (kind != SearchKind.PEOPLE) {
            parameters += mapOf(
                "recursive" to "true",
                "includeItemTypes" to kind.itemType,
                "enableTotalRecordCount" to "true",
                "fields" to when (kind) {
                    SearchKind.SONGS -> "$SEARCH_CARD_FIELDS,$MUSIC_TRACK_FIELDS"
                    SearchKind.COLLECTIONS -> "$SEARCH_CARD_FIELDS,Settings"
                    else -> SEARCH_CARD_FIELDS
                }
            )
        }
        // Artists aren't library items: /Items searches them badly, and /Artists is where the browse tabs read them.
        val path = when (kind) {
            SearchKind.PEOPLE -> "Persons"
            SearchKind.ARTISTS -> "Artists"
            else -> "Items"
        }
        return transport.request(account, path, parameters)
    }

    override suspend fun personItems(account: Account, personId: String, startIndex: Int, limit: Int): ClientResult<ItemPage> =
        transport.request(
            account,
            "Items",
            mapOf(
                "personIds" to personId,
                "recursive" to "true",
                // CAT-17a: a guest star is credited on episodes only; filmographyRows folds them into their series.
                "includeItemTypes" to "Movie,Series,Episode",
                "sortBy" to "ProductionYear,SortName",
                "sortOrder" to "Descending",
                "startIndex" to startIndex.coerceAtLeast(0).toString(),
                "limit" to limit.coerceIn(1, 200).toString(),
                "enableTotalRecordCount" to "true",
                "fields" to SEARCH_CARD_FIELDS
            )
        )
}

internal const val MUSIC_TRACK_FIELDS = "SortName,ParentId"
internal const val SEARCH_CARD_FIELDS =
    "PrimaryImageAspectRatio,ProductionYear,Overview,Genres,ChildCount,RecursiveItemCount,MediaSourceCount"

/** What a search card shows, for [searchDuplicateLabels]. */
data class SearchLabelItem(
    val id: String,
    val type: String? = null,
    val name: String? = null,
    val year: Int? = null,
    val seriesName: String? = null
)

/**
 * Which search results need their library named, because another result of the same kind shows the same card text: the
 * same title, year and (for episodes) series. Two copies of one film in two libraries are otherwise identical cards
 * (CAT-14a). People are never labelled with a library. Returned in input order.
 */
fun searchDuplicateLabels(items: List<SearchLabelItem>): List<String> {
    fun norm(s: String?) = (s ?: "").trim().replace(Regex("\\s+"), " ").lowercase()
    fun key(i: SearchLabelItem) = listOf(i.type ?: "", norm(i.name), i.year?.toString() ?: "", norm(i.seriesName)).joinToString("\u0000")
    val counts = items.filter { it.type != "Person" && norm(it.name).isNotEmpty() }.groupingBy(::key).eachCount()
    return items.filter { (counts[key(it)] ?: 0) > 1 }.map { it.id }
}

/** CAT-38: what a viewer narrows results to. Collections stay under All. */
enum class SearchType(private val kinds: Set<SearchKind>) {
    All(SearchKind.entries.toSet()),
    Movies(setOf(SearchKind.MOVIES)),
    Shows(setOf(SearchKind.SHOWS)),
    Episodes(setOf(SearchKind.EPISODES)),
    People(setOf(SearchKind.PEOPLE)),
    Playlists(setOf(SearchKind.PLAYLISTS)),
    Music(setOf(SearchKind.ALBUMS, SearchKind.ARTISTS, SearchKind.SONGS));

    val label: String
        get() = when (this) {
            // For translators: search results of every kind.
            All -> trIn("titles", "All")
            Movies -> tr("Movies")
            Shows -> tr("Shows")
            Episodes -> tr("Episodes")
            People -> tr("People")
            Playlists -> tr("Playlists")
            Music -> tr("Music")
        }

    /** [row] is one of [searchRows]', whose key is its kind. */
    fun holds(row: HomeRow): Boolean = this == All || kinds.any { it.name == row.key }
}

/** The types these results hold, after All; none when there is nothing to choose between. */
fun searchTypes(rows: List<HomeRow>): List<SearchType> = SearchType.entries.drop(1).filter { type -> rows.any(type::holds) }
    .takeIf { it.size > 1 }?.let { listOf(SearchType.All) + it }.orEmpty()

/** The rows of [type]; a type the results no longer hold (a newer query) shows everything again. */
fun narrowedSearch(rows: List<HomeRow>, type: SearchType): List<HomeRow> = if (type in searchTypes(rows)) rows.filter(type::holds) else rows
