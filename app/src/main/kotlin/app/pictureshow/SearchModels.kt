/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.BrowseQuery
import app.pictureshow.core.ClientResult
import app.pictureshow.core.HomeRow
import app.pictureshow.core.ItemPage
import app.pictureshow.core.LibraryFilters
import app.pictureshow.core.MediaItem
import app.pictureshow.core.SearchKind
import app.pictureshow.core.SearchService
import app.pictureshow.core.isMissing
import app.pictureshow.core.normalizeSearch
import app.pictureshow.core.searchSuggestionItems
import app.pictureshow.core.tr
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Order is independent of completion order (CAT-14b); failed and empty types never occupy a row. */
fun assembleSearch(results: Map<SearchKind, ClientResult<ItemPage>>, query: String = ""): List<HomeRow> =
    app.pictureshow.core.searchRows(results, query)

data class SearchState(
    val query: String = "",
    val rows: List<HomeRow> = emptyList(),
    /** CAT-37: the query found nothing, and [rows] answer these words from the library's own titles instead. */
    val showingFor: String? = null,
    /** Viewer-scoped suggestions shown on empty Search before the viewer types (Part Q). */
    val suggestions: List<HomeRow> = emptyList(),
    val loading: Boolean = false,
    val completed: Boolean = false,
    val allFailed: Boolean = false,
    val someFailed: Boolean = false,
    val recent: List<String> = emptyList(),
    val storageError: String? = null,
    val refreshError: String? = null
)

