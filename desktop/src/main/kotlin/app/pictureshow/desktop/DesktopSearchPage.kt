/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package app.pictureshow.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pictureshow.core.*
import app.pictureshow.ui.*
import kotlinx.coroutines.launch
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip

/** CAT-14–16: fixed field, grouped shelves and one roving Tab stop per shelf. */
@Composable
internal fun SearchPage(state: DesktopState, c: DesktopController) {
    val account = state.account ?: return
    val search = state.search
    var fieldValue by remember { mutableStateOf(TextFieldValue(search.query)) }
    LaunchedEffect(search.query) {
        if (fieldValue.text != search.query) fieldValue = TextFieldValue(search.query, TextRange(search.query.length))
    }
    LaunchedEffect(state.returnFocus) {
        if (state.returnFocus == "search-field") fieldValue = fieldValue.copy(selection = TextRange(0, fieldValue.text.length))
    }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val field = remember { FocusRequester() }
    var type by androidx.compose.runtime.saveable.rememberSaveable(search.query) { mutableStateOf(SearchType.All) }
    val types = searchTypes(search.rows)
    val results = narrowedSearch(search.rows, type)
    LaunchedEffect(type) { list.scrollToItem(0) }
    // Rows arrive one by one, songs often before films. A viewer at the top stays there, not with the row that came first.
    remember(results.map { it.key }) {
        androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation {
            if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) list.requestScrollToItem(0)
        }
    }
    val firstTag = results.firstOrNull()?.let { row -> row.items.firstOrNull()?.let { "search:${row.key}:${it.id}" } }
    val firstRowIndex = listOf(search.storageError != null, search.completed && (search.someFailed || search.libraryError), search.showingFor != null).count { it }
    val enterResults: () -> Unit = {
        firstTag?.let { tag -> scope.launch {
            list.scrollToItem(firstRowIndex)
            androidx.compose.runtime.withFrameNanos { }
            DesktopUiProbe.requestFocus[tag]?.requestFocus()
        } }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val inset = LocalPageInset.current
    val posterWidth = posterWidth(maxWidth)
    val episodeWidth = stillWidth(maxWidth)
    CatalogTabScope(Modifier.fillMaxSize().catalogPage()) {
        Column(Modifier.fillMaxSize()) {
            PageHeader("Search")
            Column(Modifier.fillMaxWidth().padding(start = inset, end = inset, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    fieldValue, { value ->
                        val text = value.text.take(SEARCH_QUERY_LIMIT)
                        val changed = text != fieldValue.text
                        fieldValue = value.copy(text = text, selection = TextRange(value.selection.start.coerceAtMost(text.length), value.selection.end.coerceAtMost(text.length)))
                        if (changed) c.searchQuery(text)
                    },
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().focusRequester(field).probe("search-field").semantics { contentDescription = "Search your libraries" }
                        .onFocusChanged { if (it.isFocused) fieldValue = fieldValue.copy(selection = TextRange(0, fieldValue.text.length)) }
                        .onPreviewKeyEvent { e ->
                            if (e.type == KeyEventType.KeyDown && !e.isAltPressed && !e.isCtrlPressed && !e.isMetaPressed && e.key == Key.DirectionDown && firstTag != null) {
                                enterResults(); true
                            } else false
                        },
                    singleLine = true, shape = RoundedCornerShape(28.dp),
                    colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = Color.White.copy(alpha = .06f), focusedContainerColor = Color.White.copy(alpha = .08f), unfocusedBorderColor = Color.White.copy(alpha = .14f)),
                    placeholder = { Text("Movies, shows, people, music…") },
                    leadingIcon = { Icon(app.pictureshow.tvIcon("search"), null, Modifier.padding(start = 6.dp).size(22.dp)) },
                    trailingIcon = { if (search.query.isNotEmpty()) DesktopTooltip("Clear") { IconButton(onClick = { c.searchQuery(""); field.requestFocus() }, modifier = Modifier.controlFocus().probe("search-clear")) { Icon(app.pictureshow.touchActionIcon("close"), "Clear", Modifier.size(20.dp)) } } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { c.rememberSearch(); enterResults() })
                )
                // One kind at a time, once the answers hold more than one.
                if (types.isNotEmpty()) FlowRow(Modifier.offset(x = (-6).dp).probe("search-type"), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val chosen = type.takeIf { it in types } ?: SearchType.All
                    types.forEach { PageTab(it.label, it == chosen, "search-type:$it") { type = it } }
                }
                LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp).graphicsLayer { alpha = if (search.loading) 1f else 0f }.then(if (search.loading) Modifier.semantics { contentDescription = "Searching" } else Modifier.clearAndSetSemantics {}), trackColor = Color.Transparent)
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(state = list, modifier = Modifier.fillMaxSize().probe("search-results"), contentPadding = PaddingValues(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                    if (normalizeSearch(search.query).length < 2) {
                        item { SearchMessage("Find something to watch or listen to", if (normalizeSearch(search.query).isEmpty()) "Search titles, people and music across all your libraries." else "Enter at least 2 characters to search your libraries.") }
                        if (search.recent.isNotEmpty()) {
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    ShelfHeading("Recent searches", Modifier.padding(bottom = 4.dp))
                                    search.recent.forEachIndexed { i, term ->
                                        val shape = RoundedCornerShape(10.dp)
                                        Row(Modifier.padding(horizontal = inset - 12.dp).widthIn(max = 560.dp).fillMaxWidth().heightIn(min = 44.dp).controlFocus(shape, insetRing = true).probe("search-recent:$i").clip(shape)
                                            .clickable(role = Role.Button) { c.searchQuery(term, immediate = true); field.requestFocus() }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            Icon(app.pictureshow.tvIcon("history"), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(term, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                    Box(Modifier.padding(horizontal = inset)) { InlineTextAction("Clear recent searches", "search-clear-recent", { c.rememberSearch(clear = true); field.requestFocus() }) }
                                }
                            }
                        }
                    }
                    search.storageError?.let { item { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = inset).semantics { liveRegion = LiveRegionMode.Polite }) } }
                    if (search.completed && (search.someFailed || search.libraryError)) item {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SearchMessage(if (search.allFailed) "Search is unavailable" else "Some results are unavailable", if (search.allFailed) "Check your server or connection, then try again." else if (search.libraryError) "Some library names couldn't load. Try again to tell copies apart." else "The results that loaded are shown below. Try again for the remaining groups.")
                            FilledTonalButton(onClick = { c.searchQuery(search.query, immediate = true); field.requestFocus() }, modifier = Modifier.padding(horizontal = inset).controlFocus().probe("search-retry")) { Text("Retry") }
                        }
                    }
                    if (search.completed && !search.someFailed && search.rows.isEmpty()) item { SearchMessage("No results for “${normalizeSearch(search.query)}”", "Try another title, person or artist.") }
                    search.showingFor?.let { meant ->
                        item { Text("No results for “${normalizeSearch(search.query)}”. Showing “$meant”.", modifier = Modifier.padding(horizontal = inset).semantics { liveRegion = LiveRegionMode.Polite }) }
                    }
                    items(results, key = { it.key }) { row ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            ShelfHeading(row.title)
                            CatalogLane("search:${row.key}", row.items.firstOrNull()?.id) {
                                DesktopLane {
                                    items(row.items, key = { it.id }) { item ->
                                        val tag = "search:${row.key}:${item.id}"
                                        val library = search.libraries[item.id]
                                        val round = item.type == "Person" || item.type == "MusicArtist"
                                        DesktopCard(item, account, row.wide, { c.openSearchResult(item) },
                                            Modifier.width(if (round) 132.dp else if (row.wide) episodeWidth else posterWidth).catalogLaneItem(item.id)
                                                .focusProperties { if (row == results.first()) up = field }.probe(tag), tag = tag,
                                            announcement = listOfNotNull(catalogAnnouncement(item), library).joinToString(". "), round = round,
                                            title = item.name, subtitle = searchCardLine(item, library))
                                    }
                                }
                            }
                        }
                    }
                    seerrOffersRow(c, search)
                }
                VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        }
    }
    }
}

