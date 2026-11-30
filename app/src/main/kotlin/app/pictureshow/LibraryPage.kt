/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.net.Uri
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Tab
import androidx.tv.material3.TabDefaults
import androidx.tv.material3.TabRow
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.ClientResult
import app.pictureshow.core.LibraryFilters
import app.pictureshow.core.LibraryTab
import app.pictureshow.core.MediaItem
import app.pictureshow.core.libraryTabs
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
        }
    }
}

private const val GENRE_CAP = 600

/**
 * BROWSE-08 on TV: a Movies or Shows library opens on its titles with tabs above them, Library, then Collections and
 * Genres once the server says it has some. Moving onto a tab shows it (TV tabs follow focus); the cards change under the
 * focused tab and focus stays there. Every tab is one [CatalogGrid], so sort, filters, the counter and the rail behave
 * the same on each. A genre card opens [genreRoute]. Other libraries, collections and folders are a plain grid.
 */
@Composable
internal fun TvLibraryPage(
    account: Account,
    library: MediaItem,
    genre: String?,
    catalog: CatalogSession,
    catalogService: app.pictureshow.core.CatalogService,
    onOpen: (MediaItem, CatalogGridState) -> Unit,
    onOpenGenre: (MediaItem) -> Unit
) {
    val tabbed = genre == null && library.type == "CollectionFolder" && library.collectionType in setOf("movies", "tvshows")
    val titles: CatalogGridViewModel = koinViewModel(
        key = if (genre != null) "grid:${library.id}:genre:$genre" else null,
        parameters = {
            if (genre != null) {
                parametersOf(account, library, catalog, GridScope(preferenceKey = "${library.id}:genre", genre = genre))
            } else {
                parametersOf(account, library, catalog)
            }
        }
    )
    val titlesState by titles.state.collectAsStateWithLifecycle()
    if (!tabbed) {
        LibraryGrid(titles, titlesState, catalogService, onOpen = { onOpen(it, titlesState) })
        return
    }
    val collections: CatalogGridViewModel = koinViewModel(
        key = "grid:${library.id}:collections",
        parameters = { parametersOf(account, library, catalog, GridScope(preferenceKey = "${library.id}:collections", boxSets = true)) }
    )
    val genres: GenreGridViewModel = viewModel(key = "grid:${library.id}:genres") { GenreGridViewModel(account, library, catalog) }
    TabbedLibrary(library, titles, collections, genres, catalogService, onOpen, onOpenGenre)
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
    onOpenGenre: (MediaItem) -> Unit
) {
    val titlesState by titles.state.collectAsStateWithLifecycle()
    val collectionsState by collections.state.collectAsStateWithLifecycle()
    val genresState by genres.state.collectAsStateWithLifecycle()
    // A tab, once shown, stays through its own sort, filter or failed reload, so the viewer can clear or retry it there
    // (review of Round 4, finding 1).
    val tabs = libraryTabs(
        library.collectionType,
        app.pictureshow.core.libraryTabCount(
            collectionsState.heldAny,
            collectionsState.total,
            collectionsState.items.isNotEmpty() || (!collectionsState.loading && collectionsState.error == null)
        ),
        app.pictureshow.core.libraryTabCount(genresState.heldAny, genresState.total, !genresState.loading && genresState.error == null)
    )
    var chosen by rememberSaveable(library.id) { mutableStateOf(LibraryTab.LIBRARY.name) }
    val tab = LibraryTab.valueOf(chosen).takeIf { it in tabs } ?: LibraryTab.LIBRARY
    val tabFocus = remember { LibraryTab.entries.associateWith { FocusRequester() } }
    val row: @Composable () -> Unit = {
        LibraryTabRow(tabs, tab, tabFocus) { chosen = it.name }
    }
    // One CatalogGrid call for every tab: a tab change swaps its state, so the header and the focused tab stay composed
    // (separate call sites per tab dropped focus out of the row on the emulator).
    val active = when (tab) {
        LibraryTab.LIBRARY -> titles
        LibraryTab.COLLECTIONS -> collections
        LibraryTab.GENRES -> null
    }
    val shown = when (tab) {
        LibraryTab.LIBRARY -> titlesState
        LibraryTab.COLLECTIONS -> collectionsState
        LibraryTab.GENRES -> genresState
    }
    var filtering by remember { mutableStateOf(false) }
    if (filtering && active != null) LibraryFilterEditor(shown, catalogService, active::filter) { filtering = false }
    CatalogGrid(
        shown,
        { opened -> if (active == null) onOpenGenre(opened) else onOpen(opened, shown) },
        { index -> active?.nearEnd(index) },
        { sortBy, descending -> active?.sort(sortBy, descending) },
        { if (active != null) active.retry() else genres.retry() },
        showSort = active != null,
        // No row while the library has only its titles (BROWSE-08): no empty tab row, nothing for focus to aim at.
        headFocus = tabFocus.getValue(tab).takeIf { tabs.isNotEmpty() },
        onFilters = active?.let { { filtering = true } },
        onDisplayList = active?.let { it::displayList },
        onClearFilters = active?.let { { it.filter(LibraryFilters()) } },
        onJump = active?.let { it::jump },
        onJumpDone = { active?.jumpDone() },
        tabs = row.takeIf { tabs.isNotEmpty() },
        contentKey = tab
    )
}

/** A library, collection or folder without tabs: its titles as one grid, with the filter editor. */
@Composable
private fun LibraryGrid(
    vm: CatalogGridViewModel,
    state: CatalogGridState,
    catalogService: app.pictureshow.core.CatalogService,
    onOpen: (MediaItem) -> Unit
) {
    var filtering by remember { mutableStateOf(false) }
    if (filtering) LibraryFilterEditor(state, catalogService, vm::filter) { filtering = false }
    CatalogGrid(
        state,
        onOpen,
        vm::nearEnd,
        vm::sort,
        vm::retry,
        onFilters = { filtering = true },
        onDisplayList = vm::displayList,
        onClearFilters = { vm.filter(LibraryFilters()) },
        onJump = vm::jump,
        onJumpDone = vm::jumpDone
    )
}

@Composable
private fun LibraryTabRow(
    tabs: List<LibraryTab>,
    selected: LibraryTab,
    focus: Map<LibraryTab, FocusRequester>,
    onSelect: (LibraryTab) -> Unit
) {
    TabRow(
        tabs.indexOf(selected),
        // Coming up from the cards lands on the tab being shown, not whichever is nearest.
        modifier = Modifier.focusProperties { onEnter = { focus[selected]?.requestFocus() } }.focusGroup().testTag("grid:tabs")
    ) {
        tabs.forEach { tab ->
            Tab(
                selected = tab == selected,
                onFocus = { if (tab != selected) onSelect(tab) },
                onClick = { onSelect(tab) },
                modifier = Modifier.height((36 * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp)
                    .focusRequester(focus.getValue(tab)).testTag("grid:tab:${tab.name.lowercase()}"),
                colors = TabDefaults.pillIndicatorTabColors(inactiveContentColor = CatalogMuted)
            ) {
                Box(Modifier.fillMaxHeight().padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                    Text(tab.label, maxLines = 1, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