class SearchViewModel(
    private val account: Account,
    private val session: CatalogSession,
    private val accounts: AccountStore,
    /** Where a typo is held against every title: off the main thread, a large library is a lot of comparing. */
    private val comparing: CoroutineDispatcher = Dispatchers.Default
) : ViewModel() {
    private val mutableState = MutableStateFlow(SearchState())
    val state = mutableState.asStateFlow()
    private var job: Job? = null
    private var suggestionsJob: Job? = null
    private var generation = 0
    private var savedQuery: SavedStateHandle? = null
    private var querySomeFailed = false

    /** Film, show and collection titles for [correctedSearch], read once, the first time a search finds nothing. */
    private var titles: List<String>? = null
    private val refresher = CatalogCardRefresher(
        viewModelScope,
        account,
        session,
        { state.value.rows.flatMap { it.items } },
        { users -> mutableState.update { it.copy(rows = it.rows.map { row -> row.copy(items = row.items.withUserData(users)) }) } },
        { error -> mutableState.update { it.copy(refreshError = error) } }
    )

    /** The entry query is a one-time seed; an intentionally cleared query is still initialized. */
    fun initialize(savedState: SavedStateHandle, initialQuery: String) {
        if (savedQuery != null) return
        savedQuery = savedState
        query(savedState.get<String>("searchQuery") ?: initialQuery, immediate = true)
    }

    init {
        viewModelScope.launch {
            var revision = session.changes.value.revision
            session.changes.collect { changes ->
                val updated = changes.usersAfter(revision)
                mutableState.update {
                    it.copy(
                        rows = it.rows.map { row -> row.copy(items = row.items.withUserData(updated)) },
                        suggestions = it.suggestions.map { row -> row.copy(items = row.items.withUserData(updated)) }
                    )
                }
                if (changes.revision != revision) {
                    revision = changes.revision
                    refresher.refresh()
                    loadSuggestions()
                }
            }
        }
        viewModelScope.launch {
            accounts.snapshots.collect { snapshot ->
                mutableState.update { it.copy(recent = snapshot.recentSearches[account.key].orEmpty()) }
            }
        }
        loadSuggestions()
    }

    /** Loads viewer-scoped empty-search suggestions (Up next + popular unwatched picks) without blocking typing. */
    private fun loadSuggestions() {
        suggestionsJob?.cancel()
        suggestionsJob = viewModelScope.launch {
            coroutineScope {
                val suggestedDef = async { session.call(account) { suggestions(account, itemTypes = "Movie,Series", limit = 16) } }
                val popularDef = async {
                    session.call(account) {
                        items(
                            account,
                            BrowseQuery(
                                parentId = "",
                                includeItemTypes = "Movie,Series",
                                recursive = true,
                                sortBy = "CommunityRating,DateCreated",
                                descending = true,
                                limit = 16,
                                filters = LibraryFilters(unwatched = true)
                            )
                        )
                    }
                }
                val nextUpDef = async { session.call(account) { nextUp(account) } }
                val suggested = (suggestedDef.await() as? ClientResult.Success)?.value?.items.orEmpty()
                val popular = (popularDef.await() as? ClientResult.Success)?.value?.items.orEmpty()
                // HOME-32: a show taken out of Continue watching isn't offered here either, nor one hidden from Next up.
                val home = session.homePreferences.saved(account)
                val nextUp = (nextUpDef.await() as? ClientResult.Success)?.value?.items.orEmpty()
                    .filterNot { it.isMissing || it.seriesId in home.putAway || it.seriesId in home.hiddenSeries }
                    .distinctBy(MediaItem::id)
                    .take(12)
                val picks = searchSuggestionItems(suggested, popular, nextUp = emptyList(), limit = 16)
                val built = buildList {
                    if (nextUp.isNotEmpty()) add(HomeRow("suggest:nextup", tr("Next up"), nextUp, wide = true))
                    if (picks.isNotEmpty()) add(HomeRow("suggest:picks", tr("Suggested for you"), picks))
                }
                mutableState.update { it.copy(suggestions = built) }
            }
        }
    }

    /**
     * CAT-14a (TV review T-12): results that would show identical cards (one film in two libraries) name their library,
     * read from each item's ancestors after the results are up. A failed read leaves the card as it was; a newer query
     * discards the labels.
     */
    private suspend fun labelDuplicates(epoch: Int) = coroutineScope {
        val items = state.value.rows.flatMap { it.items }
        val duplicates = app.pictureshow.core.searchDuplicateLabels(
            items.map { app.pictureshow.core.SearchLabelItem(it.id, it.type, it.name, it.productionYear, it.seriesName) }
        ).toSet()
        if (duplicates.isEmpty()) return@coroutineScope
        val names = duplicates.map { id ->
            async {
                val ancestors = session.call(account) {
                    (this as? SearchService)?.searchAncestors(account, id)
                        // Not shown: only whether the read worked counts.
                        ?: ClientResult.Failure(app.pictureshow.core.ClientError(app.pictureshow.core.ErrorKind.SERVER, "No library"))
                }
                val name = (ancestors as? ClientResult.Success)?.value?.let { app.pictureshow.core.searchLibraryName(it, emptyList()) }
                name?.let { id to it }
            }
        }.awaitAll().filterNotNull().toMap()
        if (names.isEmpty() || epoch != generation) return@coroutineScope
        mutableState.update {
            val labelled = it.rows.map { row ->
                row.copy(libraryNames = row.items.mapNotNull { item -> names[item.id]?.let { name -> item.id to name } }.toMap())
            }
            it.copy(rows = labelled)
        }
    }

    private suspend fun searchAll(term: String): Map<SearchKind, ClientResult<ItemPage>> = coroutineScope {
        SearchKind.entries.map { kind ->
            async { kind to session.call(account) { (this as SearchService).search(account, term, kind) } }
        }.awaitAll().toMap()
    }

    /** CAT-37: the words a search that found nothing most likely meant. A failed read corrects nothing. */
    private suspend fun corrected(term: String): String? {
        val known = titles ?: (
            session.call(account) {
                sortNames(account, BrowseQuery(parentId = "", includeItemTypes = "Movie,Series,BoxSet", recursive = true))
            } as? ClientResult.Success
            )?.value?.items?.map(MediaItem::name)?.distinct()?.also { titles = it } ?: return null
        return withContext(comparing) { app.pictureshow.core.correctedSearch(term, known) }
    }

    fun query(value: String, immediate: Boolean = false) {
        val bounded = value.take(app.pictureshow.core.SEARCH_QUERY_LIMIT)
        savedQuery?.set("searchQuery", bounded)
        val term = normalizeSearch(bounded)
        if (bounded == state.value.query && !immediate) return
        val epoch = ++generation
        job?.cancel()
        refresher.cancel()
        querySomeFailed = false
        mutableState.update {
            it.copy(
                query = bounded,
                rows = emptyList(),
                showingFor = null,
                loading = term.length >= 2,
                completed = false,
                allFailed = false,
                someFailed = false,
                refreshError = null
            )
        }
        if (term.length < 2) return
        job = viewModelScope.launch {
            if (!immediate) delay(300)
            val revision = session.changes.value.revision
            var results = searchAll(term)
            var showingFor: String? = null
            if (results.values.none { it is ClientResult.Failure } && assembleSearch(results, term).isEmpty()) {
                corrected(term)?.let { meant ->
                    val found = searchAll(meant)
                    if (assembleSearch(found, meant).isNotEmpty()) {
                        results = found
                        showingFor = meant
                    }
                }
            }
            // Also guards a transport that completes non-cancellably after a newer query or a clear.
            if (epoch == generation) {
                querySomeFailed = results.values.any { it is ClientResult.Failure }
                mutableState.update {
                    it.copy(
                        rows = assembleSearch(results, showingFor ?: term).map { row ->
                            row.copy(items = row.items.withUserData(session.changes.value.usersAfter(revision)))
                        },
                        showingFor = showingFor,
                        loading = false,
                        completed = true,
                        someFailed = results.values.any { result -> result is ClientResult.Failure },
                        allFailed = results.values.all { result ->
                            result is ClientResult.Failure
                        }
                    )
                }
                if (revision != session.changes.value.revision) refresher.refresh()
                labelDuplicates(epoch)
            }
        }
    }

    fun retry() {
        // A full query retry also replaces every retained card, resolving a snapshot failure.
        if (querySomeFailed || !refresher.retry()) query(state.value.query, immediate = true)
    }

    fun submit() = rememberQuery()

    fun opened() = rememberQuery()

    private fun rememberQuery() {
        // A corrected search is remembered as what it found, so the recent one works.
        val term = state.value.showingFor ?: normalizeSearch(state.value.query)
        if (term.length < 2) return
        viewModelScope.launch {
            try {
                accounts.recordSearch(account.key, term)
                mutableState.update { it.copy(storageError = null) }
            } catch (_: Exception) {
                mutableState.update { it.copy(storageError = tr("Could not save recent searches.")) }
            }
        }
    }

    fun clearRecent() {
        viewModelScope.launch {
            try {
                accounts.clearSearches(account.key)
                mutableState.update { it.copy(storageError = null) }
            } catch (_: Exception) {
                mutableState.update { it.copy(storageError = tr("Could not clear recent searches. Try again.")) }
            }
        }
    }
}

