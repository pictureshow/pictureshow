/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.pictureshow.core.Account
import app.pictureshow.core.CatalogService
import app.pictureshow.core.HomeRow
import app.pictureshow.core.LibraryFilters
import app.pictureshow.core.LibraryTab
import app.pictureshow.core.MediaItem
import app.pictureshow.core.tr
import app.pictureshow.core.withoutConstraint
import app.pictureshow.ui.look.PrimaryScrollableTabRow
import app.pictureshow.ui.look.TopAppBar
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * BROWSE-08 on phones and tablets: a Movies or Shows library opens like the TV's, on Recommended, with All, Collections
 * and Genres beside it. Every other library, collection and folder is one grid.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TouchLibraryPage(
    account: Account,
    library: MediaItem,
    genre: String?,
    catalog: CatalogSession,
    service: CatalogService,
    onOpen: (MediaItem, CatalogGridState) -> Unit,
    onOpenGenre: (MediaItem) -> Unit,
    onShufflePlay: (MediaItem) -> Unit,
    onBack: () -> Unit,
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
        TouchLibraryGrid(titles, titlesState, service, onOpen, shuffle, onBack = onBack)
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
    val nothing = nothingToPlay()
    val collectionsState by collections.state.collectAsStateWithLifecycle()
    val genresState by genres.state.collectAsStateWithLifecycle()
    val tabs = shownLibraryTabs(library, collectionsState, genresState)
    var chosen by rememberLibraryTab(account, library)
    val tab = chosen.takeIf { it in tabs } ?: LibraryTab.RECOMMENDED
    Column(Modifier.fillMaxSize().testTag("touch:library")) {
        TopAppBar(
            title = { TouchCatalogHeading(library.name) },
            navigationIcon = {
                IconButton(onClick = onBack, modifier = Modifier.testTag("touch:back")) { Icon(touchActionIcon("back"), tr("Back")) }
            },
            actions = { TouchShuffle(titlesState.items.isNotEmpty()) { titles.shufflePlay(onShufflePlay, nothing) } }
        )
        PrimaryScrollableTabRow(tabs.indexOf(tab), edgePadding = 12.dp) {
            tabs.forEach { entry ->
                Tab(
                    selected = entry == tab,
                    onClick = { chosen = entry },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("touch:library-tab:${entry.name.lowercase()}"),
                    text = { Text(entry.title, maxLines = 1) }
                )
            }
        }
        when (tab) {
            LibraryTab.RECOMMENDED -> {
                val state by recommended.state.collectAsStateWithLifecycle()
                TouchRecommended(state, account, library, recommended::retry, { chosen = LibraryTab.LIBRARY }) { onOpen(it, titlesState) }
            }

            LibraryTab.LIBRARY -> {
                val noun = if (library.collectionType == "tvshows") TouchTitleNoun.Shows else TouchTitleNoun.Movies
                TouchLibraryGrid(titles, titlesState, service, onOpen, null, noun, onBack)
            }

            LibraryTab.COLLECTIONS ->
                TouchLibraryGrid(collections, collectionsState, service, onOpen, null, TouchTitleNoun.Collections, onBack)

            LibraryTab.GENRES -> {
                val artwork by genres.artwork.collectAsStateWithLifecycle()
                TouchGenres(genresState, artwork, genres::retry, onOpenGenre)
            }
        }
    }
}

@Composable
private fun nothingToPlay(): () -> Unit {
    val context = LocalContext.current
    return { Toast.makeText(context, tr("Couldn't find anything here to play."), Toast.LENGTH_SHORT).show() }
}

@Composable
internal fun TouchShuffle(shown: Boolean, onShuffle: () -> Unit) {
    if (!shown) return
    IconButton(onClick = onShuffle, modifier = Modifier.testTag("touch:shuffle")) {
        Icon(tvIcon("shuffle"), tr("Shuffle: play something from here"), Modifier.size(24.dp))
    }
}

@Composable
private fun TouchLibraryGrid(
    vm: CatalogGridViewModel,
    state: CatalogGridState,
    service: CatalogService,
    onOpen: (MediaItem, CatalogGridState) -> Unit,
    onShufflePlay: ((MediaItem) -> Unit)?,
    noun: TouchTitleNoun? = null,
    onBack: () -> Unit
) {
    val nothing = nothingToPlay()
    var filtering by remember { mutableStateOf(false) }
    if (filtering) LibraryFilterEditor(state, service, vm::filter, vm::count) { filtering = false }
    TouchCatalogGrid(
        state,
        { onOpen(it, state) },
        vm::nearEnd,
        vm::sort,
        vm::retry,
        onFilters = { filtering = true },
        onDisplay = vm::display,
        onClearFilters = { vm.filter(LibraryFilters()) },
        onRemoveFilter = { vm.filter(state.filters.withoutConstraint(it)) },
        onJump = vm::jump,
        onJumpDone = vm::jumpDone,
        onShuffle = onShufflePlay?.takeIf {
            app.pictureshow.core.collectionPlayScope(state.parent.type, state.parent.collectionType) != null
        }?.let { play -> { vm.shufflePlay(play, nothing) } },
        noun = noun,
        onBack = onBack
    )
}

@Composable
private fun TouchRecommended(
    state: RecommendedLibraryState,
    account: Account,
    library: MediaItem,
    onRetry: () -> Unit,
    onAll: () -> Unit,
    onOpen: (MediaItem) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("touch:recommended"),
        contentPadding = PaddingValues(vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        if (state.rows.isEmpty()) {
            item("notice") {
                Column(Modifier.fillMaxWidth().padding(horizontal = touchMargin()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    TouchCatalogError(state.error, onRetry)
                    if (state.loading) {
                        TouchCatalogLoading(tr("Finding something to watch…"), Arriving.Shelves)
                    } else if (state.error == null) {
                        Text(tr("Nothing recommended in {library} yet.", "library" to library.name))
                        androidx.compose.material3.Button(onAll, Modifier.heightIn(min = 48.dp)) { Text(tr("See all titles")) }
                    }
                }
            }
        }
        items(state.rows, key = HomeRow::key) { row ->
            TouchCatalogShelf(
                row.title,
                row.items,
                account,
                row.wide,
                subtitle = { homeRowSubtitle(row, it) },
                fromStartOnNewFirst = row.key == "rec:resume",
                watching = row.key == "rec:resume",
                onOpen = onOpen
            )
        }
    }
}

@Composable
private fun TouchGenres(state: CatalogGridState, artwork: Map<String, String>, onRetry: () -> Unit, onOpen: (MediaItem) -> Unit) {
    LazyVerticalGrid(
        GridCells.Adaptive(cardMinimum(148.dp)),
        Modifier.fillMaxSize().testTag("touch:genres"),
        contentPadding = PaddingValues(horizontal = touchMargin(), vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (state.error != null || state.loading) {
            item("notice", span = { GridItemSpan(maxLineSpan) }) {
                if (state.loading) {
                    TouchCatalogLoading(tr("Loading genres…"), Arriving.Wide.takeIf { state.items.isEmpty() }, cardMinimum(148.dp))
                } else {
                    TouchCatalogError(state.error, onRetry)
                }
            }
        }
        items(state.items, key = MediaItem::id) { genre ->
            TouchCatalogCard(
                genre,
                state.account,
                true,
                { onOpen(genre) },
                Modifier.fillMaxWidth(),
                reserveLines = false,
                artworkUrl = artwork[genre.id]
            )
        }
    }
}
