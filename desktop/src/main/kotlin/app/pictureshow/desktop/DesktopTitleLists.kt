/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import app.pictureshow.core.*
import app.pictureshow.core.music.musicPlaylistItemsRequest
import app.pictureshow.touchActionIcon
import app.pictureshow.tvIcon
import app.pictureshow.ui.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/** A playlist or collection of videos has a page of its own; music keeps the music pages. */
// Not shown: server item types.
internal fun isTitleList(item: MediaItem?): Boolean = item != null && item.type in setOf("Playlist", "BoxSet") && !item.isDesktopMusic()

/** One kind of a collection's titles as a grid of its own (BROWSE-12). It is read from the collection and keeps its own look. */
private const val TITLE_KIND = "TitleKind"
internal fun titleKind(parent: MediaItem, key: String): MediaItem? =
    titleKindTypes(key)?.let { (title, _) -> parent.copy(name = "${parent.name} · $title", type = TITLE_KIND, collectionType = key) }
internal val MediaItem.kindTypes: List<String>? get() = if (type == TITLE_KIND) collectionType?.let(::titleKindTypes)?.second else null
/** What a library's look and filters are kept under. */
internal val MediaItem.libraryKey: String get() = if (type == TITLE_KIND) "$id:$collectionType" else id

private fun orderKey(list: MediaItem) = "${list.id}:order"
private const val LIST_PAGE = 200
private const val LIST_MOST = 2_000
private const val KIND_ROW_MOST = 20
/** Months of watching; only so that a broken answer can't be read for ever. */
private const val LIST_LONGEST = 10_000
/** Before each new try at a part of a list the server couldn't give while it plays. */
private val LIST_PAUSES = listOf(3_000L, 10_000L, 30_000L, 60_000L)

/** A playlist's own orders; the first is how its owner made it. */
internal val PLAYLIST_SORTS: List<Pair<String, String>>
    get() = listOf(
        // For translators: the order of a list: as whoever made the playlist put it.
        "" to tr("Playlist order"),
        // For translators: the order of a list: by the names of the films and shows.
        "SortName" to tr("Title"),
        "PremiereDate" to tr("Release date"),
        // For translators: the order of a list: by how long each title runs.
        "Runtime" to tr("Length"),
        "DateCreated" to tr("Date added")
    )

/** BROWSE-06, BROWSE-12: the page of a playlist or a collection. */
internal fun DesktopController.openTitleList(list: MediaItem) {
    val before = mutable.value
    val same = before.route == DesktopRoute.Library && before.library?.libraryKey == list.libraryKey
    val kept = if (list.type == "Playlist") before.catalog.preferences?.libraries?.get(orderKey(list)) else null
    readTitleList(list, kept?.sortBy?.takeIf { s -> PLAYLIST_SORTS.any { it.first == s } }.orEmpty(), kept?.descending == true, remember = !same)
}

internal fun DesktopController.sortTitleList(sortBy: String, descending: Boolean) {
    val s = mutable.value
    val list = s.library ?: return
    if (sortBy == s.sortBy && descending == s.descending) return
    // Its own order isn't a choice to keep: it follows the playlist when its owner moves things.
    changeHome { p -> (p.libraries - orderKey(list)).let { kept -> p.copy(libraries = if (sortBy.isBlank()) kept else kept + (orderKey(list) to LibraryDisplay(sortBy, descending))) } }
    readTitleList(list, sortBy, descending, remember = false)
}

private fun DesktopController.readTitleList(list: MediaItem, sortBy: String, descending: Boolean, remember: Boolean) = page(DesktopRoute.Library, remember) { g ->
    val a = mutable.value.account ?: return@page
    catalogSession.railJob?.cancel()
    publish(g) { it.copy(library = list, sortBy = sortBy, descending = descending, items = emptyList(), total = 0,
        catalog = it.catalog.copy(filters = LibraryFilters(), railIds = null, railNames = emptyList(), jumpTarget = null, queueMessage = null, listAt = null, listMine = false)) }
    if (list.type == "Playlist") scope.launch { if (client.playlistCanEdit(a, list.id)) publish(g) { it.copy(catalog = it.catalog.copy(listMine = true)) } }
    scope.launch { (client.item(a, list.id) as? ClientResult.Success)?.let { r -> publish(g) { it.copy(library = r.value) } } }
    loadTitleList(g, a, list, sortBy, descending)
}