internal val SEARCH_NOTHING_HINT get() = tr("Check the spelling, or try an actor's name.")

/** CAT-37: says plainly that these aren't results for what was typed. */
internal fun searchCorrectionLine(typed: String, meant: String) =
    tr("No results for “{typed}”. Showing “{meant}”.", "typed" to typed, "meant" to meant)

data class PersonState(val grid: CatalogGridState, val person: MediaItem)

class PersonViewModel(private val account: Account, person: MediaItem, private val session: CatalogSession) : ViewModel() {
    private val mutableState = MutableStateFlow(PersonState(CatalogGridState(account, person), person))
    val state = mutableState.asStateFlow()
    private var job: Job? = null
    private var offset = 0
    private var ended = false
    private val refresher = CatalogCardRefresher(
        viewModelScope,
        account,
        session,
        { state.value.grid.items },
        { users -> mutableState.update { it.copy(grid = it.grid.copy(items = it.grid.items.withUserData(users))) } },
        { error -> mutableState.update { it.copy(grid = it.grid.copy(refreshError = error)) } }
    )

    init {
        viewModelScope.launch {
            var revision = session.changes.value.revision
            session.changes.collect { changes ->
                mutableState.update { it.copy(grid = it.grid.copy(items = it.grid.items.withUserData(changes.usersAfter(revision)))) }
                if (changes.revision != revision) {
                    revision = changes.revision
                    refresher.refresh()
                }
            }
        }
        viewModelScope.launch {
            val result = session.call(account) { item(account, person.id) }
            if (result is ClientResult.Success) mutableState.update { it.copy(person = result.value) }
        }
        load()
    }

    fun nearEnd(index: Int) {
        if (index >= state.value.grid.items.size - 12 && state.value.grid.error == null) load()
    }

    fun retry() {
        val retryPage = state.value.grid.error != null
        val refreshing = refresher.retry()
        if (retryPage || !refreshing) load()
    }

    private fun load() {
        if (job?.isActive == true || ended) return
        mutableState.update { it.copy(grid = it.grid.copy(loading = true, error = null)) }
        val revision = session.changes.value.revision
        job = viewModelScope.launch {
            val result = session.call(account) { (this as SearchService).personItems(account, state.value.person.id, offset) }
            currentCoroutineContext().ensureActive()
            when (result) {
                is ClientResult.Failure -> mutableState.update {
                    it.copy(grid = it.grid.copy(loading = false, error = result.error.message))
                }
                is ClientResult.Success -> {
                    offset += result.value.items.size
                    ended = result.value.items.isEmpty() || offset >= result.value.totalRecordCount
                    mutableState.update {
                        it.copy(
                            grid = it.grid.copy(
                                loading = false,
                                items = (
                                    it.grid.items + result.value.items.withUserData(
                                        session.changes.value.usersAfter(revision)
                                    )
                                    ).distinctBy(MediaItem::id),
                                total = result.value.totalRecordCount
                            )
                        )
                    }
                    if (revision != session.changes.value.revision) refresher.refresh()
                }
            }
        }
    }
}
