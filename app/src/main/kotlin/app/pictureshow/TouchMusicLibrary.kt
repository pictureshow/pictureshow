/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pictureshow.core.Account
import app.pictureshow.core.MediaItem
import app.pictureshow.core.music.ArtistRole
import app.pictureshow.core.music.MusicFilter
import app.pictureshow.core.music.MusicListState
import app.pictureshow.core.music.MusicSection
import app.pictureshow.core.music.MusicSort
import app.pictureshow.core.music.albumArtistLine
import app.pictureshow.core.music.musicLetterAt
import app.pictureshow.core.music.musicListState
import app.pictureshow.core.music.musicSorts
import app.pictureshow.core.tr
import app.pictureshow.core.trIn
import app.pictureshow.ui.look.FilterChip
import app.pictureshow.ui.look.PrimaryScrollableTabRow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * A phone's music library: For you, then every album, artist, song and playlist, each with its count, order, filter
 * and, where the list is long and by name, the letters down its edge.
 */
@Composable
internal fun TouchMusicLibrary(vm: MusicLibraryViewModel, host: MusicHost, onOpen: (MediaItem, ArtistRole?) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val account = state.account
    val browse = vm.browse
    val context = LocalContext.current
    LaunchedEffect(state.message) {
        state.message?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            vm.dismissMessage()
        }
    }
    val pager = rememberPagerState(initialPage = browse.tab.ordinal) { MusicTab.entries.size }
    val scope = rememberCoroutineScope()
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.distinctUntilChanged().collect {
            browse.tab = MusicTab.entries[it]
            if (browse.tab == MusicTab.FOR_YOU) vm.ensureLandingLoaded()
        }
    }
    var searching by rememberSaveable { mutableStateOf(false) }
    val short = isShortTouchWindow()
    val shuffle = {
        vm.shuffleAll { tracks ->
            account.musicPlay(tracks, null, "shuffle:${state.library.id}", tr("Shuffle all"), shuffle = true)?.let(host::request)
        }
    }
    Column(Modifier.fillMaxSize().testTag("music:library")) {
        if (searching) {
            MusicSearch(browse, account, host, onOpen) { searching = false }
            return@Column
        }
        if (!short) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    state.library.name,
                    Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.headlineMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                MusicLibraryActions(state.shuffling, shuffle) { searching = true }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            PrimaryScrollableTabRow(
                selectedTabIndex = pager.currentPage,
                modifier = Modifier.weight(1f),
                edgePadding = 4.dp,
                minTabWidth = 48.dp
            ) {
                MusicTab.entries.forEach { tab ->
                    Tab(
                        selected = tab.ordinal == pager.currentPage,
                        onClick = { scope.launch { pager.animateScrollToPage(tab.ordinal) } },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("music:tab:${tab.name}"),
                        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        selectedContentColor = MaterialTheme.colorScheme.onSurface
                    ) {
                        Text(tab.title, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    }
                }
            }
            // A phone on its side gives the title's line to the covers.
            if (short) MusicLibraryActions(state.shuffling, shuffle) { searching = true }
        }
        HorizontalPager(pager, Modifier.weight(1f)) { page ->
            val tab = MusicTab.entries[page]
            if (tab == MusicTab.FOR_YOU) {
                MusicForYou(state.landing, account, host, { vm.ensureLandingLoaded(force = true) }, onOpen)
            } else {
                MusicShelfPage(tab, browse.shelf(tab), state.library, account, host, vm, onOpen)
            }
        }
    }
}

@Composable
private fun MusicLibraryActions(shuffling: Boolean, onShuffle: () -> Unit, onSearch: () -> Unit) {
    MusicIconButton("shuffle", tr("Shuffle all"), Modifier.testTag("music:shuffle-all"), enabled = !shuffling, onClick = onShuffle)
    MusicIconButton("search", tr("Search this library"), Modifier.testTag("music:search"), onClick = onSearch)
}

/** Three across on a phone, as many as fit on anything wider, and two where large text needs the room. */
@Composable
internal fun musicColumns(width: Dp): Int = when {
    width >= 600.dp -> (width / 158.dp).toInt()
    LocalDensity.current.fontScale >= 1.6f -> 2
    else -> 3
}