/** All of its titles. A page that already shows some keeps them until every answer is in. */
internal suspend fun DesktopController.loadTitleList(g: Long, a: Account, list: MediaItem, sortBy: String, descending: Boolean) {
    val fresh = mutable.value.items.isEmpty()
    var read = 0
    val titles = mutableListOf<MediaItem>()
    while (true) {
        val p = attempt(g, a) { client.items(a, BrowseQuery(list.id, sortBy = sortBy, descending = descending, startIndex = read, limit = LIST_PAGE)) } ?: return
        read += p.items.size
        titles += p.items
        val more = p.items.isNotEmpty() && read < p.totalRecordCount && read < LIST_MOST
        // The grid's paging has nothing left to ask for.
        setNextPage(p.totalRecordCount)
        if (fresh || !more) { val shown = titles.toList(); publish(g) { it.copy(items = shown, total = p.totalRecordCount) } }
        if (!more) return
    }
}

/** A title's new place in the viewer's own playlist, shown at once; what the server didn't take is read again. */
internal fun DesktopController.moveInPlaylist(from: Int, to: Int) = changePlaylist(from, { titles, title -> titles.add(to, title) }) { a, list, entry -> client.movePlaylistEntry(a, list, entry, to) }

/** Out of the playlist; the title itself stays in its library. */
internal fun DesktopController.removeFromPlaylist(at: Int) = changePlaylist(at, { _, _ -> }) { a, list, entry -> client.removeFromPlaylist(a, list, listOf(entry)) }

private fun DesktopController.changePlaylist(at: Int, put: (MutableList<MediaItem>, MediaItem) -> Unit, write: suspend (Account, String, String) -> app.pictureshow.core.music.PlaylistWrite) {
    val s = mutable.value
    val a = s.account ?: return
    val list = s.library?.takeIf { it.type == "Playlist" && s.catalog.listMine && s.sortBy.isBlank() && !s.busy } ?: return
    val title = s.items.getOrNull(at) ?: return
    val failuresBefore = playlistFailures.get()
    updateState { now -> if (now.items.getOrNull(at)?.id != title.id) now else now.items.toMutableList().let { titles -> put(titles, titles.removeAt(at)); now.copy(items = titles, total = (now.total + titles.size - now.items.size).coerceAtLeast(0)) } }
    val g = generation.get()
    // In line at once: two quick changes reach the server in the order they were made.
    scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
        val done = playlistChanges.withLock {
            // Its place was counted from a change the server didn't take, so it would hit another title.
            if (playlistFailures.get() != failuresBefore) return@launch
            // A title can stand in a playlist twice, so a change names its entry; the server gives those only here.
            val entry = (client.music(a, musicPlaylistItemsRequest(list.id, at, 1)) as? ClientResult.Success)?.value?.items?.firstOrNull()?.takeIf { it.id == title.id }?.playlistItemId
            (entry != null && write(a, list.id, entry).outcome == "ok").also { if (!it) playlistFailures.incrementAndGet() }
        }
        if (done || generation.get() != g) return@launch
        readTitleList(list, "", false, remember = false)
        val again = generation.get()
        pageJobNow()?.join()
        publish(again) { it.copy(error = tr("Couldn’t change the playlist. Try again."), errorKind = ErrorKind.SERVER) }
    }
}

/** One change after the other: the next one counts its places from the last one's. */
private val playlistChanges = kotlinx.coroutines.sync.Mutex()
private val playlistFailures = java.util.concurrent.atomic.AtomicInteger()

