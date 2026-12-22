/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.pictureshow.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import app.pictureshow.core.*
import app.pictureshow.ui.*
import app.pictureshow.core.playback.*
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import androidx.compose.ui.input.pointer.onPointerEvent

private fun <T> ClientResult<T>.success() = (this as? ClientResult.Success)?.value

@Composable
internal fun LibraryPage(state: DesktopState, c: DesktopController) {
    val account = state.account ?: return
    val library = state.library ?: return
    if (c.isLiveTvView(library)) { DesktopLiveTvPage(c); return }
    val hasTabs = libraryTabs(library.collectionType, null, null).isNotEmpty() && libraryFiltersOffered(library)
    var selected by rememberSaveable(account.key, library.id) {
        mutableStateOf(if (hasTabs && !state.catalog.filters.active) LibraryTab.RECOMMENDED else LibraryTab.LIBRARY)
    }
    var sets by remember(account, library.id) { mutableStateOf(ItemPage()) }
    var genres by remember(account, library.id) { mutableStateOf(ItemPage()) }
    if (hasTabs) LaunchedEffect(account, library.id) {
        launch { sets = c.client.namedItems(account, "BoxSet", library.id).success() ?: ItemPage() }
        launch { genres = c.client.namedItems(account, "Genres", library.id).success() ?: ItemPage() }
    }
    val pageKey = LocalDesktopPage.current
    LaunchedEffect(library.id) {
        if (hasTabs && DesktopUiProbe.lastFocus[pageKey] == null && selected == LibraryTab.RECOMMENDED) {
            withFrameNanos { }
            DesktopUiProbe.requestFocus["library-tab:$selected"]?.requestFocus()
        }
    }
    val tabs = if (!hasTabs) emptyList() else libraryTabs(library.collectionType,
        libraryTabCount(sets.items.isNotEmpty(), sets.totalRecordCount, true),
        libraryTabCount(genres.items.isNotEmpty(), genres.totalRecordCount, true))
    Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CatalogHeading(library.name, Modifier.weight(1f))
            if (selected == LibraryTab.LIBRARY) Text(listOfNotNull(state.catalog.filters.genre, titleCountLabel(state.total)).joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (tabs.isNotEmpty()) DesktopToolRow {
            tabs.forEach { tab ->
                FilterChip(selected == tab, { selected = tab },
                    { Text(if (tab == LibraryTab.LIBRARY) "All" else tab.label) },
                    Modifier.controlFocus().probe("library-tab:$tab"))
            }
        }
        when (selected) {
            LibraryTab.LIBRARY -> AllTitles(state, c)
            LibraryTab.RECOMMENDED -> Recommendations(account, library, c)
            else -> key(selected) {
                val genre = selected == LibraryTab.GENRES
                val page = if (genre) genres else sets
                val grid = rememberLazyGridState()
                val reads = remember { Semaphore(6) }
                var error by remember { mutableStateOf<String?>(null) }
                var retry by remember { mutableIntStateOf(0) }
                val end = page.items.size
                if (end < page.totalRecordCount && end > 0) LaunchedEffect(end, retry) {
                    snapshotFlow { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) >= end - 10 }
                        .first { it }
                    val more = c.client.namedItems(account, if (genre) "Genres" else "BoxSet", library.id, startIndex = end)
                    val items = (page.items + more.success()?.items.orEmpty()).distinctBy { it.id }
                    if (items.size == end) error = "Could not load more"
                    else if (genre) genres = page.copy(items = items) else sets = page.copy(items = items)
                }
                error?.let { TextButton({ error = null; retry++ }) { Text("$it · Retry") } }
                Box(Modifier.weight(1f)) {
                    LazyVerticalGrid(GridCells.Adaptive(if (genre) 196.dp else 148.dp), state = grid,
                        modifier = Modifier.fillMaxSize().padding(end = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(page.items, key = { it.id }) { item ->
                            CatalogCard(item, account, genre, {
                                if (genre) {
                                    selected = LibraryTab.LIBRARY
                                    c.setLibraryFilters(state.catalog.filters.copy(genre = item.name))
                                } else c.open(item)
                            }, Modifier.focusOutline().probe("group:${item.id}"), announcement = catalogAnnouncement(item),
                                artwork = if (!genre) collageArtwork(item, account, false, c) else { modifier ->
                                    val still by produceState<MediaItem?>(null, account, library.id, item.id) {
                                        val query = libraryQuery(library, "CommunityRating,SortName", true, LibraryFilters(genre = item.name), limit = 1)
                                        value = reads.withPermit { c.client.items(account, query).success()?.items?.firstOrNull() }
                                    }
                                    val title = still
                                    if (title != null && heroBackdrop(title) != null) DesktopHomeBackdrop(account, title, modifier)
                                    else CatalogArtwork(title ?: item, account, true, modifier)
                                })
                        }
                    }
                    VerticalScrollbar(rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.Recommendations(account: Account, library: MediaItem, c: DesktopController) {
    var shelves by remember(account, library.id) { mutableStateOf<List<HomeRow>?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(library.id, account, retry) {
        val tv = library.collectionType == "tvshows"
        val resume = async { c.client.libraryResume(account, library.id).success()?.items.orEmpty() }
        val next = async { if (tv) c.client.libraryNextUp(account, library.id).success()?.items.orEmpty() else emptyList() }
        val personal = async { if (tv) emptyList() else movieRecommendationRows(c.client.movieRecommendations(account, library.id).success().orEmpty()) }
        val titles = listOf("DateCreated" to "Recently added", "PremiereDate" to "Recently released", "CommunityRating" to "Top rated")
            .map { (sort, title) -> async {
                val result = c.client.items(account, libraryQuery(library, sort, true, LibraryFilters(), limit = 16))
                HomeRow(sort, title, result.success()?.items.orEmpty())
            } }
        val first = listOf(HomeRow("resume", "Continue watching", resume.await(), wide = true),
            HomeRow("next", "Next up", next.await(), wide = true)).filter { it.items.isNotEmpty() }
        if (first.isNotEmpty()) shelves = first
        shelves = first + personal.await() + titles.awaitAll().filter { it.items.isNotEmpty() }
    }
    val rows = shelves
    if (rows == null) { LinearProgressIndicator(); return }
    if (rows.isEmpty()) { TextButton({ shelves = null; retry++ }) { Text("No recommendations · Retry") }; return }
    var hero by remember(library.id) { mutableStateOf<MediaItem?>(null) }
    val list = rememberLazyListState()
    Box(Modifier.weight(1f)) {
        LazyColumn(Modifier.fillMaxSize().padding(end = 16.dp), state = list, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item { DesktopHomeHero(account, hero ?: rows.first().items.first(), 164.dp) }
            items(rows, key = { it.key }) { row ->
                CatalogHeading(row.title, section = true)
                val lane = rememberLazyListState()
                LazyRow(state = lane, horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(vertical = 10.dp)) {
                    items(row.items, key = { it.id }) { item ->
                        CatalogCard(item, account, row.wide, { c.open(item) },
                            Modifier.width(if (row.wide) 238.dp else 158.dp).onFocusChanged { if (it.isFocused) hero = item }
                                .onPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Enter) { hero = item }
                                .focusOutline().probe("rec:${row.key}:${item.id}"), announcement = catalogAnnouncement(item))
                    }
                }
                if (lane.canScrollForward || lane.canScrollBackward) HorizontalScrollbar(rememberScrollbarAdapter(lane), Modifier.fillMaxWidth().height(8.dp))
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable
internal fun LibraryFilterBar(state: DesktopState, c: DesktopController) {
    val library = state.library ?: return
    val account = state.account ?: return
    val applied = state.catalog.filters
    var open by remember(library.id) { mutableStateOf(false) }
    val opener = remember { FocusRequester() }
    val keys = DesktopMenuRegistration(open, opener) { open = false }
    OutlinedButton({ open = true }, Modifier.focusRequester(opener).controlFocus().probe("filters")) {
        Text(if (applied.active) "Filter (${applied.constraintKeys().size})" else "Filter")
    }
    val scope = rememberCoroutineScope()
    var picking by remember(library.id) { mutableStateOf(false) }
    var message by remember(library.id, applied) { mutableStateOf<String?>(null) }
    OutlinedButton({
        picking = true
        scope.launch {
            val result = c.client.items(account, libraryQuery(library, "Random", false, applied, limit = 1))
            picking = false
            val item = result.success()?.items?.firstOrNull()
            if (item != null) c.open(item) else message = (result as? ClientResult.Failure)?.error?.message ?: "No matching titles"
        }
    }, Modifier.controlFocus().probe("random"), enabled = !picking && state.total > 0) { Text("Surprise me") }
    message?.let { Text(it) }
    if (!open) return
    var draft by remember { mutableStateOf(applied) }
    val shows = library.collectionType == "tvshows"
    val facets = state.catalog.facets ?: LibraryFacets()
    var languages by remember { mutableStateOf(LibraryLanguages()) }
    LaunchedEffect(library.id) { c.loadFacets() }
    LaunchedEffect(state.catalog.facets) {
        if (state.catalog.facets != null) languages = c.client.languages(account, library).success() ?: LibraryLanguages()
    }
    AlertDialog(onDismissRequest = { open = false }, modifier = Modifier.onPreviewKeyEvent(keys),
        title = { Text("Filter") },
        confirmButton = { Button({ open = false; c.setLibraryFilters(draft) }, Modifier.probe("filter-apply")) { Text("Apply") } },
        dismissButton = { TextButton({ draft = LibraryFilters() }, Modifier.probe("filter-clear")) { Text("Clear") } },
        text = {
            val scroll = rememberScrollState()
            Box {
                Column(Modifier.fillMaxWidth().padding(end = 16.dp).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("unwatched" to draft.unwatched, "in-progress" to draft.inProgress, "watched" to draft.watched,
                            "favorite" to draft.favorite, "has-subtitles" to draft.hasSubtitles, "has-trailer" to draft.hasTrailer,
                            "has-extras" to draft.hasExtras).forEach { (key, on) ->
                            FilterChip(on, { draft = when (key) {
                                "favorite" -> draft.copy(favorite = !on)
                                "has-subtitles" -> draft.copy(hasSubtitles = !on)
                                "has-trailer" -> draft.copy(hasTrailer = !on)
                                "has-extras" -> draft.copy(hasExtras = !on)
                                else -> draft.withWatchState(key, !on)
                            } }, { Text(draft.constraintLabel(key)) }, Modifier.controlFocus().probe("filter-$key"))
                        }
                    }
                    if (shows) Choice("Status", listOf(null to "Any", SeriesStatus.Continuing to "Still running", SeriesStatus.Ended to "Ended"),
                        draft.status, "filter-status") { draft = draft.copy(status = it) }
                    Choice("Genre", listOf(null to "Any") + facets.genres.distinct().map { it to it }, draft.genre, "filter-genre") { draft = draft.copy(genre = it) }
                    NamedFilter("Studio", draft.studio, account, library, c) { draft = draft.copy(studio = it?.name) }
                    NamedFilter("Person", draft.personName, account, library, c) { draft = draft.copy(personName = it?.name, personId = it?.id) }
                    if (facets.tags.isNotEmpty()) NamedFilter("Tag", draft.tag, account, library, c, facets.tags) { draft = draft.copy(tag = it?.name) }
                    Choice("Year", listOf(null to "Any") + facets.years.sortedDescending().map { it to it.toString() }, draft.year, "filter-year") { draft = draft.copy(year = it) }
                    Choice("Age rating", listOf(null to "Any") + facets.ratings.map { it to it }, draft.officialRating, "filter-rating") { draft = draft.copy(officialRating = it) }
                    val widths = if (shows) listOf(VideoResolution.ANY, VideoResolution.HD, VideoResolution.UHD) else VideoResolution.entries
                    Choice("Picture quality", widths.map { it to if (shows && it == VideoResolution.HD) "HD or better" else it.summary() },
                        draft.resolution, "filter-resolution") { draft = draft.copy(resolution = it) }
                    Choice("Disc type", listOf(null to "Any", "Dvd" to "DVD", "BluRay" to "Blu-ray", "Iso" to "ISO", "VideoFile" to "Video file"),
                        draft.videoType, "filter-disc") { draft = draft.copy(videoType = it) }
                    fun choices(values: List<LanguageFacet>) = listOf(null to "Any") + filterLanguages(values, ::trackLanguage).map { it to it.name }
                    if (languages.audio.isNotEmpty()) Choice("Audio", choices(languages.audio), draft.audio, "filter-audio") { draft = draft.copy(audio = it) }
                    if (languages.subtitles.isNotEmpty()) Choice("Subtitles", choices(languages.subtitles), draft.subtitles, "filter-subtitles") { draft = draft.copy(subtitles = it) }
                    state.catalog.facetsError?.let { Text(it); TextButton({ c.loadFacets() }) { Text("Retry") } }
                }
                VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd))
            }
        })
}

@Composable
private fun NamedFilter(label: String, selected: String?, account: Account, library: MediaItem, c: DesktopController,
    tags: List<String>? = null, change: (MediaItem?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val opener = remember { FocusRequester() }
    val field = remember { FocusRequester() }
    val tag = "filter-${label.lowercase()}"
    Box {
        OutlinedButton({ open = true }, Modifier.focusRequester(opener).controlFocus().probe(tag)) { Text("$label · ${selected ?: "Any"}") }
        if (!open) return@Box
        var term by remember { mutableStateOf("") }
        var results by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
        var error by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(term) {
            if (tags != null) results = tags.filter { it.contains(term, true) }.map { MediaItem(it, it, "Tag") }
            else {
                if (term.isNotBlank()) delay(250)
                val page = c.client.namedItems(account, "${label}s", library.id, term.trim())
                results = page.success()?.items.orEmpty()
                error = (page as? ClientResult.Failure)?.error?.message
            }
        }
        DesktopDropdownMenu(open, { open = false }, opener, field, Modifier.widthIn(min = 300.dp, max = 420.dp)) {
            OutlinedTextField(term, { term = it }, label = { Text("Find a ${label.lowercase()}") }, singleLine = true,
                modifier = Modifier.padding(horizontal = 12.dp).fillMaxWidth().focusRequester(field).probe("$tag-search"))
            DropdownMenuItem({ Text("Any") }, { open = false; change(null) }, Modifier.menuItemFocus())
            error?.let { Text(it) }
            results.take(60).forEach { result ->
                DropdownMenuItem({ Text(result.name) }, { open = false; change(result) }, Modifier.menuItemFocus())
            }
        }
    }
}

/** Keep a draggable handle for toolbars wider than the window, including at large type sizes. */
@Composable
internal fun DesktopToolRow(content: @Composable RowScope.() -> Unit) {
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), content = content)
        if (scroll.maxValue > 0) HorizontalScrollbar(rememberScrollbarAdapter(scroll), Modifier.fillMaxWidth().height(8.dp))
    }
}