/** This phone's Artists tab says "artists" whichever of the two lists it shows. */
private fun MusicSection.onPhone() = if (this == MusicSection.ALBUM_ARTISTS) MusicSection.ARTISTS else this

private const val WAITING = 18

@Composable
private fun MusicShelfPage(
    tab: MusicTab,
    shelf: MusicShelf,
    library: MediaItem,
    account: Account,
    host: MusicHost,
    vm: MusicLibraryViewModel,
    onOpen: (MediaItem, ArtistRole?) -> Unit
) {
    val state by shelf.state.collectAsStateWithLifecycle()
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    var filtering by rememberSaveable { mutableStateOf(false) }
    var seen by rememberSaveable { mutableStateOf(state.generation) }
    LaunchedEffect(state.generation) {
        if (seen != state.generation) {
            seen = state.generation
            grid.scrollToItem(0)
        }
    }
    LaunchedEffect(grid, state.generation, state.total) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.let { (it.firstOrNull()?.index ?: 0) to (it.lastOrNull()?.index ?: 0) } }
            .distinctUntilChanged().collect { (first, last) -> shelf.show(first, last) }
    }
    val songs = state.section == MusicSection.SONGS
    val total = state.total ?: 0
    Column(Modifier.fillMaxSize()) {
        if (state.total != 0 || state.filter.count > 0 || state.section == MusicSection.ARTISTS) {
            FlowRow(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (state.total == null) tr("Loading…") else musicCounted(state.section.onPhone(), total),
                    Modifier.weight(1f).testTag("music:count").semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                MusicSortPill(state, shelf::sort)
                if (tab != MusicTab.GENRES && tab != MusicTab.PLAYLISTS) {
                    MusicPill(
                        if (state.filter.count > 0) tr("Filter: {n}", "n" to state.filter.count) else tr("Filter"),
                        Modifier.testTag("music:filter"),
                        lead = "filter",
                        on = state.filter.count > 0 || state.section == MusicSection.ARTISTS
                    ) { filtering = true }
                }
            }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val columns = if (songs) 1 else musicColumns(maxWidth)
            val rail = state.hasRail
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = grid,
                modifier = Modifier.fillMaxSize().testTag("music:grid"),
                contentPadding = if (songs) {
                    PaddingValues(top = 4.dp, bottom = 16.dp)
                } else {
                    PaddingValues(16.dp, 8.dp, if (rail) TOUCH_LETTER_RAIL_WIDTH else 16.dp, 16.dp)
                },
                verticalArrangement = Arrangement.spacedBy(if (songs) 0.dp else 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // By position, with one shape for each kind of row: a jump reuses what is on screen instead of building it.
                // Its shape is there before its answer, so the covers land in place instead of pushing a notice away.
                items(
                    if (state.total == null &&
                        state.error == null
                    ) {
                        WAITING
                    } else {
                        total
                    },
                    contentType = { if (songs) "song" else "card" }
                ) { index ->
                    val item = state.item(index)
                    when {
                        item == null -> if (songs) MusicSongWaiting() else MusicCardWaiting()
                        songs -> TouchMusicSongRow(item, null, account, host, number = "", onPlay = {
                            // The songs around it that have been read, in the order shown.
                            val tracks = state.pages.toSortedMap().values.flatten()
                            account.musicPlay(tracks, item, "SONGS:${library.id}:${state.sort}", tr("Songs"))?.let(host::request)
                        }, onOpen = onOpen)
                        state.section == MusicSection.GENRES -> MusicGenreCard(item) { onOpen(item, null) }
                        else -> MusicCard(item, account, Modifier.fillMaxWidth(), artist = tab == MusicTab.ARTISTS) {
                            val role = if (state.section == MusicSection.ARTISTS) ArtistRole.ARTIST else ArtistRole.ALBUM_ARTIST
                            onOpen(item, role.takeIf { tab == MusicTab.ARTISTS })
                        }
                    }
                }
            }
            val list = musicListState(state.total == null, total, state.error)
            if (list != MusicListState.READY && list != MusicListState.LOADING) {
                MusicShelfMessage(list, state, shelf)
            } else if (state.error != null) {
                Surface(Modifier.align(Alignment.BottomCenter).padding(16.dp), shape = MaterialTheme.shapes.medium, tonalElevation = 6.dp) {
                    Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(state.error?.message.orEmpty(), Modifier.weight(1f, fill = false))
                        TextButton({
                            val visible = grid.layoutInfo.visibleItemsInfo
                            shelf.retry()
                            shelf.show(visible.firstOrNull()?.index ?: 0, visible.lastOrNull()?.index ?: 0)
                        }) { Text(tr("Retry")) }
                    }
                }
            }
            if (rail && state.letters.isNotEmpty()) {
                // A letter's first title can land mid-row, after the last of the letter before; the one asked for is the one marked.
                var jumped by remember(state.letters) { mutableStateOf<Pair<String, Int>?>(null) }
                val current by remember(state.letters, columns) {
                    derivedStateOf {
                        val first = grid.firstVisibleItemIndex
                        jumped?.takeIf { it.second / columns == first / columns }?.first ?: musicLetterAt(state.letters, first)
                    }
                }
                TouchLetterRail(
                    remember(state.letters) { state.letters.keys.toList() },
                    current,
                    waiting = null,
                    onLetter = { letter, _ ->
                        state.letters[letter]?.let {
                            jumped = letter to it
                            scope.launch { grid.scrollToItem(it) }
                        }
                    },
                    modifier = Modifier.align(Alignment.CenterEnd).padding(vertical = 8.dp),
                    marked = true
                )
            }
        }
    }
    if (filtering) MusicFilterSheet(tab, state, vm.browse.shelf(MusicTab.GENRES), shelf::filter) { filtering = false }
}