/** The list from [from] on, as the page shows it, or all of it shuffled. */
internal fun DesktopController.playTitleList(from: Int = 0, shuffle: Boolean = false) {
    val s = mutable.value
    val list = s.library ?: return
    val a = s.account ?: return
    if (s.catalog.queueBusy || s.items.isEmpty()) return
    updateState { it.copy(catalog = it.catalog.copy(queueBusy = true, queueMessage = null)) }
    val reading = pageJobNow()
    val g = generation.get()
    scope.launch {
        try {
            // Pressed before the whole list was read: it plays as the page shows it, so wait for the rest.
            reading?.join()
            if (generation.get() != g) return@launch
            // The page stopped part way: the rest is asked for again, or the list would end where the reading did.
            fun stopped() = mutable.value.let { it.error != null && it.items.size < minOf(it.total, LIST_MOST) }
            if (stopped()) {
                clearError()
                loadTitleList(g, a, list, s.sortBy, s.descending)
                if (generation.get() != g) return@launch
            }
            val all = mutable.value.items
            val kinds = collectionPlayScope(list.type, list.collectionType)
            var reader: ListReader? = null
            // Null when the server couldn't say what plays.
            val queue: List<MediaItem>? = when {
                stopped() -> null
                !shuffle -> {
                    val reading = listReader(a, all.drop(from)).also { reader = it }
                    val first = listQueue(reading.read(QUEUE_LIMIT))
                    // Another title than the one chosen never starts in place of one the server couldn't give.
                    if (reading.failed) null else first
                }
                kinds == null -> listQueue(all.shuffled())
                // A collection's shows are many episodes the page hasn't read, so the server picks among all of them.
                // Not shown: server sort order.
                else -> (client.items(a, BrowseQuery(list.id, kinds.includeItemTypes, kinds.recursive, sortBy = "Random", limit = LIST_PAGE)) as? ClientResult.Success)?.value?.let { listQueue(it.items) }
            }
            if (generation.get() != g) return@launch
            if (queue.isNullOrEmpty()) {
                clearError()
                updateState { it.copy(catalog = it.catalog.copy(queueMessage = if (queue == null) tr("Couldn't reach the server to play this. Try again.") else listNothing())) }
                return@launch
            }
            updateState { it.copy(catalog = it.catalog.copy(queueBusy = false, listAt = if (shuffle || list.type != "Playlist") null else from)) }
            play(queue.first(), fromStart = shuffle, queue = queue, returnToOpener = true, queueName = list.name)
            reader?.takeIf { !it.finished }?.let { catalogSession.queueRest = this@playTitleList.scope.launch { goOn(it, queue) } }
        } finally { updateState { it.copy(catalog = it.catalog.copy(queueBusy = false)) } }
    }
}

internal fun listNothing(): String = tr("Couldn't find anything here to play.")

/** Reads the rest of a list being played. A server away for a moment is asked again, from where the reading stopped. */
private suspend fun DesktopController.goOn(reader: ListReader, first: List<MediaItem>) {
    var had = first
    var tries = 0
    while (true) {
        val all = listQueue(reader.read(LIST_LONGEST), limit = LIST_LONGEST)
        if (all.size > had.size) {
            // Only ever longer: anything else would move the place under the viewer.
            if (all.subList(0, had.size).map { it.id } != had.map { it.id }) return
            had = all; tries = 0
            listGrew(all)
        }
        if (!reader.stalled) return
        kotlinx.coroutines.delay(LIST_PAUSES.getOrNull(tries++) ?: break)
    }
    catalogSession.queueCut = true
    listCut()
}

/** The parts of a show, season or collection inside this list, in the order they play. */
private fun DesktopController.listReader(a: Account, titles: List<MediaItem>) = ListReader(titles) { title, offset ->
    // Not shown: server item types.
    val shows = title.type in setOf("Series", "Season")
    // Not shown: server item types.
    (client.items(a, BrowseQuery(title.id, if (shows) "Episode" else "Movie,Episode,Video", recursive = true,
        sortBy = if (shows) "ParentIndexNumber,IndexNumber,SortName" else "", startIndex = offset, limit = LIST_PAGE)) as? ClientResult.Success)?.value
}

/** Where a list's page stands after a viewing: on the title the viewer had got to, looking on from the one it was started at. */
internal fun listReturn(items: List<MediaItem>, startedAt: Int?, lastPlayed: String?): Int? =
    startedAt?.let { from -> if (lastPlayed == null) from else listPlace(items.map(MediaItem::id), from, lastPlayed) }?.takeIf { it in items.indices }

internal fun listRowTitle(item: MediaItem): String =
    if (item.type == "Episode") item.seriesName?.takeIf(String::isNotBlank) ?: episodeTitle(item) else item.name

internal fun listRowDetail(item: MediaItem): String =
    if (item.type == "Episode") listOfNotNull(episodeCode(item), episodeTitle(item).takeIf { !item.seriesName.isNullOrBlank() }).filter(String::isNotBlank).joinToString(" · ")
    else yearAndVersions(item)

/** "2015 · 2 versions", or what of it is known. */
internal fun yearAndVersions(item: MediaItem): String = listOfNotNull(item.productionYear?.toString(), versionsLabel(item)).joinToString(" · ")

/** "21 movies · 33h 44m"; a list still being read says its count and leaves the length until it knows it. */
internal fun listFacts(state: DesktopState): String? {
    if (state.items.isEmpty()) return null
    val length = if (state.busy || state.items.size < state.total) "" else listLengthLabel(state.items.sumOf { it.runTimeTicks ?: 0L })
    return listOf(listCountLabel(state.items, state.total), length).filter(String::isNotBlank).joinToString(" · ")
}

