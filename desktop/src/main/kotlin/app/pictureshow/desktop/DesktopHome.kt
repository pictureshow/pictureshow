/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.*
import kotlinx.coroutines.*

/** A null replacement removes the row when it leaves the viewport. */
data class DesktopWatchingChange(val original: HomeRow, val replacement: HomeRow?)

private fun DesktopState.releaseWatching(): DesktopState {
    val change = catalog.pendingWatching ?: return this
    return copy(homeRows = homeRows.mapNotNull { if (it == change.original) change.replacement else it },
        catalog = catalog.copy(pendingWatching = null))
}

internal fun DesktopController.homeViewport(accountKey: String, rows: Set<String>) = synchronized(this) {
    val state = mutable.value
    if (state.account?.key != accountKey || (rows.isNotEmpty() && state.route != DesktopRoute.Home)) return@synchronized
    catalogSession.homeVisible = accountKey to rows
    if ("watching" !in rows && "resume" !in rows) {
        updateState { s -> if (s.account?.key == accountKey) s.releaseWatching() else s }
        // Back restores the opener snapshot. Apply the offscreen change there as well.
        synchronized(history) {
            history.replaceAll { if (it.route == DesktopRoute.Home && it.account?.key == accountKey) it.releaseWatching() else it }
        }
    }
}

/** Incoming evidence never moves the visible Continue watching target. Warm reloads honor the saved order. */
internal fun DesktopState.settleDesktopHome(
    complete: List<HomeRow>, visible: Set<String>, progressive: Boolean, preferences: HomePreferences
): DesktopState {
    val byKey = complete.associateBy { it.key }
    val published = if (progressive && homeRows.any { it.key in visible }) {
        val keys = homeRows.mapTo(mutableSetOf()) { it.key }
        homeRows.map { if (it.key in visible) it else byKey[it.key] ?: it } + complete.filterNot { it.key in keys }
    } else complete
    val watchingKey = if (preferences.mergeWatching) "watching" else "resume"
    val watching = homeRows.firstOrNull { it.key == watchingKey }
    val hold = watching?.takeIf { it.key in visible &&
        isHomeRowVisible(it.key, preferences) && byKey[it.key] != it }?.let { DesktopWatchingChange(it, byKey[it.key]) }
    val rows = if (hold == null) published else published.toMutableList().apply {
        val slot = indexOfFirst { it.key == hold.original.key }
        if (slot >= 0) this[slot] = hold.original else add(homeRows.indexOf(hold.original).coerceIn(0, size), hold.original)
    }
    return copy(homeRows = rows, catalog = catalog.copy(pendingWatching = hold))
}

