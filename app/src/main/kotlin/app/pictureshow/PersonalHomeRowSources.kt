/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.Account
import app.pictureshow.core.BrowseQuery
import app.pictureshow.core.ClientResult
import app.pictureshow.core.HomeRow
import app.pictureshow.core.LibraryFilters
import app.pictureshow.core.MediaItem
import app.pictureshow.core.OPTIONAL_HOME_ROWS
import app.pictureshow.core.becauseYouWatchedRow
import app.pictureshow.core.continueSeriesIds
import app.pictureshow.core.continueSeriesItems
import app.pictureshow.core.isHomeRowVisible
import app.pictureshow.core.movieRecommendationRows
import app.pictureshow.core.topCastFromHistory
import app.pictureshow.core.topGenresFromHistory
import app.pictureshow.core.tr
import app.pictureshow.core.unwatchedGenrePicks
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

internal const val HOME_ROW_BECAUSE_YOU_WATCHED = "personal:because-you-watched"
internal const val HOME_ROW_TOP_GENRES = "personal:top-genres"
internal const val HOME_ROW_CONTINUE_SERIES = "personal:continue-series"
internal const val HOME_ROW_PEOPLE = "personal:people"

/**
 * HOME-15: optional personalized Home rows plugged into HOME-14's per-row loader. Each source returns immediately
 * with zero network calls while off (the default), and loads on its own coroutine without holding back top rows when
 * enabled in Edit Home.
 */
internal fun personalHomeRowSources(): List<HomeRowSource> = listOf(
    HomeRowSource(HOME_ROW_BECAUSE_YOU_WATCHED) {
        if (!isHomeRowVisible(HOME_ROW_BECAUSE_YOU_WATCHED, preferences)) return@HomeRowSource ClientResult.Success(emptyList())
        loadHomeBecauseYouWatched(account, session)
    },
    HomeRowSource(HOME_ROW_TOP_GENRES) {
        if (!isHomeRowVisible(HOME_ROW_TOP_GENRES, preferences)) return@HomeRowSource ClientResult.Success(emptyList())
        loadHomeTopGenreRow(account, session)
    },
    HomeRowSource(HOME_ROW_CONTINUE_SERIES) {
        if (!isHomeRowVisible(HOME_ROW_CONTINUE_SERIES, preferences)) return@HomeRowSource ClientResult.Success(emptyList())
        loadContinueSeriesRow(account, session, parentId = "", hiddenSeries = preferences.hiddenSeries, key = HOME_ROW_CONTINUE_SERIES)
    },
    HomeRowSource(HOME_ROW_PEOPLE) {
        if (!isHomeRowVisible(HOME_ROW_PEOPLE, preferences)) return@HomeRowSource ClientResult.Success(emptyList())
        loadTopCastRow(account, session, parentId = "", isTv = null, key = HOME_ROW_PEOPLE)
    }
)

/** Shared viewer-scoped loader for Movies "Because you watched X" rows (Recommended tab and Home). */
internal suspend fun loadMovieBecauseYouWatchedRows(
    account: Account,
    session: CatalogSession,
    parentId: String,
    keyPrefix: String,
    maxRows: Int
): ClientResult<List<HomeRow>> = coroutineScope {
    val recsResult = session.call(account) {
        movieRecommendations(account, parentId = parentId, categoryLimit = maxRows + 2, itemLimit = 12)
    }
    val fromServer = (recsResult as? ClientResult.Success)?.value.orEmpty()
    val rows = movieRecommendationRows(fromServer, keyPrefix = keyPrefix, maxRows = maxRows)
    if (rows.isNotEmpty()) return@coroutineScope ClientResult.Success(rows)

    // Fallback when Jellyfin's /Movies/Recommendations is empty (e.g., viewer has resumed or favorited a film but not
    // finished one yet): derive "Because you watched/liked <Title>" from their own resumable, played or favorite movie.
    val resumeDeferred = async {
        session.call(account) { if (parentId.isNotBlank()) libraryResume(account, parentId) else resume(account) }
    }
    val playedDeferred = async {
        session.call(account) { historyItems(account, parentId = parentId, includeItemTypes = "Movie", limit = 6) }
    }
    val favDeferred = async {
        session.call(account) {
            historyItems(
                account,
                parentId = parentId,
                includeItemTypes = "Movie",
                filters = "IsFavorite",
                sortBy = "DateCreated",
                limit = 6
            )
        }
    }
    val resumeMovies = (resumeDeferred.await() as? ClientResult.Success)?.value?.items.orEmpty().filter { it.type == "Movie" }
    val playedMovies = (playedDeferred.await() as? ClientResult.Success)?.value?.items.orEmpty()
    val favMovies = (favDeferred.await() as? ClientResult.Success)?.value?.items.orEmpty()
    val seeds = (resumeMovies.map { it to false } + playedMovies.map { it to false } + favMovies.map { it to true })
        .distinctBy { it.first.id }
        .take(maxRows)
    if (seeds.isEmpty()) {
        return@coroutineScope if (recsResult is ClientResult.Failure) recsResult else ClientResult.Success(emptyList())
    }
    val built = seeds.mapIndexed { index, (seed, liked) ->
        async {
            val sim = (session.call(account) { similar(account, seed.id) } as? ClientResult.Success)?.value?.items.orEmpty()
            val rowKey = if (maxRows == 1) keyPrefix else "$keyPrefix:$index"
            becauseYouWatchedRow(rowKey, seed, sim.filter { it.type == "Movie" }, liked = liked)
        }
    }.mapNotNull { it.await() }
    ClientResult.Success(built)
}