private fun musicNoneMatch(section: MusicSection): String = when (section) {
    MusicSection.ALBUMS -> tr("No albums match this filter.")
    MusicSection.ARTISTS, MusicSection.ALBUM_ARTISTS -> tr("No artists match this filter.")
    MusicSection.SONGS -> tr("No songs match this filter.")
    MusicSection.PLAYLISTS -> tr("No playlists match this filter.")
    MusicSection.GENRES -> tr("No genres match this filter.")
    MusicSection.FAVORITES -> tr("No favorites match this filter.")
}

@Composable
private fun MusicShelfMessage(list: MusicListState, state: MusicShelfState, shelf: MusicShelf) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (list) {
            MusicListState.EMPTY -> if (state.filter.count > 0) {
                Text(musicNoneMatch(state.section))
                Button({
                    shelf.filter(MusicFilter())
                }, Modifier.heightIn(min = 48.dp).testTag("music:clear-filter")) { Text(tr("Clear filter")) }
            } else {
                Text(musicNoneYet(state.section.onPhone()))
            }
            MusicListState.INACCESSIBLE -> Text(tr("This account can't open this music."))
            MusicListState.EXPIRED -> Text(tr("Your session has expired. Sign in again."))
            else -> TouchCatalogError(state.error?.message ?: tr("Couldn't load this."), shelf::retry)
        }
    }
}

/** The controls above a list: a filled pill, quieter than a button and taller than a chip. */
@Composable
internal fun MusicPill(
    label: String,
    modifier: Modifier = Modifier,
    lead: String? = null,
    trail: String? = null,
    on: Boolean = false,
    onClick: () -> Unit
) {
    val container = if (on) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.surfaceContainerHigh
    val content = if (on) MaterialTheme.colorScheme.onTertiary else MaterialTheme.colorScheme.onSurface
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        color = container,
        contentColor = content
    ) {
        Row(
            Modifier.heightIn(min = 36.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            lead?.let { Icon(remember(it) { musicIcon(it) }, null, Modifier.size(18.dp)) }
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            trail?.let { Icon(remember(it) { musicIcon(it) }, null, Modifier.size(16.dp)) }
        }
    }
}