/** Home's optional reads start independently. Only the two rows that use hydrated history share it. With a [library], its Recommended tab: the same rows from that library alone. */
internal class DesktopPersonalHome(
    private val account: Account,
    private val catalog: CatalogService,
    private val preferences: HomePreferences,
    scope: CoroutineScope,
    private val resume: Deferred<ClientResult<ItemPage>>,
    private val next: Deferred<ClientResult<ItemPage>>,
    private val library: MediaItem? = null,
    private val checkSession: suspend (ClientResult<*>) -> Unit
) {
    private val parent = library?.id.orEmpty()
    private val types = when (library?.collectionType) { "movies" -> "Movie"; "tvshows" -> "Series"; else -> "Movie,Series" }
    private suspend fun ClientResult<ItemPage>.itemsOrEmpty(): List<MediaItem> {
        checkSession(this)
        return (this as? ClientResult.Success)?.value?.items.orEmpty()
    }

    private suspend fun played(type: String, limit: Int) = catalog.historyItems(account, parentId = parent, includeItemTypes = type, limit = limit)
    private suspend fun favorites(type: String, limit: Int) = catalog.historyItems(account, parentId = parent, includeItemTypes = type,
        filters = "IsFavorite", sortBy = "DateCreated", limit = limit).itemsOrEmpty()

    private val history by lazy {
        scope.async {
            val movies = async { played("Movie", 16).itemsOrEmpty() }
            val episodes = async { played("Episode", 24).itemsOrEmpty() }
            val liked = async { favorites("Movie,Series", 12) }
            val resumed = resume.await().itemsOrEmpty()
            val ids = (resumed.filter { it.type == "Movie" }.map { it.id } +
                (episodes.await() + resumed.filter { it.type == "Episode" } + next.await().itemsOrEmpty())
                    .mapNotNull { it.seriesId?.takeIf(String::isNotBlank) }).distinct().take(16)
            val hydrated = if (ids.isEmpty()) emptyList() else catalog.itemsWithPeople(account, ids).itemsOrEmpty()
            (movies.await() + hydrated + liked.await()).distinctBy { it.id }
        }
    }

    suspend fun row(key: String): ClientResult<HomeRow?> = when (key) {
        "personal:because-you-watched" -> because(key)
        "personal:continue-series" -> continueSeries(key)
        "personal:top-genres" -> {
            val genre = topGenresFromHistory(history.await(), limit = 1).firstOrNull()
            val row = genre?.let {
                val query = BrowseQuery(parent, types, recursive = true, sortBy = "CommunityRating,DateCreated",
                    descending = true, limit = 20, filters = LibraryFilters(genre = genre, unwatched = true))
                val resumeItems = resume.await().itemsOrEmpty()
                val excluded = (resumeItems.map { it.id } + resumeItems.mapNotNull { it.seriesId }).toSet()
                val picks = unwatchedGenrePicks(catalog.items(account, query).itemsOrEmpty(), excluded, limit = 16)
                HomeRow(key, tr("Unwatched in {genre}", "genre" to genre), picks).takeIf { picks.isNotEmpty() }
            }
            ClientResult.Success(row)
        }
        "personal:people" -> {
            val cast = topCastFromHistory(history.await(), limit = 16)
            ClientResult.Success(HomeRow(key, tr("Cast you watch"), cast.people, captions = cast.captions,
                heroItems = cast.heroTitles).takeIf { cast.people.isNotEmpty() })
        }
        else -> ClientResult.Success(null)
    }

    private suspend fun because(key: String): ClientResult<HomeRow?> = coroutineScope {
        val recs = catalog.movieRecommendations(account, categoryLimit = 3, itemLimit = 12)
        checkSession(recs)
        val server = movieRecommendationRows((recs as? ClientResult.Success)?.value.orEmpty(), keyPrefix = key, maxRows = 1)
        server.firstOrNull()?.let { return@coroutineScope ClientResult.Success(it.copy(key = key)) }
        val movies = async { played("Movie", 6).itemsOrEmpty() }
        val likedMovies = async { favorites("Movie", 6) }
        val resumed = resume.await().itemsOrEmpty()
        suspend fun from(seed: Pair<MediaItem, Boolean>?): HomeRow? {
            val (item, liked) = seed ?: return null
            val similar = catalog.similar(account, item.id).itemsOrEmpty().filter { it.type == item.type }
            return becauseYouWatchedRow(key, item, similar, liked)
        }
        val movie = (resumed.filter { it.type == "Movie" } + movies.await()).firstOrNull()?.let { it to false }
            ?: likedMovies.await().firstOrNull()?.let { it to true }
        from(movie)?.let { return@coroutineScope ClientResult.Success(it) }
        val episodes = async { played("Episode", 20).itemsOrEmpty() }
        val likedSeries = async { favorites("Series", 6) }
        fun show(episode: MediaItem): MediaItem? {
            val id = episode.seriesId?.takeIf(String::isNotBlank) ?: return null
            val name = episode.seriesName?.takeIf(String::isNotBlank) ?: return null
            return MediaItem(id, name, "Series")
        }
        val series = (episodes.await() + resumed.filter { it.type == "Episode" }).firstNotNullOfOrNull(::show)?.let { it to false }
            ?: likedSeries.await().firstOrNull()?.let { it to true }
            ?: next.await().itemsOrEmpty().firstNotNullOfOrNull(::show)?.let { it to false }
        val result = from(series)
        if (result == null && movie == null && recs is ClientResult.Failure) recs else ClientResult.Success(result)
    }

    private suspend fun continueSeries(key: String): ClientResult<HomeRow?> = coroutineScope {
        val nextUp = async { catalog.nextUpAll(account, parent, limit = 30) }
        val episodes = played("Episode", 30)
        val candidates = nextUp.await()
        val resumed = resume.await().itemsOrEmpty()
        val ids = continueSeriesIds(candidates.itemsOrEmpty(), episodes.itemsOrEmpty(), resumed, preferences.hiddenSeries, limit = 20)
        if (ids.isEmpty()) return@coroutineScope if (candidates is ClientResult.Failure && episodes is ClientResult.Failure)
            candidates else ClientResult.Success(null)
        val byId = catalog.itemsWithPeople(account, ids).itemsOrEmpty().associateBy { it.id }
        val items = continueSeriesItems(ids.mapNotNull(byId::get), resumed.mapNotNull { it.seriesId }.toSet(), limit = 16)
        ClientResult.Success(HomeRow(key, tr("Continue this series"), items).takeIf { items.isNotEmpty() })
    }
}