/** Shared viewer-scoped loader for TV "Because you watched X" rows via `/Items/{seriesId}/Similar`. */
internal suspend fun loadTvBecauseYouWatchedRows(
    account: Account,
    session: CatalogSession,
    parentId: String,
    keyPrefix: String,
    maxRows: Int
): ClientResult<List<HomeRow>> = coroutineScope {
    val playedEpsDeferred = async {
        session.call(account) { historyItems(account, parentId = parentId, includeItemTypes = "Episode", limit = 20) }
    }
    val resumeDeferred = async {
        session.call(account) { if (parentId.isNotBlank()) libraryResume(account, parentId) else resume(account) }
    }
    val nextUpDeferred = async {
        session.call(account) { if (parentId.isNotBlank()) libraryNextUp(account, parentId) else nextUp(account) }
    }
    val favSeriesDeferred = async {
        session.call(account) {
            historyItems(
                account,
                parentId = parentId,
                includeItemTypes = "Series",
                filters = "IsFavorite",
                sortBy = "DateCreated",
                limit = 6
            )
        }
    }
    val playedEps = (playedEpsDeferred.await() as? ClientResult.Success)?.value?.items.orEmpty()
    val resumeEps = (resumeDeferred.await() as? ClientResult.Success)?.value?.items.orEmpty().filter { it.type == "Episode" }
    val nextUpEps = (nextUpDeferred.await() as? ClientResult.Success)?.value?.items.orEmpty()
    val favSeries = (favSeriesDeferred.await() as? ClientResult.Success)?.value?.items.orEmpty()

    fun episodeSeed(ep: MediaItem): MediaItem? {
        val sid = ep.seriesId?.takeIf(String::isNotBlank) ?: return null
        val name = ep.seriesName?.takeIf(String::isNotBlank) ?: return null
        return MediaItem(id = sid, name = name, type = "Series")
    }
    val seeds = (
        playedEps.mapNotNull(::episodeSeed).map { it to false } +
            resumeEps.mapNotNull(::episodeSeed).map { it to false } +
            favSeries.map { it to true } +
            nextUpEps.mapNotNull(::episodeSeed).map { it to false }
        ).distinctBy { it.first.id }.take(maxRows)
    if (seeds.isEmpty()) return@coroutineScope ClientResult.Success(emptyList())
    val seenIds = mutableSetOf<String>()
    val built = seeds.mapIndexedNotNull { index, (seed, liked) ->
        val sim = (session.call(account) { similar(account, seed.id) } as? ClientResult.Success)?.value?.items.orEmpty()
            .filter { it.type == "Series" && it.id !in seenIds }
        val rowKey = if (maxRows == 1) keyPrefix else "$keyPrefix:$index"
        becauseYouWatchedRow(rowKey, seed, sim, liked = liked)?.also { row ->
            row.items.forEach { seenIds.add(it.id) }
        }
    }
    ClientResult.Success(built)
}

private suspend fun loadHomeBecauseYouWatched(account: Account, session: CatalogSession): ClientResult<List<HomeRow>> {
    val movieRows = loadMovieBecauseYouWatchedRows(account, session, parentId = "", keyPrefix = HOME_ROW_BECAUSE_YOU_WATCHED, maxRows = 1)
    if (movieRows is ClientResult.Success && movieRows.value.isNotEmpty()) return movieRows
    val tvRows = loadTvBecauseYouWatchedRows(account, session, parentId = "", keyPrefix = HOME_ROW_BECAUSE_YOU_WATCHED, maxRows = 1)
    return if (tvRows is ClientResult.Success && tvRows.value.isNotEmpty()) tvRows else movieRows
}