@Composable
internal fun TitleListPage(state: DesktopState, c: DesktopController) {
    val list = state.library ?: return
    val account = state.account ?: return
    if (list.type == "Playlist") PlaylistPage(state, list, account, c) else CollectionPage(state, list, account, c)
}

@Composable
private fun ListActions(state: DesktopState, list: MediaItem, account: Account, c: DesktopController, sorts: Boolean) {
    val scope = rememberCoroutineScope()
    var marking by remember(list.id) { mutableStateOf(false) }
    val ready = !state.catalog.queueBusy
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        if (state.items.isNotEmpty()) {
            Button({ c.playTitleList() }, Modifier.controlFocus().heightIn(min = 44.dp).widthIn(min = 132.dp).probe("queue-play"), enabled = ready, contentPadding = PaddingValues(start = 18.dp, end = 24.dp)) {
                Icon(touchActionIcon("play"), null, Modifier.size(20.dp)); Text(tr("Play"), Modifier.padding(start = 6.dp), style = MaterialTheme.typography.titleSmall)
            }
            ToolButton(tr("Shuffle"), tvIcon("shuffle"), "queue-shuffle", enabled = ready) { c.playTitleList(shuffle = true) }
            if (sorts) ListSort(state, c)
        }
        val on = list.userData.isFavorite
        ToolIcon(if (on) tr("Remove from favorites") else tr("Add to favorites"), touchActionIcon(if (on) "heart" else "heart-outline"), "favorite", enabled = !marking) {
            marking = true
            scope.launch {
                try { (c.client.favorite(account, list.id, !on) as? ClientResult.Success)?.let { c.cardChanged(list.copy(userData = it.value)) } } finally { marking = false }
            }
        }
    }
    state.catalog.queueMessage?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }.probe("queue-message")) }
}

@Composable
private fun ListSort(state: DesktopState, c: DesktopController) {
    var open by remember { mutableStateOf(false) }
    val opener = remember { FocusRequester() }
    Box {
        // For translators: a button: choose the order of the titles in this list.
        ToolButton(PLAYLIST_SORTS.firstOrNull { it.first == state.sortBy }?.second ?: tr("Sort"), touchActionIcon("sort"), "sort", Modifier.focusRequester(opener), opens = true) { open = true }
        DesktopSheet(open, tr("Sort by"), opener, { open = false }, width = 280.dp, tag = "sort-sheet") {
            PLAYLIST_SORTS.forEach { (key, label) ->
                val current = key == state.sortBy
                val turns = current && sortHasDirection(key) && key.isNotBlank()
                // The order in force, picked again, turns around; a new one starts the way it is meant.
                SheetChoice(label, current, "sort:$key", trailing = if (turns) (if (state.descending) tr("Descending") else tr("Ascending")) else null) { open = false; c.sortTitleList(key, if (current) turns && !state.descending else key.isNotBlank() && defaultSortDescending(key)) }
            }
        }
    }
}