/** Which show, or which year; and which library, where the same name is in more than one. */
private fun searchCardLine(item: MediaItem, library: String?): String = listOfNotNull(
    if (item.type == "Episode") item.seriesName else item.productionYear?.toString(), if (item.type == "Episode") episodeCode(item) else null, library
).filter(String::isNotBlank).joinToString(" · ")

@Composable private fun SearchMessage(title: String, body: String) {
    Column(Modifier.padding(horizontal = LocalPageInset.current).widthIn(max = 560.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Person results open their credit list; ordinary titles keep the existing detail route. */
@Composable internal fun SearchPersonPage(state: DesktopState, c: DesktopController) {
    val account = state.account ?: return
    val grid = rememberLazyGridState()
    val inset = LocalPageInset.current
    val (episodes, titles) = remember(state.items) { state.items.partition { it.type == "Episode" } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val poster = posterWidth(maxWidth)
        Column(Modifier.fillMaxSize()) {
            PageHeader(state.person?.name.orEmpty())
            LazyVerticalGrid(columns = GridCells.Adaptive(poster), state = grid, modifier = Modifier.weight(1f).catalogPage(), contentPadding = PaddingValues(start = inset, end = inset, top = 8.dp, bottom = 32.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                if (!state.busy && state.items.isEmpty() && state.error == null) item(span = { GridItemSpan(maxLineSpan) }) { SearchMessage("No titles to show", "This person has no movies or shows in your libraries.") }
                val card: @Composable (app.pictureshow.core.MediaItem) -> Unit = { item ->
                    DesktopCard(item, account, false, { c.open(item) }, Modifier.fillMaxWidth().probe("person:${item.id}"), announcement = catalogAnnouncement(item), tag = "person:${item.id}")
                }
                items(titles, key = { it.id }) { card(it) }
                // Stills are wide and posters tall: each kind gets rows of its own, stills two columns each.
                if (titles.isNotEmpty() && episodes.isNotEmpty()) item(key = "episodes", span = { GridItemSpan(maxLineSpan) }) {
                    Text("Episodes", Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp))
                }
                items(episodes, key = { it.id }, span = { GridItemSpan(minOf(2, maxLineSpan)) }) { card(it) }
                if (state.items.size < state.total) item(span = { GridItemSpan(maxLineSpan) }) { InlineTextAction("Load more", "person-more", c::morePerson, enabled = !state.busy) }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(top = HEADER_HEIGHT))
    }
}