@Composable
private fun MusicSortPill(state: MusicShelfState, onSort: (MusicSort) -> Unit) {
    val sorts = musicSorts(state.section)
    if (sorts.size < 2) return
    var open by remember { mutableStateOf(false) }
    Box {
        MusicPill(
            state.sort.title,
            Modifier.testTag("music:sort").semantics { contentDescription = tr("Sort: {order}", "order" to state.sort.title) },
            trail = "chevron-down"
        ) { open = true }
        DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.medium) {
            sorts.forEach { sort ->
                DropdownMenuItem(
                    text = { Text(sort.title) },
                    onClick = {
                        open = false
                        onSort(sort)
                    },
                    trailingIcon = { if (sort == state.sort) Icon(remember { musicIcon("check") }, null, Modifier.size(18.dp)) },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { if (sort == state.sort) stateDescription = tr("Selected") }
                )
            }
        }
    }
}

// For translators: a decade of music: "1990s".
private fun decadeLabel(decade: Int?): String = decade?.let { tr("{year}s", "year" to it) } ?: trIn("years", "Any")

/** What to keep in the list. Each choice applies as it is made, so the list behind the sheet answers at once. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun MusicFilterSheet(
    tab: MusicTab,
    state: MusicShelfState,
    genres: MusicShelf,
    onFilter: (MusicFilter, MusicSection) -> Unit,
    onClose: () -> Unit
) {
    val filter = state.filter
    val section = state.section
    val genreState by genres.state.collectAsStateWithLifecycle()
    var pickingGenre by remember { mutableStateOf(false) }
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (pickingGenre) MusicIconButton("back", tr("Back to filters")) { pickingGenre = false }
            Text(
                if (pickingGenre) tr("Genre") else tr("Filter"),
                Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleLarge
            )
            if (!pickingGenre && (filter.count > 0 || section == MusicSection.ARTISTS)) {
                TextButton({
                    onFilter(MusicFilter(), if (tab == MusicTab.ARTISTS) MusicSection.ALBUM_ARTISTS else section)
                }, Modifier.testTag("music:filter:clear")) { Text(tr("Clear")) }
            }
        }
        if (pickingGenre) {
            LazyColumn(Modifier.fillMaxWidth().padding(horizontal = touchMargin())) {
                item {
                    TouchRadioRow(filter.genreId == null, onClick = {
                        onFilter(filter.copy(genreId = null, genre = null), section)
                        pickingGenre = false
                    }) { Text(tr("Any genre"), Modifier.weight(1f)) }
                }
                items(genreState.total ?: 0) { index ->
                    LaunchedEffect(index / 20) { genres.show((index - 10).coerceAtLeast(0), index + 10) }
                    val genre = genreState.item(index)
                    TouchRadioRow(genre != null && filter.genreId == genre.id, enabled = genre != null, onClick = {
                        if (genre != null) onFilter(filter.copy(genreId = genre.id, genre = genre.name), section)
                        pickingGenre = false
                    }) { Text(genre?.name.orEmpty(), Modifier.weight(1f)) }
                }
            }
            return@ModalBottomSheet
        }
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = touchMargin())) {
            item {
                TouchSwitchRow(tr("Favorites only"), null, filter.favorites, "music:filter:favorites") {
                    onFilter(filter.copy(favorites = it), section)
                }
            }
            if (tab == MusicTab.ARTISTS) {
                item {
                    TouchSwitchRow(
                        tr("Everyone who appears on a song"),
                        tr("Guests too, not only the artists with albums here."),
                        section == MusicSection.ARTISTS,
                        "music:filter:everyone"
                    ) { onFilter(filter, if (it) MusicSection.ARTISTS else MusicSection.ALBUM_ARTISTS) }
                }
            }
            item {
                TouchNavRow(tr("Genre"), filter.genre ?: trIn("genre", "Any")) {
                    pickingGenre = true
                }
            }
            if (tab != MusicTab.ARTISTS) {
                item {
                    Text(tr("Years"), Modifier.padding(top = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyLarge)
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val now = java.time.Year.now().value / 10 * 10
                        (listOf(null) + (now downTo 1950 step 10).toList()).forEach { decade ->
                            FilterChip(
                                selected = filter.decade == decade,
                                onClick = { onFilter(filter.copy(decade = decade), section) },
                                label = { Text(decadeLabel(decade)) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/** A cover, its name and its artist. Both lines keep their room whatever they hold, so rows stay level. */