/** Shared loader for unwatched picks from the viewer's top genres (Home or scoped to one Movies/TV library). */
internal suspend fun loadTopGenreRows(
    account: Account,
    session: CatalogSession,
    parentId: String,
    isTv: Boolean?,
    keyPrefix: String,
    maxGenres: Int
): ClientResult<List<HomeRow>> = coroutineScope {
    val history = collectViewerHistoryWithMetadata(account, session, parentId, isTv)
    val genres = topGenresFromHistory(history.items, limit = maxGenres)
    if (genres.isEmpty()) return@coroutineScope ClientResult.Success(emptyList())
    val includeTypes = when (isTv) {
        true -> "Series"
        false -> "Movie"
        null -> "Movie,Series"
    }
    val seen = history.excludeIds.toMutableSet()
    val rows = genres.mapIndexed { index, genre ->
        async {
            val page = (
                session.call(account) {
                    items(
                        account,
                        BrowseQuery(
                            parentId = parentId,
                            includeItemTypes = includeTypes,
                            recursive = true,
                            sortBy = "CommunityRating,DateCreated",
                            descending = true,
                            limit = 20,
                            filters = LibraryFilters(genre = genre, unwatched = true)
                        )
                    )
                } as? ClientResult.Success
                )?.value?.items.orEmpty()
            Triple(index, genre, page)
        }
    }.mapNotNull { deferred ->
        val (index, genre, page) = deferred.await()
        val picks = unwatchedGenrePicks(page, excludeIds = seen, limit = 16)
        if (picks.isEmpty()) {
            null
        } else {
            picks.forEach { seen.add(it.id) }
            val key = if (maxGenres == 1) keyPrefix else "$keyPrefix:$index"
            HomeRow(key, tr("Unwatched in {genre}", "genre" to genre), picks)
        }
    }
    ClientResult.Success(rows)
}

private suspend fun loadHomeTopGenreRow(account: Account, session: CatalogSession): ClientResult<List<HomeRow>> =
    loadTopGenreRows(account, session, parentId = "", isTv = null, keyPrefix = HOME_ROW_TOP_GENRES, maxGenres = 1)

/** Shared loader for "Continue this series" (shows started and left, excluding active mid-episode Resume). */
internal suspend fun loadContinueSeriesRow(
    account: Account,
    session: CatalogSession,
    parentId: String,
    hiddenSeries: Set<String>,
    key: String
): ClientResult<List<HomeRow>> = coroutineScope {
    val nextUpDeferred = async { session.call(account) { nextUpAll(account, parentId = parentId, limit = 30) } }
    val playedEpsDeferred = async {
        session.call(account) { historyItems(account, parentId = parentId, includeItemTypes = "Episode", limit = 30) }
    }
    val resumeDeferred = async {
        session.call(account) { if (parentId.isNotBlank()) libraryResume(account, parentId) else resume(account) }
    }
    val nextUpRes = nextUpDeferred.await()
    val playedRes = playedEpsDeferred.await()
    val resumeRes = resumeDeferred.await()
    val nextUp = (nextUpRes as? ClientResult.Success)?.value?.items.orEmpty()
    val playedEps = (playedRes as? ClientResult.Success)?.value?.items.orEmpty()
    val resume = (resumeRes as? ClientResult.Success)?.value?.items.orEmpty()
    val candidateIds = continueSeriesIds(nextUp, playedEps, resume, hiddenSeries = hiddenSeries, limit = 20)
    if (candidateIds.isEmpty()) {
        val failure = listOf(nextUpRes, playedRes, resumeRes).filterIsInstance<ClientResult.Failure>().firstOrNull()
        return@coroutineScope if (nextUpRes is ClientResult.Failure && playedRes is ClientResult.Failure && failure != null) {
            failure
        } else {
            ClientResult.Success(emptyList())
        }
    }
    val hydrated = session.call(account) { itemsWithPeople(account, candidateIds) }
    val byId = (hydrated as? ClientResult.Success)?.value?.items.orEmpty().associateBy(MediaItem::id)
    val ordered = candidateIds.mapNotNull(byId::get)
    val activeResumeSeries = resume.mapNotNull { it.seriesId?.takeIf(String::isNotBlank) }.toSet()
    val items = continueSeriesItems(ordered, activeResumeSeriesIds = activeResumeSeries, limit = 16)
    ClientResult.Success(if (items.isEmpty()) emptyList() else listOf(HomeRow(key, tr("Continue this series"), items)))
}