@Composable
private fun PlaylistPage(state: DesktopState, list: MediaItem, account: Account, c: DesktopController) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val inset = LocalPageInset.current
    val beside = maxWidth >= 980.dp
    val rows = rememberLazyListState()
    val lead = if (beside) 0 else 1
    // Its own order is the viewer's to change; a sorted view of it isn't.
    val mine = state.catalog.listMine && state.sortBy.isBlank() && !state.busy
    val order = rememberDragOrder(rows, remember(state.items) { state.items.mapIndexed { i, it -> "$i:${it.id}" } }) { from, to -> c.moveInPlaylist(from, to) }
    LaunchedEffect(state.catalog.listAt, state.items.size, state.busy) {
        val at = state.catalog.listAt ?: return@LaunchedEffect
        if (state.busy || at !in state.items.indices) return@LaunchedEffect
        rows.scrollToItem((at + lead - 2).coerceAtLeast(0)); withFrameNanos { }
        DesktopUiProbe.requestFocus["list:$at"]?.requestFocus()
    }
    @Composable fun head(modifier: Modifier, art: Dp) = Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val picture = collageArtwork(list, account, false, c)
        val square = Modifier.size(art).clip(RoundedCornerShape(12.dp))
        @Composable fun words() = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(list.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            listFacts(state)?.let { Text(it, Modifier.probe("list-facts"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (beside) { if (picture != null) picture(square) else CatalogArtwork(list, account, false, square); words() }
        else Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) { if (picture != null) picture(square) else CatalogArtwork(list, account, false, square); words() }
        ListActions(state, list, account, c, sorts = true)
        list.overview?.let(::summaryWithoutLinks)?.takeIf(String::isNotBlank)?.let { TitleStory(it, list.id) }
    }
    CatalogTabScope(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize()) {
            if (beside) Box(Modifier.width(300.dp + inset).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = inset, top = HEADER_HEIGHT + 8.dp, bottom = 32.dp)) { head(Modifier.fillMaxWidth(), 260.dp) }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                LazyColumn(Modifier.fillMaxSize().fadeUnderHeader(rows).probe("title-list"), state = rows, contentPadding = PaddingValues(start = if (beside) 28.dp else inset - 8.dp, end = 24.dp, top = HEADER_HEIGHT + 4.dp, bottom = 32.dp)) {
                    if (!beside) item(key = "head") { head(Modifier.fillMaxWidth().padding(start = 8.dp, bottom = 16.dp), 132.dp) }
                    itemsIndexed(state.items, key = { index, it -> "$index:${it.id}" }) { index, title ->
                        CompositionLocalProvider(LocalCardExtra provides if (mine) CardMenuExtra(tr("Remove from playlist")) { c.removeFromPlaylist(index) } else null) {
                            Box(Modifier.dragRow(order, index, mine).then(if (order.held == index) Modifier.background(SheetColor, RoundedCornerShape(12.dp)) else Modifier)) { ListRow(index, title, account, c, mine) }
                        }
                    }
                    if (state.items.isEmpty() && !state.busy && state.error == null) item(key = "empty") { EmptyPage(tvIcon("playlist"), tr("This playlist is empty."), tr("Open a movie or a show and choose Add to playlist."), Modifier.fillMaxWidth().fillParentMaxHeight(if (beside) .8f else .5f).probe("library-empty")) }
                }
                VerticalScrollbar(rememberScrollbarAdapter(rows), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(top = HEADER_HEIGHT, bottom = 4.dp))
            }
        }
    }
}

