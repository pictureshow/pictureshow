/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.pictureshow.desktop

import androidx.compose.foundation.interaction.collectIsHoveredAsState
import app.pictureshow.ui.look.CircularProgressIndicator
import app.pictureshow.ui.look.OutlinedButton
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.input.pointer.onPointerEvent

internal fun <T> ClientResult<T>.success() = (this as? ClientResult.Success)?.value

@Composable
internal fun LibraryPage(state: DesktopState, c: DesktopController) {
    val account = state.account ?: return
    val library = state.library ?: return
    if (c.isLiveTvView(library)) { DesktopLiveTvPage(c); return }
    val hasTabs = libraryTabs(library.collectionType, null, null).isNotEmpty() && libraryFiltersOffered(library)
    var selected by rememberSaveable(account.key, library.id) {
        // SET-30. A library with a filter on opens where the filter shows.
        mutableStateOf(if (!hasTabs || state.catalog.filters.active) LibraryTab.LIBRARY else when (state.settings.libraryOpens) {
            DesktopLibraryOpens.Recommended -> LibraryTab.RECOMMENDED
            DesktopLibraryOpens.All -> LibraryTab.LIBRARY
            DesktopLibraryOpens.LastUsed -> LibraryTab.entries.find { it.name == c.libraryTabs.last(account, library.id) } ?: LibraryTab.RECOMMENDED
        })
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
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val page = maxWidth
    val inset = LocalPageInset.current
    // A page with few titles would be mostly empty: one of theirs fills it, darkened.
    val few = state.items.takeIf { selected == LibraryTab.LIBRARY && !state.busy && state.total in 1..12 }?.firstOrNull { shownBackdrop(it) != null }
    if (few != null) DesktopPagePicture(account, few, Shade.bottomHome, androidx.compose.ui.geometry.Rect(0f, 0f, 1f, 1f)) { 1f }
    Column(Modifier.fillMaxSize()) {
        PageHeader(library.name) {
            tabs.forEach { tab -> PageTab(if (tab == LibraryTab.LIBRARY) tr("All") else tab.label, selected == tab, "library-tab:$tab") { selected = tab; c.libraryTabs.remember(account, library.id, tab.name) } }
        }
        when (selected) {
            LibraryTab.LIBRARY -> AllTitles(state, c)
            LibraryTab.RECOMMENDED -> Recommendations(state, account, library, c, page)
            else -> key(selected) {
                val genre = selected == LibraryTab.GENRES
                val shown = if (genre) genres else sets
                val grid = rememberLazyGridState()
                // A genre shows its best rated title that no genre before it shows; in order, so the pictures are the same each time.
                val stills = remember { mutableStateMapOf<String, MediaItem>() }
                if (genre) LaunchedEffect(account, genres.items) {
                    genres.items.filter { it.id !in stills }.chunked(6).forEach { some ->
                        some.map { one -> async { one.id to c.client.items(account, libraryQuery(library, "CommunityRating,SortName", true, LibraryFilters(genre = one.name), limit = 12)).success()?.items.orEmpty() } }
                            .awaitAll().forEach { (id, titles) -> genreStill(titles, stills.values.mapTo(HashSet()) { it.id })?.let { stills[id] = it } }
                    }
                }
                var error by remember { mutableStateOf<String?>(null) }
                var retry by remember { mutableIntStateOf(0) }
                val end = shown.items.size
                if (end < shown.totalRecordCount && end > 0) LaunchedEffect(end, retry) {
                    snapshotFlow { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) >= end - 10 }
                        .first { it }
                    val more = c.client.namedItems(account, if (genre) "Genres" else "BoxSet", library.id, startIndex = end)
                    val items = (shown.items + more.success()?.items.orEmpty()).distinctBy { it.id }
                    if (items.size == end) error = tr("Could not load more. Try again.")
                    else if (genre) genres = shown.copy(items = items) else sets = shown.copy(items = items)
                }
                error?.let { TextButton({ error = null; retry++ }, Modifier.padding(horizontal = inset - 12.dp).controlFocus()) { Text(it) } }
                Box(Modifier.weight(1f)) {
                    LazyVerticalGrid(GridCells.Adaptive(if (genre) WideLook.wideCardWidth else WideLook.posterWidth), state = grid, modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = inset, end = inset, top = 8.dp, bottom = 32.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        items(shown.items, key = { it.id }) { item ->
                            DesktopCard(item, account, genre, {
                                if (genre) {
                                    selected = LibraryTab.LIBRARY
                                    c.setLibraryFilters(state.catalog.filters.copy(genre = item.name))
                                } else c.open(item)
                            }, Modifier.probe("group:${item.id}"), announcement = catalogAnnouncement(item),
                                artwork = if (!genre) collageArtwork(item, account, false, c) else { modifier ->
                                    val title = stills[item.id]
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
}

/** HOME-15: shows like the two this viewer last watched, liked or has next, for a Shows library. */
private suspend fun becauseOfShows(c: DesktopController, account: Account, library: String, resumed: List<MediaItem>, next: List<MediaItem>): List<HomeRow> = coroutineScope {
    val played = async { c.client.historyItems(account, parentId = library, includeItemTypes = "Episode", limit = 20).success()?.items.orEmpty() }
    val liked = async { c.client.historyItems(account, parentId = library, includeItemTypes = "Series", filters = "IsFavorite", sortBy = "DateCreated", limit = 6).success()?.items.orEmpty() }
    fun show(episode: MediaItem): MediaItem? {
        val id = episode.seriesId?.takeIf(String::isNotBlank) ?: return null
        val name = episode.seriesName?.takeIf(String::isNotBlank) ?: return null
        return MediaItem(id, name, "Series")
    }
    val seeds = ((played.await() + resumed).mapNotNull(::show).map { it to false } + liked.await().map { it to true } + next.mapNotNull(::show).map { it to false }).distinctBy { it.first.id }.take(2)
    val like = seeds.map { (seed, _) -> async { c.client.similar(account, seed.id).success()?.items.orEmpty().filter { it.type == "Series" } } }.awaitAll()
    val seen = mutableSetOf<String>()
    seeds.mapIndexedNotNull { i, (seed, isLiked) ->
        becauseYouWatchedRow("because:$i", seed, likeWatched(like[i], seeds.map { it.first }).filter { it.id !in seen }, isLiked)?.also { row -> seen += row.items.map { it.id } }
    }
}

/** What is like the shows [watched], without them: a show in two libraries is two items on the server, and each is "similar" to the other. */
internal fun likeWatched(similar: List<MediaItem>, watched: List<MediaItem>): List<MediaItem> {
    fun title(item: MediaItem) = item.name.trim().lowercase()
    val seen = watched.map(::title).toSet()
    return similar.filter { title(it) !in seen }.distinctBy { title(it) to it.productionYear }
}

/** The first of [titles] with a wide picture that isn't [shown] already; else one that has a wide picture, else any. */
internal fun genreStill(titles: List<MediaItem>, shown: Set<String>): MediaItem? {
    val wide = titles.filter { heroBackdrop(it) != null }
    return wide.firstOrNull { it.id !in shown } ?: wide.firstOrNull() ?: titles.firstOrNull()
}

@Composable
private fun ColumnScope.Recommendations(state: DesktopState, account: Account, library: MediaItem, c: DesktopController, page: Dp) {
    val shelves = state.catalog.recommended?.takeIf { it.account == account.key && it.library == library.id }?.rows
    fun show(rows: List<HomeRow>?) = c.updateState { s ->
        if (s.account?.key != account.key || s.library?.id != library.id) s
        else s.copy(catalog = s.catalog.copy(recommended = rows?.let { DesktopRecommended(account.key, library.id, it) }))
    }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(library.id, account, retry) {
        // What Back brought is whole already, and gives way only to a whole new answer.
        val kept = shelves != null
        val tv = library.collectionType == "tvshows"
        val resume = async { c.client.libraryResume(account, library.id).success()?.items.orEmpty() }
        val next = async { if (tv) c.client.nextUpRow(account, state.catalog.preferences?.nextUp ?: NextUpRule(), library.id).success()?.items.orEmpty() else emptyList() }
        val personal = async { if (tv) becauseOfShows(c, account, library.id, resume.await(), next.await()) else movieRecommendationRows(c.client.movieRecommendations(account, library.id).success().orEmpty()) }
        val titles = listOf("DateCreated" to tr("Recently added"), "PremiereDate" to tr("Recently released"), "CommunityRating" to tr("Top rated"))
            .map { (sort, title) -> async {
                val result = c.client.items(account, libraryQuery(library, sort, true, LibraryFilters(), limit = 16))
                HomeRow(sort, title, result.success()?.items.orEmpty())
            } }
        val first = listOf(HomeRow("resume", tr("Continue watching"), resume.await(), wide = true),
            HomeRow("next", tr("Next up"), nextUpBesideResume(resume.await(), next.await()), wide = true)).filter { it.items.isNotEmpty() }
        if (first.isNotEmpty() && !kept) show(first)
        var known = first + personal.await() + titles.awaitAll().filter { it.items.isNotEmpty() }
        if (!kept) show(known)
        // The slower reads go below what is there already, so nothing moves under the mouse.
        fun shown(items: Deferred<List<MediaItem>>) = async<ClientResult<ItemPage>> { ClientResult.Success(ItemPage(items.await())) }
        val more = DesktopPersonalHome(account, c.client, state.catalog.preferences ?: HomePreferences(), this, shown(resume), shown(next), library) {}
        for (row in listOfNotNull("personal:continue-series".takeIf { tv }, "personal:top-genres", "personal:people").map { key -> async { more.row(key).let { (it as? ClientResult.Success)?.value } } })
            row.await()?.let { known = known + it; if (!kept) show(known) }
        if (kept && known.isNotEmpty()) show(known)
    }
    val rows = shelves
    if (rows == null) { LoadingShapes(LoadingPage.Rows, Modifier.weight(1f)); return }
    if (rows.isEmpty()) {
        EmptyPage(app.pictureshow.tvIcon(app.pictureshow.libraryIconKind(library.collectionType, library.name)), tr("Nothing here yet"), "", Modifier.weight(1f).fillMaxWidth()) { QuietButton({ show(null); retry++ }, Modifier.controlFocus()) { Text(tr("Refresh")) } }
        return
    }
    val list = rememberLazyListState()
    Box(Modifier.weight(1f)) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
            items(rows, key = { it.key }) { row ->
                Column(verticalArrangement = Arrangement.spacedBy(HEADING_GAP)) {
                    ShelfHeading(row.title)
                    CatalogLane("rec:${row.key}", row.items.first().id) {
                        DesktopLane {
                            items(row.items, key = { it.id }) { item ->
                                val person = item.type == "Person"
                                val caption = row.captions[item.id]
                                DesktopCard(item, account, row.wide, { c.open(item) },
                                    Modifier.width(if (person) WideLook.personWidth else if (row.wide) WideLook.wideCardWidth else WideLook.posterWidth).catalogLaneItem(item.id).probe("rec:${row.key}:${item.id}"),
                                    announcement = listOfNotNull(catalogAnnouncement(item), caption).joinToString(", "), round = person, subtitle = caption)
                            }
                        }
                    }
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

/** Picks one title from what the library shows now, for people who can't. */
@Composable
internal fun SurpriseButton(state: DesktopState, c: DesktopController) {
    val library = state.library ?: return
    val account = state.account ?: return
    val scope = rememberCoroutineScope()
    var picking by remember(library.id) { mutableStateOf(false) }
    var message by remember(library.id, state.catalog.filters) { mutableStateOf<String?>(null) }
    ToolIcon(tr("Surprise me"), DesktopGlyph.Dice, "random", enabled = !picking && state.total > 0) {
        picking = true
        scope.launch {
            var result: ClientResult<ItemPage>? = null
            var item: MediaItem? = null
            // BROWSE-13: something not watched yet comes first.
            for (query in surpriseQueries(libraryQuery(library, "Random", false, state.catalog.filters, limit = 1))) {
                result = c.client.items(account, query)
                item = result.success()?.items?.firstOrNull()
                if (item != null || result is ClientResult.Failure) break
            }
            picking = false
            if (item != null) c.open(item) else message = (result as? ClientResult.Failure)?.error?.message ?: tr("No matching titles")
        }
    }
    message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
}

/** One of a page's lists, beside its name; an amber line stands under the one that is open. */
@Composable
internal fun PageTab(label: String, selected: Boolean, tag: String, modifier: Modifier = Modifier, overPicture: Boolean = false, onClick: () -> Unit) {
    val look = LocalLook.current
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(modifier.height(WideLook.tabHeight).controlFocus(ArtShape).probe(tag).clip(ArtShape).selectable(selected, interaction, null, role = Role.Tab, onClick = onClick).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Text(label, style = MaterialTheme.typography.titleMedium, color = if (selected || hovered || overPicture) look.text else look.second, maxLines = 1)
        if (selected) Box(Modifier.matchParentSize(), contentAlignment = Alignment.BottomCenter) { Box(Modifier.fillMaxWidth().height(WideLook.chosenBar).background(look.amber, androidx.compose.foundation.shape.CircleShape)) }
    }
}

/** A tool with its word: what it is set to, or what it does. */
@Composable
internal fun ToolButton(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tag: String, modifier: Modifier = Modifier, on: Boolean = false, opens: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    QuietButton(onClick, modifier.controlFocus().height(40.dp).probe(tag), enabled = enabled, contentPadding = PaddingValues(start = 14.dp, end = if (opens) 10.dp else 16.dp)) {
        Icon(icon, null, Modifier.size(18.dp), tint = if (on) LocalLook.current.amber else LocalContentColor.current)
        Text(label, Modifier.padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (opens) Icon(app.pictureshow.touchActionIcon("chevron-down"), null, Modifier.padding(start = 4.dp).size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun ToolIcon(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tag: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    DesktopTooltip(label) {
        Box(modifier.size(40.dp).controlFocus(androidx.compose.foundation.shape.CircleShape).probe(tag).clip(androidx.compose.foundation.shape.CircleShape).background(LocalLook.current.quietButton).clickable(enabled = enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
            Icon(icon, label, Modifier.size(18.dp), tint = LocalLook.current.text.copy(alpha = if (enabled) 1f else .4f))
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