@Composable
internal fun MusicCard(
    item: MediaItem,
    account: Account,
    modifier: Modifier = Modifier,
    artist: Boolean = item.type == "MusicArtist",
    onClick: () -> Unit
) {
    Column(
        modifier.clip(MaterialTheme.shapes.small).clickable(onClick = onClick).testTag("music:card:${item.id}")
            .semantics(mergeDescendants = true) {
                contentDescription =
                    listOf(
                        item.name,
                        albumArtistLine(item),
                        item.productionYear?.toString().orEmpty()
                    ).filter(String::isNotBlank).joinToString(", ")
            }
    ) {
        val shape = if (artist) CircleShape else MaterialTheme.shapes.small
        if (item.type == "Playlist") {
            TouchCatalogArtwork(item, account, false, Modifier.fillMaxWidth().aspectRatio(1f).clip(shape))
        } else {
            MusicItemCover(
                item,
                account,
                Modifier.fillMaxWidth().aspectRatio(1f),
                item.name.takeIf {
                    !artist
                },
                shape,
                if (artist) "person" else "note"
            )
        }
        Text(
            item.name,
            Modifier.fillMaxWidth().padding(top = 6.dp),
            style = MaterialTheme.typography.labelLarge,
            textAlign = if (artist) androidx.compose.ui.text.style.TextAlign.Center else null,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!artist) {
            val line = albumArtistLine(item).ifBlank {
                item.childCount?.takeIf { it > 0 && item.type == "Playlist" }?.let { songsCounted(it) }
                    ?: item.productionYear?.toString().orEmpty()
            }
            Text(
                line,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                minLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** A card's room before its answer comes: the same height to the line, so nothing moves when it does. */
@Composable
private fun MusicCardWaiting() {
    Column {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.surfaceContainer)
        )
        Text("", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelLarge, minLines = 1)
        Text("", style = MaterialTheme.typography.bodySmall, minLines = 1)
    }
}

@Composable
private fun MusicSongWaiting() {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainer))
        Box(
            Modifier.padding(start = 14.dp).width(140.dp).heightIn(min = 12.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainer)
        )
    }
}

/** ACCESS-01: the server's genre pictures are collages of things a viewer may not be able to open, so a genre is its name on a color. */
@Composable
private fun MusicGenreCard(item: MediaItem, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).clip(MaterialTheme.shapes.small).background(
            remember(item.id) {
                placeholderTint(item.id)
            }
        )
            .clickable(onClick = onClick).testTag("music:card:${item.id}").padding(12.dp),
        contentAlignment = Alignment.BottomStart
    ) {
        Text(item.name, style = MaterialTheme.typography.labelLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

/** Shelves of what was played, added and released, and a mix made from it. */
@Composable
private fun MusicForYou(
    landing: MusicLandingState,
    account: Account,
    host: MusicHost,
    onRetry: () -> Unit,
    onOpen: (MediaItem, ArtistRole?) -> Unit
) {
    val card = 132.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.3f)

    fun androidx.compose.foundation.lazy.LazyListScope.shelf(name: String, title: String, rows: List<MediaItem>) {
        if (rows.isEmpty()) return
        item(key = name) {
            MusicShelfHeading(title)
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(rows, key = MediaItem::id) { item ->
                    MusicCard(item, account, Modifier.width(card)) {
                        if (item.type == "Audio") {
                            account.musicPlay(rows.filter { it.type == "Audio" }, item, "shelf:$name", title)?.let(host::request)
                        } else {
                            onOpen(item, ArtistRole.ALBUM_ARTIST.takeIf { item.type == "MusicArtist" })
                        }
                    }
                }
            }
        }
    }
    LazyColumn(
        Modifier.fillMaxSize().testTag("music:for-you"),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        if (!landing.hasAny) {
            item(key = "status") {
                Column(Modifier.padding(16.dp)) {
                    when {
                        landing.loading || !landing.loaded && landing.error == null -> TouchCatalogLoading(tr("Loading music…"))
                        landing.error != null -> TouchCatalogError(landing.error.message, onRetry)
                        else -> Text(tr("Play some music and it will show up here."))
                    }
                }
            }
        }
        shelf("played", tr("Recently played"), landing.recentlyPlayed)
        shelf("added", tr("Recently added"), landing.recentlyAdded)
        if (landing.instantMix.isNotEmpty()) {
            item(key = "mix") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MusicShelfHeading(landing.instantMixTitle, Modifier.weight(1f))
                    MusicIconButton("play", tr("Play {name}", "name" to landing.instantMixTitle), Modifier.padding(end = 4.dp)) {
                        account.musicPlay(
                            landing.instantMix,
                            null,
                            "mix:for-you",
                            landing.instantMixTitle
                        )?.let(host::request)
                    }
                }
            }
            items(landing.instantMix.take(6), key = { "mix:${it.id}" }) { song ->
                TouchMusicSongRow(song, null, account, host, number = "", onOpen = onOpen, onPlay = {
                    account.musicPlay(landing.instantMix, song, "mix:for-you", landing.instantMixTitle)?.let(host::request)
                })
            }
        }
        shelf("top-artists", tr("Most played artists"), landing.mostPlayedArtists)
        shelf("top-albums", tr("Most played albums"), landing.mostPlayedAlbums)
        shelf("released", tr("New releases"), landing.recentlyReleased)
    }
}

