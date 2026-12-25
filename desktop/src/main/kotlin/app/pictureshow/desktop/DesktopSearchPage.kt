/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package app.pictureshow.desktop

import app.pictureshow.ui.look.LinearProgressIndicator
import app.pictureshow.ui.look.OutlinedTextField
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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
    val idle = normalizeSearch(search.query).isEmpty() && search.rows.isEmpty()
    val suggested = if (idle) searchSuggestions(account, state, c) else emptyList()
    val types = searchTypes(search.rows)
    val results = if (idle) suggested else narrowedSearch(search.rows, type)
    LaunchedEffect(type) { list.scrollToItem(0) }
    // Rows arrive one by one, songs often before films. A viewer at the top stays there, not with the row that came first.
    remember(results.map { it.key }) {
        androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation {
            if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) list.requestScrollToItem(0)
        }
    }
    val firstTag = results.firstOrNull()?.let { row -> row.items.firstOrNull()?.let { "search:${row.key}:${it.id}" } }
    val recents = idle && search.recent.isNotEmpty()
    val firstRowIndex = listOf(search.storageError != null, search.completed && (search.someFailed || search.libraryError), search.showingFor != null).count { it }
    val enterResults: () -> Unit = {
        if (recents) DesktopUiProbe.requestFocus["search-recent:0"]?.requestFocus()
        else firstTag?.let { tag -> scope.launch {
            list.scrollToItem(firstRowIndex)
            androidx.compose.runtime.withFrameNanos { }
            DesktopUiProbe.requestFocus[tag]?.requestFocus()
        } }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val inset = LocalPageInset.current
    val posterWidth = WideLook.posterWidth
    val episodeWidth = WideLook.wideCardWidth
    CatalogTabScope(Modifier.fillMaxSize().catalogPage()) {
        Column(Modifier.fillMaxSize()) {
            PageHeader(tr("Search"))
            Column(Modifier.fillMaxWidth().padding(start = inset, end = inset, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    fieldValue, { value ->
                        val text = value.text.take(SEARCH_QUERY_LIMIT)
                        val changed = text != fieldValue.text
                        fieldValue = value.copy(text = text, selection = TextRange(value.selection.start.coerceAtMost(text.length), value.selection.end.coerceAtMost(text.length)))
                        if (changed) c.searchQuery(text)
                    },
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().focusRequester(field).probe("search-field").semantics { contentDescription = tr("Search your libraries") }
                        .onFocusChanged { if (it.isFocused) fieldValue = fieldValue.copy(selection = TextRange(0, fieldValue.text.length)) }
                        .onPreviewKeyEvent { e ->
                            if (e.type == KeyEventType.KeyDown && !e.isAltPressed && !e.isCtrlPressed && !e.isMetaPressed && e.key == Key.DirectionDown && (firstTag != null || recents)) {
                                enterResults(); true
                            } else false
                        },
                    singleLine = true,
                    placeholder = { Text(tr("Films, shows, people, music")) },
                    leadingIcon = { Icon(app.pictureshow.tvIcon("search"), null, Modifier.padding(start = 6.dp).size(22.dp)) },
                    trailingIcon = { if (search.query.isNotEmpty()) DesktopTooltip(tr("Clear")) { IconButton(onClick = { c.searchQuery(""); field.requestFocus() }, modifier = Modifier.controlFocus().probe("search-clear")) { Icon(app.pictureshow.touchActionIcon("close"), tr("Clear"), Modifier.size(20.dp)) } } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { c.rememberSearch(); enterResults() })
                )
                // One kind at a time, once the answers hold more than one.
                if (types.isNotEmpty()) FlowRow(Modifier.offset(x = (-12).dp).probe("search-type"), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val chosen = type.takeIf { it in types } ?: SearchType.All
                    types.forEach { PageTab(it.label, it == chosen, "search-type:$it") { type = it } }
                }
                LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp).graphicsLayer { alpha = if (search.loading) 1f else 0f }.then(if (search.loading) Modifier.semantics { contentDescription = tr("Searching…") } else Modifier.clearAndSetSemantics {}), trackColor = Color.Transparent)
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(state = list, modifier = Modifier.fillMaxSize().probe("search-results"), contentPadding = PaddingValues(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
                    if (normalizeSearch(search.query).length < 2) {
                        if (!idle) item { SearchMessage(tr("Enter at least 2 characters."), "") }
                        if (search.recent.isNotEmpty()) {
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    ShelfHeading(tr("Recent searches"), Modifier.padding(bottom = 4.dp))
                                    search.recent.forEachIndexed { i, term ->
                                        val shape = RoundedCornerShape(10.dp)
                                        Row(Modifier.padding(horizontal = inset - 12.dp).widthIn(max = 560.dp).fillMaxWidth().heightIn(min = 44.dp).controlFocus(shape, insetRing = true).probe("search-recent:$i").clip(shape)
                                            .clickable(role = Role.Button) { c.searchQuery(term, immediate = true); field.requestFocus() }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            Icon(app.pictureshow.tvIcon("history"), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(term, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                    Box(Modifier.padding(horizontal = inset)) { InlineTextAction(tr("Clear recent searches"), "search-clear-recent", { c.rememberSearch(clear = true); field.requestFocus() }) }
                                }
                            }
                        }
                    }
                    search.storageError?.let { item { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = inset).semantics { liveRegion = LiveRegionMode.Polite }) } }
                    if (search.completed && (search.someFailed || search.libraryError)) item {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SearchMessage(if (search.allFailed) tr("Could not search the server. Check your connection and try again.") else tr("Some results could not be loaded."), if (search.allFailed) "" else if (search.libraryError) tr("Some library names couldn't load. Try again to tell copies apart.") else "")
                            FilledTonalButton(onClick = { c.searchQuery(search.query, immediate = true); field.requestFocus() }, modifier = Modifier.padding(horizontal = inset).controlFocus().probe("search-retry")) { Text(tr("Retry")) }
                        }
                    }
                    if (search.completed && !search.someFailed && search.rows.isEmpty()) item { EmptyPage(app.pictureshow.tvIcon("search"), tr("No results for “{term}”", "term" to normalizeSearch(search.query)), tr("Check the spelling, or try an actor's name."), Modifier.fillMaxWidth().padding(vertical = 72.dp).semantics { liveRegion = LiveRegionMode.Polite }) }
                    search.showingFor?.let { meant ->
                        item { Text(tr("No results for “{typed}”. Showing “{meant}”.", "typed" to normalizeSearch(search.query), "meant" to meant), modifier = Modifier.padding(horizontal = inset).semantics { liveRegion = LiveRegionMode.Polite }) }
                    }
                    items(results, key = { it.key }) { row ->
                        Column(verticalArrangement = Arrangement.spacedBy(HEADING_GAP)) {
                            ShelfHeading(row.title)
                            CatalogLane("search:${row.key}", row.items.firstOrNull()?.id) {
                                DesktopLane {
                                    items(row.items, key = { it.id }) { item ->
                                        val tag = "search:${row.key}:${item.id}"
                                        val library = search.libraries[item.id]
                                        val round = item.type == "Person" || item.type == "MusicArtist"
                                        DesktopCard(item, account, row.wide, { if (idle) c.open(item) else c.openSearchResult(item) },
                                            Modifier.width(if (round) WideLook.personWidth else if (row.wide) episodeWidth else posterWidth).catalogLaneItem(item.id)
                                                .focusProperties { if (row == results.first()) up = field }.probe(tag), tag = tag,
                                            announcement = listOfNotNull(catalogAnnouncement(item), library).joinToString(". "), round = round,
                                            title = item.name, subtitle = searchCardLine(item, library), artwork = collageArtwork(item, account, row.wide, c))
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

private var suggestedLast: Pair<String, List<HomeRow>>? = null

/** Before a letter is typed: what comes next, then titles this viewer may like. They stay as they are while the app is open. */
@Composable
private fun searchSuggestions(account: Account, state: DesktopState, c: DesktopController): List<HomeRow> {
    val rows by produceState(suggestedLast?.takeIf { it.first == account.key }?.second.orEmpty(), account.key) {
        if (value.isNotEmpty()) return@produceState
        val home = state.catalog.preferences ?: HomePreferences()
        value = coroutineScope {
            val suggested = async { c.client.suggestions(account).success()?.items.orEmpty() }
            val popular = async { c.client.items(account, BrowseQuery(parentId = "", includeItemTypes = "Movie,Series", recursive = true, sortBy = "CommunityRating,DateCreated", descending = true, limit = 16, filters = LibraryFilters(unwatched = true))).success()?.items.orEmpty() }
            // A show taken out of Continue watching isn't offered here either, nor one hidden from Next up.
            val next = c.client.nextUp(account).success()?.items.orEmpty().filterNot { it.isMissing || it.seriesId in home.putAway || it.seriesId in home.hiddenSeries }.distinctBy { it.id }.take(12)
            listOf(HomeRow("nextup", tr("Next up"), next, wide = true), HomeRow("picks", tr("Suggested for you"), searchSuggestionItems(suggested.await(), popular.await(), emptyList(), 16))).filter { it.items.isNotEmpty() }
        }
        if (value.isNotEmpty()) suggestedLast = account.key to value
    }
    return rows
}

/** Which show, or which year; and which library, where the same name is in more than one. */
private fun searchCardLine(item: MediaItem, library: String?): String = listOfNotNull(
    if (item.type == "Episode") item.seriesName else item.productionYear?.toString(), if (item.type == "Episode") episodeCode(item) else null, library
).filter(String::isNotBlank).joinToString(" · ")

@Composable private fun SearchMessage(title: String, body: String) {
    Column(Modifier.padding(horizontal = LocalPageInset.current).widthIn(max = 560.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (body.isNotEmpty()) Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Person results open their credit list; ordinary titles keep the existing detail route. */
