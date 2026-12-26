/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.BrowseQuery
import app.pictureshow.core.ClientResult
import app.pictureshow.core.HomeRow
import app.pictureshow.core.ImageRef
import app.pictureshow.core.LibraryFilters
import app.pictureshow.core.LibraryTab
import app.pictureshow.core.MediaItem
import app.pictureshow.core.cardImage
import app.pictureshow.core.collectionPlayScope
import app.pictureshow.core.heroBackdrop
import app.pictureshow.core.heroLogo
import app.pictureshow.core.homeHeroShowsFacts
import app.pictureshow.core.homeHeroSummary
import app.pictureshow.core.imageRefUrl
import app.pictureshow.core.libraryTabs
import app.pictureshow.core.topCastFromHistory
import app.pictureshow.core.topGenresFromHistory
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.core.unwatchedGenrePicks
import app.pictureshow.tv.Button
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TvLook
import coil3.compose.AsyncImage
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/** BROWSE-08: the page a genre card opens, the library's titles in that genre under the genre's name. */
internal fun genreRoute(library: MediaItem, genre: MediaItem): String =
    "item?item=${Uri.encode(Json.encodeToString(library.copy(name = genre.name)))}&genre=${Uri.encode(genre.name)}"

/** BROWSE-08: a library's genres as cards, every page of them (a library rarely has more than a few dozen). */
class GenreGridViewModel(val account: Account, private val library: MediaItem, private val session: CatalogSession) : ViewModel() {
    private val mutableState = MutableStateFlow(CatalogGridState(account, library, loading = true))
    val state = mutableState.asStateFlow()
    private val mutableArtwork = MutableStateFlow<Map<String, String>>(emptyMap())
    val artwork = mutableArtwork.asStateFlow()
    private var job: Job? = null

    init {
        load()
    }

    fun retry() = load()

    private fun load() {
        if (job?.isActive == true) return
        mutableState.update { it.copy(loading = true, error = null) }
        job = viewModelScope.launch {
            val genres = mutableListOf<MediaItem>()
            var total: Int
            do {
                when (val page = session.call(account) { namedItems(account, "Genres", library.id, "", genres.size) }) {
                    is ClientResult.Failure -> {
                        mutableState.update { it.copy(loading = false, error = page.error.message) }
                        return@launch
                    }
                    is ClientResult.Success -> {
                        if (page.value.items.isEmpty()) break
                        genres += page.value.items
                        total = page.value.totalRecordCount
                    }
                }
            } while (genres.size < total && genres.size < GENRE_CAP)
            val shown = genres.distinctBy(MediaItem::id)
            mutableState.update { it.copy(loading = false, items = shown, total = shown.size, heldAny = it.heldAny || shown.isNotEmpty()) }
            // View 07: load a film still from each genre's top item so tiles carry real stills behind the tinted label.
            val itemType = if (library.collectionType == "tvshows") "Series" else "Movie"
            val limit = Semaphore(6)
            coroutineScope {
                shown.forEach { genre ->
                    launch {
                        val url = limit.withPermit {
                            val top = (
                                session.call(account) {
                                    items(
                                        account,
                                        BrowseQuery(
                                            parentId = library.id,
                                            includeItemTypes = itemType,
                                            recursive = true,
                                            sortBy = "CommunityRating,SortName",
                                            descending = true,
                                            limit = 1,
                                            filters = LibraryFilters(genre = genre.name)
                                        )
                                    )
                                } as? ClientResult.Success
                                )?.value?.items?.firstOrNull()
                            val ref = top?.let { heroBackdrop(it) ?: cardImage(it, wide = true) }
                            ref?.let { imageRefUrl(account.server, it, 640, quality = 80) }
                        }
                        if (url != null) mutableArtwork.update { it + (genre.id to url) }
                    }
                }
            }
        }
    }
}

private const val GENRE_CAP = 600

/**
 * State for the Movies / TV Shows Recommended tab (View 04 / BROWSE-08). [settling] is true while shelves are still
 * arriving after the first ones showed, so a page coming back can wait for the shelf of the card it left.
 */
data class RecommendedLibraryState(
    val rows: List<HomeRow> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    val settling: Boolean = false
)

/**
 * Loads library-scoped Recommended shelves (BROWSE-08, HOME-15): Continue watching, Next up / Continue this series
 * (TV), "Because you watched X", Recently added, unwatched top-genre picks, Cast you watch, Recently released and Top
 * rated. Every shelf loads on its own in parallel and paints top-down as soon as ready, so no slow row blocks the
 * first screen.
 */
private fun ClientResult<List<HomeRow>>.rowItems(): List<MediaItem> =
    (this as? ClientResult.Success)?.value.orEmpty().flatMap(HomeRow::items)