@Composable
internal fun MusicShelfHeading(title: String, modifier: Modifier = Modifier) {
    Text(
        title,
        modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 10.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium
    )
}

/** MUS-01's search, in place: this library's artists, albums and songs as the words are typed. */
@Composable
private fun MusicSearch(
    browse: MusicBrowse,
    account: Account,
    host: MusicHost,
    onOpen: (MediaItem, ArtistRole?) -> Unit,
    onClose: () -> Unit
) {
    val found by browse.found.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf(found.query) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    // Coming back from an album found here keeps what was found, and leaves the keyboard down.
    LaunchedEffect(Unit) { if (text.isEmpty()) focus.requestFocus() }
    val close = {
        browse.search("")
        onClose()
    }
    BackHandler(onBack = close)
    Column(Modifier.fillMaxSize().imePadding()) {
        TextField(
            text,
            {
                text = it
                browse.search(it)
            },
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).focusRequester(focus).testTag("music:search:field"),
            placeholder = { Text(tr("Search your music"), maxLines = 1) },
            leadingIcon = { MusicIconButton("back", tr("Close search"), onClick = close) },
            trailingIcon = {
                if (text.isNotEmpty()) {
                    MusicIconButton("close", tr("Clear search"), size = 16.dp) {
                        text = ""
                        browse.search("")
                        focus.requestFocus()
                    }
                }
            },
            singleLine = true,
            shape = CircleShape,
            colors = TextFieldDefaults.colors(
                cursorColor = MaterialTheme.colorScheme.tertiary,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                keyboard?.hide()
                focusManager.clearFocus()
            })
        )
        LazyColumn(Modifier.fillMaxSize().testTag("music:found"), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (found.query.isNotEmpty() && found.none) {
                item {
                    Box(Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
                        when {
                            found.loading -> Text(tr("Searching…"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            found.error != null -> TouchCatalogError(found.error?.message) { browse.search(text) }
                            else -> Text(tr("Nothing here matches “{words}”.", "words" to found.query))
                        }
                    }
                }
            }
            listOf(MusicSection.ARTISTS to found.artists, MusicSection.ALBUMS to found.albums).forEach { (section, rows) ->
                if (rows.isNotEmpty()) {
                    item(key = section.name) {
                        MusicShelfHeading(section.title)
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(rows, key = MediaItem::id) { item ->
                                MusicCard(item, account, Modifier.width(112.dp)) {
                                    onOpen(item, ArtistRole.ALBUM_ARTIST.takeIf { section == MusicSection.ARTISTS })
                                }
                            }
                        }
                    }
                }
            }
            if (found.songs.isNotEmpty()) {
                item(key = MusicSection.SONGS.name) { MusicShelfHeading(tr("Songs")) }
                items(found.songs, key = MediaItem::id) { song ->
                    TouchMusicSongRow(song, null, account, host, number = "", onOpen = onOpen, onPlay = {
                        account.musicPlay(found.songs, song, "search:${found.query}", "“${found.query}”")?.let(host::request)
                    })
                }
            }
        }
    }
}