/** One title: a click plays the list from it, the button at its end opens its page, the right button its short menu. */
@Composable
private fun ListRow(index: Int, item: MediaItem, account: Account, c: DesktopController, mine: Boolean = false) {
    val shape = RoundedCornerShape(10.dp)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val opener = remember { FocusRequester() }
    val name = listRowTitle(item)
    Row(Modifier.fillMaxWidth().hoverable(interaction).clip(shape).background(if (hovered) veil(.06f) else androidx.compose.ui.graphics.Color.Transparent), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).controlFocus(shape, insetRing = true).cardMenu(item, false, opener).probe("list:$index").clip(shape)
            .clickable(role = Role.Button, onClickLabel = if (item.playsInList) tr("Play from here") else tr("Open")) { if (item.playsInList) c.playTitleList(index) else c.open(item) }
            .semantics(mergeDescendants = true) { contentDescription = commas(listOf((index + 1).toString(), catalogAnnouncement(item))) }.padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.widthIn(min = 32.dp).clearAndSetSemantics {}, contentAlignment = Alignment.CenterEnd) {
                if (hovered && item.playsInList) Icon(touchActionIcon("play"), null, Modifier.size(20.dp))
                else Text("${index + 1}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, maxLines = 1)
            }
            Box(Modifier.width(112.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(6.dp))) {
                CatalogArtwork(item, account, true, Modifier.matchParentSize())
                DesktopResumeBar(item, Modifier.align(Alignment.BottomCenter).padding(5.dp))
            }
            Column(Modifier.weight(1f).clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                listRowDetail(item).takeIf(String::isNotBlank)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            DesktopWatchedMark(item)
            Text(resumeProgress(item)?.remaining ?: runtimeLabel(item.runTimeTicks), Modifier.widthIn(min = 64.dp).clearAndSetSemantics {}, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, maxLines = 1)
        }
        if (mine) DragGrip(hovered)
        val openLabel = tr("Open {title}", "title" to name)
        DesktopTooltip(openLabel) {
            IconButton({ c.open(item) }, Modifier.controlFocus(androidx.compose.foundation.shape.CircleShape).size(40.dp).probe("list-open:$index")) { Icon(tvIcon("info"), openLabel, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun CollectionPage(state: DesktopState, list: MediaItem, account: Account, c: DesktopController) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val page = maxWidth
    val inset = LocalPageInset.current
    val rows = remember(state.items) { collectionRows(state.items) }
    val pictured = if (shownBackdrop(list) != null) list else state.items.firstOrNull { heroBackdrop(it) != null }?.takeIf { shownBackdrop(it) != null }
    val words = if (pictured != null) minOf(maxHeight * .58f, maxWidth * .44f) else 0.dp
    val scroll = rememberLazyListState()
    if (pictured != null) DetailPicture(account, pictured, scroll, Modifier.fillMaxWidth().height(minOf(maxHeight * .82f, maxWidth * .6f)))
    CatalogTabScope(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().fadeUnderHeader(scroll).probe("collection"), state = scroll, contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
            item(key = "head") {
                Box(Modifier.fillMaxWidth().heightIn(min = words).padding(start = inset, end = inset, top = HEADER_HEIGHT + 8.dp), contentAlignment = Alignment.BottomStart) {
                    Column(Modifier.widthIn(max = 736.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(list.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.displaySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        if (state.items.isNotEmpty()) Text(listCountLabel(state.items, state.total), Modifier.probe("list-facts"), style = MaterialTheme.typography.bodyLarge, color = veil(.88f))
                        list.overview?.let(::summaryWithoutLinks)?.takeIf(String::isNotBlank)?.let { TitleStory(it, list.id) }
                        ListActions(state, list, account, c, sorts = false)
                    }
                }
            }
            items(rows, key = { "row:${it.key}" }) { row ->
                val more = row.items.size > KIND_ROW_MOST && row.key != "more"
                // Not shown: server item types.
                val wide = row.items.all { it.type in setOf("Episode", "Video", "MusicVideo", "Trailer") }
                Column(verticalArrangement = Arrangement.spacedBy(HEADING_GAP)) {
                    ShelfHeading(row.title)
                    CatalogLane("kind:${row.key}", row.items.first().id) {
                        DesktopLane {
                            itemsIndexed(row.items.take(KIND_ROW_MOST), key = { i, it -> "$i:${it.id}" }) { _, item ->
                                DesktopCard(item, account, wide, { c.open(item) }, Modifier.width(if (wide) WideLook.wideCardWidth else WideLook.posterWidth).catalogLaneItem(item.id).probe("kind:${row.key}:${item.id}"), announcement = catalogAnnouncement(item), tag = "kind:${row.key}:${item.id}")
                            }
                            if (more) item(key = "all") {
                                // For translators: the last card of a row: opens all {n} titles of this kind.
                                val name = tr("All {n}", "n" to row.items.size)
                                DesktopTile({ titleKind(list, row.key)?.let { c.browse(it) } }, row.allSpoken, "kind:${row.key}:all", RoundedCornerShape(8.dp), if (wide) 16f / 9f else 2f / 3f,
                                    Modifier.width(if (wide) WideLook.wideCardWidth else WideLook.posterWidth).catalogLaneItem("all").probe("kind:${row.key}:all"), art = {
                                        Box(Modifier.matchParentSize().background(veil(.07f)), contentAlignment = Alignment.Center) { Text(name, style = MaterialTheme.typography.titleMedium) }
                                    }) {}
                            }
                        }
                    }
                }
            }
            if (state.items.isEmpty() && !state.busy && state.error == null) item(key = "empty") { EmptyPage(tvIcon("movies"), tr("This collection is empty."), tr("Open a movie or a show and choose Add to collection."), Modifier.fillMaxWidth().fillParentMaxHeight(.5f).probe("library-empty")) }
        }
    }
    VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(top = HEADER_HEIGHT, bottom = 4.dp, end = 2.dp))
}

/** The last card of a row as it is read out: "All 34 movies". */
private val TitleKindRow.allSpoken: String
    get() {
        val n = items.size
        return when (key) {
            "movies" -> trn(n, "All {n} movies", "All {n} movies")
            "shows" -> trn(n, "All {n} shows", "All {n} shows")
            "seasons" -> trn(n, "All {n} seasons", "All {n} seasons")
            "episodes" -> trn(n, "All {n} episodes", "All {n} episodes")
            "videos" -> trn(n, "All {n} videos", "All {n} videos")
            "collections" -> trn(n, "All {n} collections", "All {n} collections")
            "playlists" -> trn(n, "All {n} playlists", "All {n} playlists")
            "albums" -> trn(n, "All {n} albums", "All {n} albums")
            "songs" -> trn(n, "All {n} songs", "All {n} songs")
            else -> tr("All {n}", "n" to n)
        }
    }