class RecommendedLibraryViewModel(val account: Account, private val library: MediaItem, private val session: CatalogSession) :
    ViewModel() {
    private val mutableState = MutableStateFlow(RecommendedLibraryState())
    val state = mutableState.asStateFlow()
    private var job: Job? = null
    private val readLifecycle = app.pictureshow.core.DetailReadLifecycle()

    init {
        load()
        viewModelScope.launch {
            var revision = session.changes.value.revision
            session.changes.collect { changes ->
                if (changes.revision != revision) {
                    val users = changes.usersAfter(revision)
                    revision = changes.revision
                    mutableState.update { current ->
                        current.copy(rows = current.rows.map { row -> row.copy(items = row.items.withUserData(users)) })
                    }
                    load(silent = true)
                }
            }
        }
    }

    fun resumed() {
        if (readLifecycle.resumed()) load(silent = true)
    }

    fun retry() = load(silent = false)

    /** True once a load has published every row; until then a refresh keeps streaming rows as they arrive. */
    private var settled = false

    private fun load(silent: Boolean = false) {
        job?.cancel()
        // A refresh during the first load (a watch-state change while rows are still arriving) keeps showing rows as they
        // come, rather than holding the page at the rows it had until every read finishes (review-f1 #5).
        val progressive = !silent || state.value.rows.isEmpty() || !settled
        if (progressive) {
            mutableState.update { it.copy(loading = it.rows.isEmpty(), error = null) }
        }
        val isTv = library.collectionType == "tvshows"
        val itemType = if (isTv) "Series" else "Movie"
        job = viewModelScope.launch {
            coroutineScope {
                // Four history reads with People: started only after the first-screen reads (resume, next up) are
                // issued, so those rows don't queue behind them (review-int #5).
                val historyDeferred = async(start = CoroutineStart.LAZY) {
                    collectViewerHistoryWithMetadata(account, session, library.id, isTv)
                }

                val resuming: Deferred<ClientResult<List<HomeRow>>> = async {
                    when (val r = session.call(account) { libraryResume(account, library.id) }) {
                        is ClientResult.Failure -> r
                        is ClientResult.Success -> ClientResult.Success(
                            r.value.items.takeIf { it.isNotEmpty() }
                                ?.let { listOf(HomeRow("rec:resume", tr("Continue watching"), it, wide = true)) }
                                .orEmpty()
                        )
                    }
                }
                val slots: List<Deferred<ClientResult<List<HomeRow>>>> = buildList {
                    add(resuming)
                    if (isTv) {
                        add(
                            async {
                                val rule = session.homePreferences.saved(account).nextUp
                                when (val r = session.call(account) { nextUpRow(account, rule, library.id) }) {
                                    is ClientResult.Failure -> r
                                    is ClientResult.Success -> ClientResult.Success(
                                        // Home's rule (HOME-03): a show in Continue watching, right above, isn't offered twice.
                                        app.pictureshow.core.nextUpBesideResume(resuming.await().rowItems(), r.value.items)
                                            .takeIf { it.isNotEmpty() }
                                            ?.let { listOf(HomeRow("rec:nextup", tr("Next up"), it, wide = true)) }
                                            .orEmpty()
                                    )
                                }
                            }
                        )
                    }
                    add(
                        async {
                            if (isTv) {
                                loadTvBecauseYouWatchedRows(account, session, library.id, keyPrefix = "rec:because", maxRows = 2)
                            } else {
                                loadMovieBecauseYouWatchedRows(account, session, library.id, keyPrefix = "rec:because", maxRows = 2)
                            }
                        }
                    )
                    if (isTv) {
                        add(
                            async {
                                loadContinueSeriesRow(
                                    account,
                                    session,
                                    parentId = library.id,
                                    hiddenSeries = emptySet(),
                                    key = "rec:continue-series"
                                )
                            }
                        )
                    }
                    add(
                        async {
                            when (
                                val r = session.call(account) {
                                    items(
                                        account,
                                        BrowseQuery(
                                            library.id,
                                            includeItemTypes = itemType,
                                            recursive = true,
                                            sortBy = "DateCreated",
                                            descending = true,
                                            limit = 20
                                        )
                                    )
                                }
                            ) {
                                is ClientResult.Failure -> r
                                is ClientResult.Success -> ClientResult.Success(
                                    r.value.items.takeIf { it.isNotEmpty() }
                                        ?.let { listOf(HomeRow("rec:added", tr("Recently added"), it)) }
                                        .orEmpty()
                                )
                            }
                        }
                    )
                    // Everything the first screen shows has been asked for; the history reads go now.
                    historyDeferred.start()
                    add(
                        async {
                            val history = historyDeferred.await()
                            val genres = topGenresFromHistory(history.items, limit = 2)
                            if (genres.isEmpty()) return@async ClientResult.Success(emptyList())
                            val seen = history.excludeIds.toMutableSet()
                            val fetched = genres.mapIndexed { index, genre ->
                                async {
                                    val page = (
                                        session.call(account) {
                                            items(
                                                account,
                                                BrowseQuery(
                                                    library.id,
                                                    includeItemTypes = itemType,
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
                            }.mapNotNull { def ->
                                val (index, genre, page) = def.await()
                                val picks = unwatchedGenrePicks(page, excludeIds = seen, limit = 16)
                                if (picks.isEmpty()) {
                                    null
                                } else {
                                    picks.forEach { seen.add(it.id) }
                                    HomeRow("rec:genre:$index", tr("Unwatched in {genre}", "genre" to genre), picks)
                                }
                            }
                            ClientResult.Success(fetched)
                        }
                    )
                    add(
                        async {
                            val history = historyDeferred.await()
                            val (people, captions, heroTitles) = topCastFromHistory(history.items, limit = 16)
                            ClientResult.Success(
                                if (people.isEmpty()) {
                                    emptyList()
                                } else {
                                    // For translators: a heading over pictures of the actors in what this viewer watches.
                                    listOf(HomeRow("rec:people", tr("Cast you watch"), people, captions = captions, heroItems = heroTitles))
                                }
                            )
                        }
                    )
                    add(
                        async {
                            when (
                                val r = session.call(account) {
                                    items(
                                        account,
                                        BrowseQuery(
                                            library.id,
                                            includeItemTypes = itemType,
                                            recursive = true,
                                            sortBy = "PremiereDate",
                                            descending = true,
                                            limit = 20
                                        )
                                    )
                                }
                            ) {
                                is ClientResult.Failure -> r
                                is ClientResult.Success -> ClientResult.Success(
                                    r.value.items.takeIf { it.isNotEmpty() }
                                        ?.let { listOf(HomeRow("rec:released", tr("Recently released"), it)) }
                                        .orEmpty()
                                )
                            }
                        }
                    )
                    add(
                        async {
                            when (
                                val r = session.call(account) {
                                    items(
                                        account,
                                        BrowseQuery(
                                            library.id,
                                            includeItemTypes = itemType,
                                            recursive = true,
                                            sortBy = "CommunityRating",
                                            descending = true,
                                            limit = 20
                                        )
                                    )
                                }
                            ) {
                                is ClientResult.Failure -> r
                                is ClientResult.Success -> ClientResult.Success(
                                    r.value.items.takeIf { it.isNotEmpty() }
                                        ?.let { listOf(HomeRow("rec:rated", tr("Top rated"), it)) }
                                        .orEmpty()
                                )
                            }
                        }
                    )
                }

                suspend fun readyPrefix(): List<HomeRow> {
                    val out = mutableListOf<HomeRow>()
                    for (slot in slots) {
                        if (!slot.isCompleted) break
                        val value = (slot.await() as? ClientResult.Success)?.value.orEmpty()
                        out += value.filter { it.items.isNotEmpty() }
                    }
                    return out
                }

                if (progressive && (state.value.rows.isEmpty() || !settled)) {
                    var remaining = slots.filterNot { it.isCompleted }
                    while (remaining.isNotEmpty()) {
                        val shown = readyPrefix()
                        // Never fewer rows than already shown: a restarted load fills back in under them.
                        if (shown.isNotEmpty() && shown != state.value.rows && shown.size >= state.value.rows.size) {
                            mutableState.update { it.copy(rows = shown, loading = false, error = null, settling = true) }
                        }
                        select<Unit> { remaining.forEach { slot -> slot.onAwait { } } }
                        remaining = slots.filterNot { it.isCompleted }
                    }
                }

                val results = slots.map { it.await() }
                val built = results.filterIsInstance<ClientResult.Success<List<HomeRow>>>()
                    .flatMap { it.value }
                    .filter { it.items.isNotEmpty() }
                val failure = results.filterIsInstance<ClientResult.Failure>().firstOrNull()?.error?.message
                settled = true
                mutableState.update { current ->
                    current.copy(
                        rows = if (built.isNotEmpty() || failure == null) built else current.rows,
                        loading = false,
                        error = if (built.isEmpty()) failure else null,
                        settling = false
                    )
                }
            }
        }
    }
}

/**
 * BROWSE-08 on TV: a Movies or Shows library opens with the shared [TvTabBar] across the top: Recommended, Library,
 * then Collections and Genres once the server says it holds some. Moving along the tabs keeps focus in the bar while
 * switching content below. Other libraries, collections and folders open as a plain grid.
 */
@Composable
internal fun TvLibraryPage(
    account: Account,
    library: MediaItem,
    genre: String?,
    catalog: CatalogSession,
    catalogService: app.pictureshow.core.CatalogService,
    onOpen: (MediaItem, CatalogGridState) -> Unit,
    onOpenGenre: (MediaItem) -> Unit,
    onShufflePlay: ((MediaItem) -> Unit)? = null,
    /** BROWSE-12: only one kind of a collection's titles, by its row's key. */
    kind: String? = null
) {
    val tabbed = genre == null && library.type == "CollectionFolder" && library.collectionType in setOf("movies", "tvshows")
    val titles: CatalogGridViewModel = koinViewModel(
        key = when {
            genre != null -> "grid:${library.id}:genre:$genre"
            kind != null -> "grid:${library.id}:kind:$kind"
            else -> null
        },
        parameters = {
            if (genre != null) {
                parametersOf(account, library, catalog, GridScope(preferenceKey = "${library.id}:genre", genre = genre))
            } else if (kind != null) {
                val (title, types) = app.pictureshow.core.titleKindTypes(kind) ?: (library.name to emptyList())
                val row = library.copy(name = "${library.name} · $title")
                parametersOf(account, row, catalog, GridScope(preferenceKey = "${library.id}:$kind", types = types))
            } else {
                parametersOf(account, library, catalog)
            }
        }
    )
    val titlesState by titles.state.collectAsStateWithLifecycle()
    if (!tabbed) {
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { titles.resumed() }
        // Shuffle on one kind's page would play the whole collection; the collection's own page has that.
        val shuffle = onShufflePlay.takeIf { kind == null }
        LibraryGrid(titles, titlesState, catalogService, onOpen = { onOpen(it, titlesState) }, onShufflePlay = shuffle)
        return
    }
    val recommended: RecommendedLibraryViewModel =
        viewModel(key = "grid:${library.id}:recommended") { RecommendedLibraryViewModel(account, library, catalog) }
    val collections: CatalogGridViewModel = koinViewModel(
        key = "grid:${library.id}:collections",
        parameters = { parametersOf(account, library, catalog, GridScope(preferenceKey = "${library.id}:collections", boxSets = true)) }
    )
    val genres: GenreGridViewModel = viewModel(key = "grid:${library.id}:genres") { GenreGridViewModel(account, library, catalog) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        recommended.resumed()
        titles.resumed()
        collections.resumed()
    }
    TabbedLibrary(
        library,
        titles,
        collections,
        genres,
        catalogService,
        onOpen,
        onOpenGenre,
        recommended = recommended,
        onShufflePlay = onShufflePlay
    )
}

/** The tab of every title reads "All" beside Recommended, Collections and Genres. */
// For translators: a tab with every title of a library, beside Recommended, Collections and Genres.
internal val LibraryTab.title: String get() = if (this == LibraryTab.LIBRARY) trIn("titles", "All") else label

/**
 * A tab, once shown, stays through its own sort, filter or failed reload, so the viewer can clear or retry it there
 * (review of Round 4, finding 1).
 */
internal fun shownLibraryTabs(library: MediaItem, collections: CatalogGridState, genres: CatalogGridState): List<LibraryTab> = libraryTabs(
    library.collectionType,
    app.pictureshow.core.libraryTabCount(
        collections.heldAny,
        collections.total,
        collections.items.isNotEmpty() || (!collections.loading && collections.error == null)
    ),
    app.pictureshow.core.libraryTabCount(genres.heldAny, genres.total, !genres.loading && genres.error == null)
)

/** The tab this visit is on: it opens where the viewer's setting says, and where it goes is remembered for next time. */
@Composable
internal fun rememberLibraryTab(account: Account, library: MediaItem): androidx.compose.runtime.MutableState<LibraryTab> {
    val look = appearance()
    val key = "${account.key}:${library.id}"
    val saved = rememberSaveable(key) {
        mutableStateOf(
            when (look.libraryOpens) {
                LibraryOpens.Recommended -> LibraryTab.RECOMMENDED
                LibraryOpens.All -> LibraryTab.LIBRARY
                LibraryOpens.LastUsed -> LibraryTab.entries.find { it.name == look.lastTab(key) } ?: LibraryTab.RECOMMENDED
            }
        )
    }
    LaunchedEffect(saved.value) { look.lastTab(key, saved.value.name) }
    return saved
}

/** BROWSE-08: the tabbed page itself, apart from where its view models come from. */
@Composable
internal fun TabbedLibrary(
    library: MediaItem,
    titles: CatalogGridViewModel,
    collections: CatalogGridViewModel,
    genres: GenreGridViewModel,
    catalogService: app.pictureshow.core.CatalogService,
    onOpen: (MediaItem, CatalogGridState) -> Unit,
    onOpenGenre: (MediaItem) -> Unit,
    recommended: RecommendedLibraryViewModel? = null,
    onShufflePlay: ((MediaItem) -> Unit)? = null
) {
    val titlesState by titles.state.collectAsStateWithLifecycle()
    val collectionsState by collections.state.collectAsStateWithLifecycle()
    val genresState by genres.state.collectAsStateWithLifecycle()
    val genreArtwork by genres.artwork.collectAsStateWithLifecycle()
    val tabs = shownLibraryTabs(library, collectionsState, genresState).let { all ->
        if (recommended == null) all.filterNot { it == LibraryTab.RECOMMENDED }.takeIf { it.size > 1 }.orEmpty() else all
    }
    val initialTab = if (LibraryTab.RECOMMENDED in tabs) LibraryTab.RECOMMENDED else LibraryTab.LIBRARY
    var chosen by rememberLibraryTab(titlesState.account, library)
    val tab = chosen.takeIf { it in tabs } ?: initialTab
    val tabFocus = remember { LibraryTab.entries.associateWith { FocusRequester() } }
    val tabItems = remember(tabs) { tabs.map { TvTabItem(it, it.title, "grid:tab:${it.name.lowercase()}") } }
    var tabBarHasFocus by remember { mutableStateOf(false) }
    var cardRequests by remember { mutableIntStateOf(0) }

    fun selectTab(next: LibraryTab) {
        chosen = next
        when (next) {
            LibraryTab.LIBRARY -> titles.refreshUserData()
            LibraryTab.COLLECTIONS -> collections.refreshUserData()
            else -> Unit
        }
    }

    val active = when (tab) {
        LibraryTab.LIBRARY -> titles
        LibraryTab.COLLECTIONS -> collections
        LibraryTab.RECOMMENDED, LibraryTab.GENRES -> null
    }
    val shown = when (tab) {
        LibraryTab.LIBRARY -> titlesState
        LibraryTab.COLLECTIONS -> collectionsState
        LibraryTab.GENRES -> genresState
        LibraryTab.RECOMMENDED -> titlesState
    }
    var filtering by remember { mutableStateOf(false) }
    if (filtering && active != null) LibraryFilterEditor(shown, catalogService, active::filter, active::count) { filtering = false }

    val tabsHeight = libraryTabsHeight()
    var controlsWidth by remember { mutableIntStateOf(0) }
    var place by remember { mutableStateOf<String?>(null) }
    Box(Modifier.fillMaxSize().background(CatalogBackground)) {
        // One row of titles leaves most of the page empty: a picture of theirs, dimmed, fills it.
        if (tabs.isNotEmpty() && active != null && shown.total <= FEW_TITLES) {
            shown.items.firstNotNullOfOrNull(::heroBackdrop)?.let { DimmedPicture(it, titlesState.account) }
        }
        if (tab == LibraryTab.RECOMMENDED && recommended != null) {
            val recState by recommended.state.collectAsStateWithLifecycle()
            RecommendedLibraryContent(
                account = titlesState.account,
                library = library,
                state = recState,
                tabBarHasFocus = tabBarHasFocus,
                onUpToTabs = { tabFocus[tab]?.requestFocus() },
                onOpen = { item -> onOpen(item, titlesState) },
                onRetry = recommended::retry,
                topReserve = tabsHeight + 8.dp
            )
        } else {
            val canShuffle = tab == LibraryTab.LIBRARY &&
                onShufflePlay != null &&
                collectionPlayScope(library.type, library.collectionType) != null
            val tabHeaderTitle = when (tab) {
                LibraryTab.COLLECTIONS -> tr("Collections")
                LibraryTab.GENRES -> tr("Genres")
                else -> library.name
            }
            CatalogGrid(
                shown,
                { opened -> if (tab == LibraryTab.GENRES) onOpenGenre(opened) else onOpen(opened, shown) },
                { index -> active?.nearEnd(index) },
                { sortBy, descending -> active?.sort(sortBy, descending) },
                { if (active != null) active.retry() else genres.retry() },
                showSort = active != null,
                stripTitle = tabHeaderTitle,
                headFocus = tabFocus.getValue(tab).takeIf { tabs.isNotEmpty() },
                onFilters = active?.let { { filtering = true } },
                onDisplay = active?.let { it::display },
                onClearFilters = active?.let { { it.filter(LibraryFilters()) } },
                onJump = active?.let { it::jump },
                onJumpDone = { active?.jumpDone() },
                contentKey = tab,
                wideCards = tab == LibraryTab.GENRES,
                onShuffle = if (canShuffle) ({ titles.shufflePlay(onShufflePlay) }) else null,
                suppressInitialFocus = tabBarHasFocus,
                headerTitle = tabHeaderTitle,
                artworkUrls = if (tab == LibraryTab.GENRES) genreArtwork else emptyMap(),
                underTabs = tabsHeight.takeIf { tabs.isNotEmpty() },
                onControlsWidth = { controlsWidth = it },
                onPosition = { place = it },
                cardRequests = cardRequests
            )
        }
        // Keep the shared tab bar permanently composed at the top so moving between Recommended and grid tabs never
        // drops focus out of the bar.
        if (tabs.isNotEmpty()) {
            LibraryName(
                library.name,
                {
                    when {
                        active == null && tab != LibraryTab.GENRES -> null
                        shown.loading && shown.items.isEmpty() -> null
                        else -> place ?: itemCountLabel(shown.total, shown.parent, kind = tab)
                    }
                },
                Modifier.align(Alignment.TopStart)
            )
            // The controls of the tab share the line; what they leave is the tabs', faded where there are more.
            val controls = with(LocalDensity.current) { controlsWidth.toDp() }.takeIf { active != null } ?: 0.dp
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .height(tabsHeight - LibraryTabsGap)
                    .padding(end = TvLook.margin + controls)
                    .onFocusChanged { tabBarHasFocus = it.hasFocus }
                    .onPreviewKeyEvent {
                        // Down is for the titles; Sort and the rest are one Up from their first row.
                        if (it.key != Key.DirectionDown || tab == LibraryTab.RECOMMENDED || shown.items.isEmpty()) {
                            return@onPreviewKeyEvent false
                        }
                        if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) cardRequests++
                        true
                    },
                contentAlignment = Alignment.BottomStart
            ) {
                TvTabBar(
                    tabs = tabItems,
                    selected = tab,
                    onSelect = ::selectTab,
                    focus = tabFocus,
                    selectOnFocus = true,
                    rowTag = "grid:tabs",
                    verticalPadding = 0.dp,
                    horizontalPadding = TvLook.margin - TabPadding,
                    fadeEdges = true
                )
            }
        }
        BrowseClockOverlay()
    }
}

/** As many as stand in one row: under them a library's page is empty. */
private const val FEW_TITLES = 6

/** From the page's top to the first title's room: the library's name, its tabs, and the gap under them. */
@Composable
private fun libraryTabsHeight(): Dp {
    val density = LocalDensity.current
    val name = with(density) { TvPageName.lineHeight.toDp() }
    return TvLook.marginTop + name + TvLook.tabHeight * density.fontScale.coerceAtLeast(1f) + 12.dp + LibraryTabsGap
}

/**
 * BROWSE-08: the library's own name, with how many titles it holds, or where among them the viewer is (BROWSE-07). [count]
 * is read here alone, so a step through the titles composes this line and not the page.
 */
@Composable
private fun LibraryName(name: String, count: () -> String?, modifier: Modifier) {
    val said = count()
    Row(
        modifier.padding(start = TvLook.margin, end = 200.dp, top = TvLook.marginTop),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            name,
            style = TvPageName,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.alignByBaseline().weight(1f, fill = false).semantics { heading() }
        )
        if (said != null) {
            Text(
                said,
                color = DarkLook.second,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.alignByBaseline().testTag("grid:count")
            )
        }
    }
}

/** A picture behind a page that is about something else: enough of it to not be an empty page, never enough to read over. */
@Composable
private fun DimmedPicture(ref: ImageRef, account: Account) {
    if (!appearance().backdrops) return
    AsyncImage(
        model = heroImageRequest(heroArtUrl(account, ref)),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        alignment = BackdropAlignment,
        modifier = Modifier.fillMaxSize().drawWithContent {
            drawContent()
            drawRect(CatalogBackground.copy(alpha = .8f))
        }
    )
}

/**
 * The card a shelf page focuses coming back from a detail page, as "rowKey/itemId": the saved card [key] while it is
 * still on the page; else the card now at its place ([itemIndex]) in the same row; else the first card of the row now
 * at [rowIndex]. Null with no cards at all.
 */
internal fun shelfRestoreTarget(rows: List<HomeRow>, key: String, rowIndex: Int, itemIndex: Int): String? {
    val withCards = rows.filter { it.items.isNotEmpty() }
    if (withCards.isEmpty()) return null
    if (withCards.any { row -> row.items.any { "${row.key}/${it.id}" == key } }) return key
    val sameRow = withCards.firstOrNull { it.key == key.substringBeforeLast('/') }
    val row = sameRow ?: withCards[rowIndex.coerceIn(0, withCards.lastIndex)]
    val item = if (sameRow != null) row.items[itemIndex.coerceIn(0, row.items.lastIndex)] else row.items.first()
    return "${row.key}/${item.id}"
}

/** The card ("rowKey/itemId") [key] names, as its row's hero (a face's hero is the title its caption names). */
internal fun shelfHero(rows: List<HomeRow>, key: String?): MediaItem? = key?.let {
    rows.firstNotNullOfOrNull { row -> row.items.firstOrNull { "${row.key}/${it.id}" == key }?.let { row.heroItems[it.id] ?: it } }
}

/** Asks [requester] for focus once a frame for up to a second; true when it took focus. */
internal suspend fun requestFocusWithin(requester: FocusRequester): Boolean = withTimeoutOrNull(1_000) {
    var focused = false
    while (!focused) {
        withFrameNanos { }
        focused = runCatching { requester.requestFocus() }.getOrDefault(false)
    }
    true
} == true

/** Scrolls a shelf so its card at [index] is composed (and so can take focus), unless the card is already in view. */
internal suspend fun LazyListState.revealForRestore(index: Int) {
    snapshotFlow { layoutInfo.totalItemsCount }.first { it > 0 }
    if (layoutInfo.visibleItemsInfo.none { it.index == index }) scrollToItem(index)
}

/** Hero + horizontal shelves for the Movies / TV Shows Recommended tab (View 04). */
@Composable
internal fun RecommendedLibraryContent(
    account: Account,
    library: MediaItem,
    state: RecommendedLibraryState,
    tabBarHasFocus: Boolean,
    onUpToTabs: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    onRetry: () -> Unit,
    topReserve: Dp = libraryTabsHeight()
) {
    // HOME-29: the hero changes as one unit — the title and the backdrop read the same switch.
    val hero = rememberHeroSwitchState()
    HeroSwitchEffects(hero, account)
    // The card the viewer is on, remembered across the page rebuilding when they come back from a detail page.
    var savedFocus by rememberSaveable { mutableStateOf<String?>(null) }
    // Where that card sat (row, card), so a card gone by the time the page is back gives way to the one now in its place.
    var savedRow by rememberSaveable { mutableIntStateOf(0) }
    var savedItem by rememberSaveable { mutableIntStateOf(0) }
    val firstKey = state.rows.firstOrNull()?.let { row -> row.items.firstOrNull()?.let { "${row.key}/${it.id}" } }
    val savedHere = savedFocus?.let { key -> state.rows.any { row -> row.items.any { "${row.key}/${it.id}" == key } } } == true
    // The card a restore focuses, and until the switch shows a hero the page draws it, so the first frame back already
    // describes the card that will be focused: the saved one, the one now in its place, else the first card.
    val restoreKey = savedFocus?.let { shelfRestoreTarget(state.rows, it, savedRow, savedItem) } ?: firstKey
    val fallback = shelfHero(state.rows, restoreKey)
    val heroShown = hero.shown?.let { shown ->
        state.rows.firstNotNullOfOrNull { row -> row.items.firstOrNull { it.id == shown.id } } ?: shown
    }
        ?: fallback
    var initialFocused by remember { mutableStateOf(false) }
    // While the page brings back a saved card, focus landing elsewhere by default (or on the first card before the
    // saved card's shelf has arrived) must not take the saved card's place.
    var restoring by remember { mutableStateOf(savedFocus != null) }
    val compactHero = LocalDensity.current.fontScale > 1.15f
    val list = rememberLazyListState()
    // The card the viewer is on. When a refresh takes it away (a finished film leaves Continue watching), focus goes to
    // the card now in its place rather than falling out of the page (review-f1 #9).
    var focusedCard by remember { mutableStateOf<RecommendedFocus?>(null) }
    var recoverTo by remember { mutableStateOf<String?>(null) }
    val recover = remember { FocusRequester() }
    // The viewer going up to the tab bar lets go of the card. Only once the page placed its first focus, though: while
    // the page rebuilds after Back the tab bar can hold focus by default, and the card to restore must survive that.
    LaunchedEffect(tabBarHasFocus) {
        if (tabBarHasFocus && initialFocused) {
            focusedCard = null
            savedFocus = null
        }
    }
    LaunchedEffect(state.rows.isNotEmpty(), tabBarHasFocus, savedHere, state.settling) {
        if (initialFocused || state.rows.isEmpty()) return@LaunchedEffect

        // Brings the card's row and the card itself into the page (a card off the end of its shelf isn't composed and
        // can't take focus), then asks it for focus.
        suspend fun focusCard(key: String?): Boolean {
            val rowIndex = state.rows.indexOfFirst { row -> row.items.any { "${row.key}/${it.id}" == key } }
            if (key == null || rowIndex < 0) return false
            if (list.layoutInfo.visibleItemsInfo.none { it.index == rowIndex }) list.scrollToItem(rowIndex)
            recoverTo = key
            try {
                return requestFocusWithin(recover)
            } finally {
                recoverTo = null
            }
        }
        val saved = savedFocus
        when {
            // Coming back from a detail page, the hero and the focus belong to the card the viewer left, wherever it
            // sits, even when the tab bar took focus while the page rebuilt. After the app was stopped the shelves
            // arrive in turn, so a card not here yet may be in a shelf still coming.
            saved != null -> if (savedHere || !state.settling) {
                // A page with nothing focused is worse than the wrong card: failing that card, the first.
                initialFocused = focusCard(restoreKey) || focusCard(firstKey)
                restoring = false
            }
            !tabBarHasFocus -> initialFocused = focusCard(firstKey)
        }
    }
    LaunchedEffect(state.rows) {
        val lost = focusedCard ?: return@LaunchedEffect
        if (tabBarHasFocus || state.rows.isEmpty()) return@LaunchedEffect
        if (state.rows.any { row -> row.key == lost.row && row.items.any { it.id == lost.item } }) return@LaunchedEffect
        val rowIndex = state.rows.indexOfFirst { it.key == lost.row }.takeIf { it >= 0 } ?: lost.rowIndex.coerceAtMost(state.rows.lastIndex)
        val row = state.rows[rowIndex]
        val itemIndex = if (row.key == lost.row) lost.itemIndex.coerceAtMost(row.items.lastIndex) else 0
        recoverTo = "${row.key}/${row.items[itemIndex].id}"
        try {
            if (list.layoutInfo.visibleItemsInfo.none { it.index == rowIndex }) list.scrollToItem(rowIndex)
            requestFocusWithin(recover)
        } finally {
            recoverTo = null
        }
    }
    Box(Modifier.fillMaxSize().background(CatalogBackground).testTag("library:recommended")) {
        if (heroShown != null) {
            HeroBackdrop(
                heroShown,
                account,
                CatalogBackground,
                Modifier.fillMaxSize(),
                settleMillis = 0,
                readyMillis = HERO_SWITCH_READY_MILLIS,
                fadeMillis = HERO_SWITCH_FADE_MILLIS,
                switch = hero
            )
        }
        Column(Modifier.fillMaxSize().padding(top = topReserve)) {
            Box(
                // The library's name stands over the tabs. Room for the first title is kept only while one can still come.
                Modifier
                    .fillMaxWidth()
                    .height(
                        when {
                            heroShown == null && !state.loading -> 0.dp
                            compactHero -> 96.dp
                            else -> 156.dp
                        }
                    )
                    .padding(start = 48.dp, end = 48.dp, top = 6.dp)
                    .clipToBounds(),
                contentAlignment = Alignment.TopStart
            ) {
                if (heroShown != null) {
                    HeroTitleBlock(
                        item = heroShown,
                        account = account,
                        summaryLines = if (compactHero) 0 else 2,
                        logoHeight = if (compactHero) 36.dp else 48.dp,
                        subtitle = heroSubtitle(heroShown).takeUnless { compactHero },
                        compact = compactHero,
                        summary = homeHeroSummary(heroShown),
                        titleMaxLines = 1,
                        showFacts = homeHeroShowsFacts(heroShown, System.currentTimeMillis()),
                        logoReady = heroLogo(heroShown)?.let { hero.image(it) } != null,
                        switch = hero,
                        modifier = Modifier.width(TvLook.textWidth)
                    )
                }
            }
            when {
                state.loading && state.rows.isEmpty() -> Box(Modifier.padding(horizontal = 48.dp, vertical = 20.dp)) {
                    ArrivingShapes(Arriving.Shelves, tr("Loading…"), tv = true)
                }
                state.error != null && state.rows.isEmpty() -> Column(
                    Modifier.padding(horizontal = 48.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(state.error, color = DarkLook.error)
                    Button(onClick = onRetry) { Text(tr("Retry")) }
                }
                state.rows.isEmpty() -> Box(Modifier.padding(horizontal = 48.dp, vertical = 20.dp)) {
                    EmptyPage(
                        tvIcon(emptyGridIcon(library)),
                        tr("Nothing recommended in {library} yet.", "library" to library.name),
                        tv = true
                    )
                }
                else -> ShelfPivot(list) {
                    LazyColumn(
                        state = list,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(top = 6.dp, bottom = ShelfListEnd),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        itemsIndexed(state.rows, key = { _, row -> row.key }) { rowIndex, row ->
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    row.title,
                                    style = MaterialTheme.typography.titleLarge,
                                    modifier = Modifier.padding(horizontal = 48.dp).semantics { heading() }
                                )
                                val rowState = rememberLazyListState()
                                // A restore aimed at a card of this shelf scrolls it into the shelf, so it is composed.
                                LaunchedEffect(recoverTo) {
                                    val target = recoverTo ?: return@LaunchedEffect
                                    val index = row.items.indexOfFirst { "${row.key}/${it.id}" == target }
                                    if (index >= 0) rowState.revealForRestore(index)
                                }
                                ShelfRowScrolling {
                                    LazyRow(
                                        state = rowState,
                                        contentPadding = PaddingValues(horizontal = 48.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                                    ) {
                                        itemsIndexed(row.items, key = { _, item -> item.id }) { itemIndex, item ->
                                            val restoreHere = recoverTo == "${row.key}/${item.id}"
                                            val cardModifier = (if (restoreHere) Modifier.focusRequester(recover) else Modifier)
                                                .testTag("recommended:${row.key}:${item.id}")
                                                .onFocusChanged {
                                                    if (it.isFocused) {
                                                        hero.focus(row.heroItems[item.id] ?: item, fallback)
                                                        if (!restoring) {
                                                            savedFocus = "${row.key}/${item.id}"
                                                            savedRow = rowIndex
                                                            savedItem = itemIndex
                                                        }
                                                        focusedCard = RecommendedFocus(row.key, item.id, rowIndex, itemIndex)
                                                    }
                                                }
                                                .onPreviewKeyEvent {
                                                    if (rowIndex == 0 && it.type == KeyEventType.KeyDown && it.key == Key.DirectionUp) {
                                                        onUpToTabs()
                                                        true
                                                    } else {
                                                        false
                                                    }
                                                }
                                            if (item.type == "Person") {
                                                DetailPersonCard(
                                                    person = item,
                                                    account = account,
                                                    role = row.captions[item.id],
                                                    onClick = { onOpen(item) },
                                                    modifier = cardModifier
                                                )
                                            } else {
                                                CatalogCard(
                                                    item = item,
                                                    account = account,
                                                    wide = row.wide,
                                                    width = if (row.wide) 224.dp else 124.dp,
                                                    subtitle = homeRowSubtitle(row, item),
                                                    showResumeFrame = row.key == "rec:resume",
                                                    watching = row.key == "rec:resume",
                                                    shelf = true,
                                                    onClick = { onOpen(item) },
                                                    modifier = cardModifier
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A library, collection or folder without tabs: its titles as one grid, with the filter editor. */
@Composable
private fun LibraryGrid(
    vm: CatalogGridViewModel,
    state: CatalogGridState,
    catalogService: app.pictureshow.core.CatalogService,
    onOpen: (MediaItem) -> Unit,
    onShufflePlay: ((MediaItem) -> Unit)? = null
) {
    var filtering by remember { mutableStateOf(false) }
    if (filtering) LibraryFilterEditor(state, catalogService, vm::filter, vm::count) { filtering = false }
    val canShuffle = onShufflePlay != null && collectionPlayScope(state.parent.type, state.parent.collectionType) != null
    Box(Modifier.fillMaxSize()) {
        CatalogGrid(
            state,
            onOpen,
            vm::nearEnd,
            vm::sort,
            vm::retry,
            onFilters = { filtering = true },
            onDisplay = vm::display,
            onClearFilters = { vm.filter(LibraryFilters()) },
            onJump = vm::jump,
            onJumpDone = vm::jumpDone,
            onShuffle = if (canShuffle) ({ vm.shufflePlay(onShufflePlay) }) else null,
            clockOffset = true
        )
        BrowseClockOverlay()
    }
}

/** Where focus was on Recommended, so a refresh that removes that card can put focus back nearby. */
private data class RecommendedFocus(val row: String, val item: String, val rowIndex: Int, val itemIndex: Int)