/** Shared loader for the "Cast you watch" people row with round faces. */
internal suspend fun loadTopCastRow(
    account: Account,
    session: CatalogSession,
    parentId: String,
    isTv: Boolean?,
    key: String
): ClientResult<List<HomeRow>> {
    val history = collectViewerHistoryWithMetadata(account, session, parentId, isTv)
    val (people, captions, heroTitles) = topCastFromHistory(history.items, limit = 16)
    return ClientResult.Success(
        if (people.isEmpty()) {
            emptyList()
        } else {
            listOf(HomeRow(key, tr("Cast you watch"), people, captions = captions, heroItems = heroTitles))
        }
    )
}

internal data class ViewerHistory(val items: List<MediaItem>, val excludeIds: Set<String>)

/**
 * Collects viewer-scoped history items (played, resumable, favorites, Next Up series) hydrated with Genres and People
 * in bounded parallel requests. Always uses viewer token + userId (ACCESS-01).
 */
internal suspend fun collectViewerHistoryWithMetadata(
    account: Account,
    session: CatalogSession,
    parentId: String,
    isTv: Boolean?
): ViewerHistory = coroutineScope {
    val playedMoviesDef = if (isTv != true) {
        async { session.call(account) { historyItems(account, parentId = parentId, includeItemTypes = "Movie", limit = 16) } }
    } else {
        null
    }
    val playedEpsDef = if (isTv != false) {
        async { session.call(account) { historyItems(account, parentId = parentId, includeItemTypes = "Episode", limit = 24) } }
    } else {
        null
    }
    val favDef = async {
        val types = when (isTv) {
            true -> "Series"
            false -> "Movie"
            null -> "Movie,Series"
        }
        session.call(account) {
            historyItems(account, parentId = parentId, includeItemTypes = types, filters = "IsFavorite", sortBy = "DateCreated", limit = 12)
        }
    }
    val resumeDef = async {
        session.call(account) { if (parentId.isNotBlank()) libraryResume(account, parentId) else resume(account) }
    }
    val nextUpDef = if (isTv != false) {
        async { session.call(account) { if (parentId.isNotBlank()) libraryNextUp(account, parentId) else nextUp(account) } }
    } else {
        null
    }

    val playedMovies = (playedMoviesDef?.await() as? ClientResult.Success)?.value?.items.orEmpty()
    val playedEps = (playedEpsDef?.await() as? ClientResult.Success)?.value?.items.orEmpty()
    val favs = (favDef.await() as? ClientResult.Success)?.value?.items.orEmpty()
    val resume = (resumeDef.await() as? ClientResult.Success)?.value?.items.orEmpty()
    val nextUp = (nextUpDef?.await() as? ClientResult.Success)?.value?.items.orEmpty()

    // Hydrate resumed movies (Resume doesn't include People) and started/played series IDs so we get full Genres + Cast.
    val idsToHydrate = buildList {
        if (isTv != true) {
            resume.filter { it.type == "Movie" }.forEach { add(it.id) }
        }
        if (isTv != false) {
            playedEps.mapNotNull { it.seriesId?.takeIf(String::isNotBlank) }.forEach(::add)
            resume.filter { it.type == "Episode" }.mapNotNull { it.seriesId?.takeIf(String::isNotBlank) }.forEach(::add)
            nextUp.mapNotNull { it.seriesId?.takeIf(String::isNotBlank) }.forEach(::add)
        }
    }.distinct().take(16)

    val hydrated = if (idsToHydrate.isNotEmpty()) {
        (session.call(account) { itemsWithPeople(account, idsToHydrate) } as? ClientResult.Success)?.value?.items.orEmpty()
    } else {
        emptyList()
    }
    val combined = (playedMovies + hydrated + favs).distinctBy(MediaItem::id)
    val exclude = (resume.map(MediaItem::id) + resume.mapNotNull(MediaItem::seriesId)).toSet()
    ViewerHistory(combined, exclude)
}

/** Label for an optional personal row in the Home editor, using its dynamic title when loaded or its default name. */
internal fun optionalHomeRowLabel(key: String, rows: List<HomeRow>): String = OPTIONAL_HOME_ROWS.firstOrNull { it.first == key }?.second
    ?: rows.firstOrNull { it.key == key }?.title
    ?: key
