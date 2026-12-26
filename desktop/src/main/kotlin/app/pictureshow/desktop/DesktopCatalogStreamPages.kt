/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.pictureshow.desktop

import app.pictureshow.ui.look.Switch
import app.pictureshow.ui.look.OutlinedTextField
import app.pictureshow.ui.look.FilterChip
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import app.pictureshow.core.*
import app.pictureshow.ui.*
import kotlinx.coroutines.delay

// ---------------------------------------------------------------- Home additions (HOME-01, 09, 10, 13)

/** The time, while nothing else on the screen says it. */
@Composable
internal fun HomeClock(modifier: Modifier = Modifier) {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(5_000); now = System.currentTimeMillis() } }
    Text(Words.given(java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, Words.locale).format(java.util.Date(now))), modifier, style = MaterialTheme.typography.titleLarge)
}

/** Home keeps what it had when the server stops answering, and says so with the ways on. */
@Composable
internal fun HomeNotice(notice: String, state: DesktopState, c: DesktopController) {
    val offline by c.offline.state.collectAsState()
    FlowRow(Modifier.padding(horizontal = LocalPageInset.current), horizontalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(notice, Modifier.semantics { liveRegion = LiveRegionMode.Polite }.probe("home-notice"), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (offline.hasReady) TextButton(onClick = c::downloads, modifier = Modifier.controlFocus()) { Text(tr("Watch downloads")) }
        TextButton(onClick = { state.account?.let { c.retryHome(it.key) } },
            modifier = Modifier.controlFocus().probe("home-notice-retry")) { Text(if (state.busy) tr("Retrying…") else tr("Retry")) }
    }
    val server = state.account?.server?.takeIf { DesktopWhoAnswers.gate.another(it.url, it.id) } ?: return
    FlowRow(Modifier.padding(horizontal = LocalPageInset.current), horizontalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(serverSetUpAgainText, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { c.addServerAt(server) }, modifier = Modifier.controlFocus().probe("home-add-server")) { Text(tr("Add this server")) }
    }
}

/** A shelf's name, level with the page's words. */
@Composable
internal fun ShelfHeading(title: String, modifier: Modifier = Modifier) = Text(
    title, modifier.padding(horizontal = LocalPageInset.current).semantics { heading() },
    style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis
)

/** HOME-10: a Latest row's heading opens its library; every other heading is plain text. */
@Composable
internal fun HomeRowHeading(row: HomeRow, state: DesktopState, c: DesktopController) {
    val library = homeRowDestination(row.key)?.takeIf { it.startsWith("library:") }?.removePrefix("library:")
        ?.let { id -> state.sidebarLibraries().firstOrNull { it.id == id } }
    if (library == null) ShelfHeading(row.title)
    else Row(Modifier.padding(start = LocalPageInset.current - 8.dp).controlFocus(RoundedCornerShape(8.dp)).probe("row-link:${row.key}").clip(RoundedCornerShape(8.dp))
        .clickable(role = Role.Button) { c.browseRoot(library) }.padding(horizontal = 8.dp, vertical = 2.dp).semantics { heading() }, verticalAlignment = Alignment.CenterVertically) {
        Text(row.title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(app.pictureshow.touchActionIcon("chevron-right"), null, Modifier.padding(start = 2.dp).size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** HOME-12/13: the merged row's "Next · S1 E2" and a duplicate title's library name. */
internal fun homeSubtitle(row: HomeRow, item: MediaItem): String? =
    if (row.library) null else homeCardSubtitle(item, homeCardCaption(row.key, item, row.captions[item.id]), row.libraryNames[item.id])

// ---------------------------------------------------------------- Home editor (HOME-01..05, 12)

@Composable
internal fun HomeEditorPage(state: DesktopState, c: DesktopController) {
    val prefs = state.catalog.preferences ?: run { Column { PageHeader(tr("Edit Home")); Text(tr("Loading your Home layout…"), Modifier.padding(horizontal = LocalPageInset.current)) }; return }
    val keys = homeEditorKeys(state)
    var confirmReset by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<HomePinKind?>(null) }
    val list = rememberLazyListState()
    val order = rememberDragOrder(list, keys.map { "row:$it" }) { from, to -> c.changeHome { p -> p.copy(order = moveHomeRow(p.order, keys, keys[from], to - from)) } }
    val inset = LocalPageInset.current
    Column(Modifier.fillMaxSize()) {
    PageHeader(tr("Edit Home"))
    Box(Modifier.weight(1f)) {
    LazyColumn(Modifier.widthIn(max = 820.dp).fillMaxSize().catalogPage().probe("home-editor"), state = list, contentPadding = PaddingValues(start = inset, end = 24.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            val status = state.catalog.preferenceStatus
            if (state.catalog.saving) Text(tr("Saving…"), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.probe("editor-saving"))
            else if (status != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite }.probe("editor-status"))
                if (state.catalog.retrySave) InlineTextAction(tr("Try again"), "editor-retry", { c.changeHome { it } })
            }
        }
        item {
            EditorSwitch(tr("Separate Next up row"), "", !prefs.mergeWatching, "editor-first", !state.catalog.saving) { on ->
                c.changeHome { it.copy(mergeWatching = !on) }
            }
        }
        item { EditorHeading(tr("Rows")) }
        itemsIndexed(keys, key = { _, k -> "row:$k" }) { index, key ->
            val shown = isHomeRowVisible(key, prefs)
            val label = homeEditorLabel(key, state)
            Row(Modifier.fillMaxWidth().dragRow(order, index, !state.catalog.saving).background(if (order.held == index) SheetColor else veil(.05f), RoundedCornerShape(12.dp)).heightIn(min = 56.dp).padding(start = 16.dp, end = 10.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                DragGrip()
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(label, style = MaterialTheme.typography.bodyLarge, color = if (shown) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                    homeRowEditHint(shown, false, false)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                val idle = !state.catalog.saving
                prefs.pins.firstOrNull { it.key == key }?.let { pin -> EditorIcon(tr("Remove {name}", "name" to label), "close", "editor-unpin:$key", idle) { c.removePin(pin) } }
                EditorIcon(tr("Move {name} up", "name" to label), "arrow-up", "editor-up:$key", index > 0 && idle) { c.changeHome { p -> p.copy(order = moveHomeRow(p.order, keys, key, -1)) } }
                EditorIcon(tr("Move {name} down", "name" to label), "arrow-down", "editor-down:$key", index < keys.lastIndex && idle) { c.changeHome { p -> p.copy(order = moveHomeRow(p.order, keys, key, 1)) } }
                Switch(shown, { c.changeHome { p -> toggleHomeRowVisibility(p, key) } }, enabled = idle,
                    modifier = Modifier.padding(start = 8.dp).controlFocus().probe("editor-show:$key").semantics { contentDescription = tr("Show {title}", "title" to label) })
            }
        }
        item { EditorHeading(tr("Add a row")) }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(HomePinKind.COLLECTION to tr("Collection"), HomePinKind.PLAYLIST to tr("Playlist"), HomePinKind.GENRE to tr("Genre"), HomePinKind.STUDIO to tr("Studio")).forEach { (kind, label) ->
                    FilterChip(picking == kind, { picking = if (picking == kind) null else kind.also { c.loadPinChoices(it, "") } }, { Text(label) }, Modifier.controlFocus(RoundedCornerShape(8.dp)).probe("pin-kind:${kind.name}"))
                }
                val favorites = HomePin(HomePinKind.FAVORITES)
                QuietButton(onClick = { c.addPin(favorites) }, enabled = prefs.pins.none { it.key == favorites.key } && !state.catalog.saving,
                    modifier = Modifier.controlFocus().probe("pin-favorites")) { Text(if (prefs.pins.any { it.key == favorites.key }) tr("Favorites is on your home") else tr("Add favorites")) }
            }
        }
        picking?.let { kind -> item(key = "picker:${kind.name}") { PinPicker(kind, state, c) } }
        item { EditorHeading(tr("Next up")) }
        item { NextUpSeriesEditor(state, c, prefs) }
        item { EditorHeading(tr("Open the app on")) }
        item {
            val libraries = state.sidebarLibraries()
            val choices = listOf("home" to tr("Home")) + libraries.map { "library:${it.id}" to it.name }
            val selected = prefs.landing.takeIf { landing -> choices.any { it.first == landing } } ?: "home"
            Choice(tr("Open the app on"), choices, selected, "landing", buttonWidth = 360.dp) { pick -> c.changeHome { it.copy(landing = pick) } }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!confirmReset) QuietButton(onClick = { confirmReset = true }, enabled = !state.catalog.saving, modifier = Modifier.controlFocus().probe("editor-reset")) { Text(tr("Restore defaults")) }
                else {
                    Text(tr("Restore the default rows? Pins and removed series come back; library sort choices stay."))
                    Button(onClick = { confirmReset = false; c.changeHome { resetHomeLayout(it, true) } }, modifier = Modifier.controlFocus().probe("editor-reset-confirm")) { Text(tr("Restore")) }
                    TextButton(onClick = { confirmReset = false }, modifier = Modifier.controlFocus().probe("editor-reset-cancel")) { Text(tr("Cancel")) }
                }
            }
        }
    }
    VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
    }
}

@Composable
private fun EditorHeading(text: String) = Text(text, Modifier.padding(top = 14.dp, bottom = 2.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)

@Composable
private fun EditorIcon(label: String, icon: String, tag: String, enabled: Boolean, onClick: () -> Unit) = DesktopTooltip(label) {
    IconButton(onClick, Modifier.controlFocus(androidx.compose.foundation.shape.CircleShape).size(40.dp).probe(tag), enabled = enabled) { Icon(app.pictureshow.touchActionIcon(icon), label, Modifier.size(20.dp)) }
}

@Composable
private fun EditorSwitch(title: String, caption: String, value: Boolean, tag: String, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title)
            if (caption.isNotBlank()) Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(value, onChange, enabled = enabled, modifier = Modifier.controlFocus().probe(tag).semantics { contentDescription = title })
    }
}

/** HOME-02: a searchable list of this viewer's collections, playlists, genres or studios. */
@Composable
private fun PinPicker(kind: HomePinKind, state: DesktopState, c: DesktopController) {
    var term by remember(kind) { mutableStateOf("") }
    val prefs = state.catalog.preferences ?: return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(term, { term = it; c.loadPinChoices(kind, it) }, label = { Text(tr("Search")) }, singleLine = true,
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth().probe("pin-search"))
        state.catalog.peopleError?.let { Text(sentences(listOf(tr("Could not load choices."), it)), color = MaterialTheme.colorScheme.error) }
        if (state.catalog.people.isEmpty() && state.catalog.peopleError == null) Text(tr("Nothing to pin here."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            state.catalog.people.forEach { choice ->
                // Collections and playlists pin by id; genres and studios by name (the server's own filter values).
                val pin = HomePin(kind, if (kind == HomePinKind.COLLECTION || kind == HomePinKind.PLAYLIST) choice.id else choice.name)
                val pinned = prefs.pins.any { it.key == pin.key }
                QuietButton(onClick = { c.addPin(pin) }, enabled = !pinned && !state.catalog.saving, modifier = Modifier.controlFocus().probe("pin-choice:${choice.id}")) {
                    Text(listOfNotNull(choice.name, homePinPickerSupport(pinned, null)).joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** HOME-04: remove or restore a series from Next up. */
@Composable
private fun NextUpSeriesEditor(state: DesktopState, c: DesktopController, prefs: HomePreferences) {
    val series = state.catalog.availableRows.firstOrNull { it.key == "nextup" }?.items.orEmpty()
        .filter { it.seriesId != null }.distinctBy { it.seriesId }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (series.isEmpty() && prefs.hiddenSeries.isEmpty()) Text(tr("Nothing is in Next up."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        series.forEach { episode ->
            val id = episode.seriesId!!
            val shown = id !in prefs.hiddenSeries
            EditorSwitch(episode.seriesName ?: episode.name, nextUpSeriesHint(shown), shown, "nextup-series:$id", !state.catalog.saving) { on ->
                c.changeHome { p -> p.copy(hiddenSeries = if (on) p.hiddenSeries - id else p.hiddenSeries + id) }
            }
        }
        if (offerRestoreAllSeries(prefs.hiddenSeries, series.mapNotNull { it.seriesId }.toSet()))
            QuietButton(onClick = { c.changeHome { it.copy(hiddenSeries = emptySet()) } }, enabled = !state.catalog.saving,
                modifier = Modifier.controlFocus().probe("nextup-restore-all")) { Text(tr("Restore all series")) }
    }
}

// ---------------------------------------------------------------- Library toolbar, filters, rail, list (BROWSE, HOME-06)

/** One slim line over the posters: how many, the order, what is filtered, the shape; Play and Shuffle at its end. */
@Composable
internal fun LibraryToolbar(state: DesktopState, c: DesktopController) {
    val library = state.library ?: return
    val inset = LocalPageInset.current
    FlowRow(Modifier.fillMaxWidth().padding(start = inset, end = inset, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically) {
        Text(libraryCountLabel(library, state.total), Modifier.padding(end = 10.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        var sorting by remember { mutableStateOf(false) }
        val opener = remember { FocusRequester() }
        Box {
            ToolButton(DESKTOP_SORTS.firstOrNull { it.first == state.sortBy }?.second ?: tr("Name"), app.pictureshow.touchActionIcon("sort"), "sort", Modifier.focusRequester(opener), opens = true) { sorting = true }
            DesktopSheet(sorting, tr("Sort by"), opener, { sorting = false }, width = 280.dp, tag = "sort-sheet") {
                DESKTOP_SORTS.forEach { (key, label) -> SheetChoice(label, key == state.sortBy, "sort:$key") { sorting = false; if (key != state.sortBy) c.browse(library, key, defaultSortDescending(key)) } }
            }
        }
        if (sortHasDirection(state.sortBy)) ToolIcon(if (state.descending) tr("Descending. Turn it round") else tr("Ascending. Turn it round"), app.pictureshow.touchActionIcon(if (state.descending) "arrow-down" else "arrow-up"), "sort-direction") { c.browse(library, state.sortBy, !state.descending) }
        if (libraryFiltersOffered(library)) LibraryFilterButton(state, c)
        LibraryViewButton(state.catalog.look, c)
        SurpriseButton(state, c)
        Spacer(Modifier.weight(1f))
        if (collectionPlayScope(library.type, library.collectionType) != null) {
            val ready = !state.catalog.queueBusy && state.total > 0
            // A narrow window takes both to the next line together.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button({ c.playCollection(false) }, Modifier.controlFocus().heightIn(min = 40.dp).probe("queue-play"), enabled = ready, contentPadding = PaddingValues(start = 16.dp, end = 20.dp)) {
                    Icon(app.pictureshow.touchActionIcon("play"), null, Modifier.size(18.dp)); Text(tr("Play"), Modifier.padding(start = 6.dp))
                }
                ToolButton(tr("Shuffle"), app.pictureshow.tvIcon("shuffle"), "queue-shuffle", enabled = ready) { c.playCollection(true) }
            }
        }
    }
}

/** BROWSE-11: the shapes a library can be drawn in. */
private enum class LibraryLook {
    Posters, Wide, List;

    val label: String
        get() = when (this) {
            // For translators: how a library is drawn: as film posters, as wide pictures or as a list of names.
            Posters -> tr("Posters")
            Wide -> tr("Wide pictures")
            // For translators: how a library is drawn: a list of names rather than pictures.
            List -> tr("List")
        }
}

private fun PosterSize.label(): String = when (this) {
    PosterSize.Small -> tr("Small")
    PosterSize.Medium -> tr("Medium")
    PosterSize.Large -> tr("Large")
}

/** The sheet stays open: the library behind it changes at once, so sizes can be compared. */
@Composable
private fun LibraryViewButton(look: LibraryDisplay, c: DesktopController) {
    var open by remember { mutableStateOf(false) }
    val opener = remember { FocusRequester() }
    val now = if (look.list) LibraryLook.List else if (look.wide) LibraryLook.Wide else LibraryLook.Posters
    Box {
        ToolIcon(tr("View: {look}", "look" to now.label), app.pictureshow.touchActionIcon(if (look.list) "list" else "grid"), "view", Modifier.focusRequester(opener)) { open = true }
        DesktopSheet(open, tr("View"), opener, { open = false }, width = 280.dp, tag = "view-sheet") {
            SheetHeading(tr("Show as"))
            LibraryLook.entries.forEach { SheetChoice(it.label, it == now, "view:${it.name.lowercase()}") { c.setLibraryLook(look.copy(list = it == LibraryLook.List, wide = it == LibraryLook.Wide)) } }
            if (!look.list) {
                SheetHeading(tr("Size"))
                PosterSize.entries.forEach { SheetChoice(it.label(), it == look.size, "view:${it.name.lowercase()}", entry = false) { c.setLibraryLook(look.copy(size = it)) } }
            }
        }
    }
}

/** How much wider or narrower than usual the smallest card may be, which decides how many fit across. */
internal val PosterSize.scale: Float get() = when (this) { PosterSize.Small -> .74f; PosterSize.Medium -> 1f; PosterSize.Large -> 1.45f }

/** BROWSE-05: # and A–Z beside a title-sorted library; letters with no title are dimmed and skipped. */
@Composable
internal fun LetterRail(state: DesktopState, c: DesktopController, modifier: Modifier = Modifier) {
    if (state.sortBy != "SortName" || state.catalog.railIds.isNullOrEmpty()) return
    val available = remember(state.catalog.railNames) { state.catalog.railNames.map(::jumpLetter).toSet() }
    if (!letterRailShown(state.sortBy, available.toList(), state.total.takeIf { it > 0 })) return
    // Pilot 172 D5: 27 entries at 22 dp ran past the window at 1280x800. Entries shrink to share the height the page
    // gives the rail, down to [LETTER_MIN] (still a pointer target); below that the rail scrolls, with a visible bar.
    BoxWithConstraints(modifier.width(36.dp).fillMaxHeight()) {
        val entry = letterEntryHeight(maxHeight, JUMP_LETTERS.size).coerceAtLeast(with(androidx.compose.ui.platform.LocalDensity.current) { 16.sp.toDp() })
        val scroll = rememberScrollState()
        val small = entry < 18.dp
        Column(Modifier.width(32.dp).verticalScroll(scroll).probe("letter-rail"), horizontalAlignment = Alignment.CenterHorizontally) {
            JUMP_LETTERS.forEach { letter ->
                val on = letter in available
                Box(Modifier.size(28.dp, entry).clip(RoundedCornerShape(4.dp)).then(if (on) Modifier.clickable(role = Role.Button) { c.jumpToLetter(letter) }.controlFocus(RoundedCornerShape(4.dp)) else Modifier)
                    .probe("letter:$letter").semantics { contentDescription = if (on) tr("Jump to {letter}", "letter" to letter) else tr("{letter}, no titles", "letter" to letter) }, contentAlignment = Alignment.Center) {
                    Text(letter, style = if (small) MaterialTheme.typography.labelSmall.copy(lineHeight = 12.sp) else MaterialTheme.typography.bodyMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
                        color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                }
            }
        }
        if (scroll.maxValue > 0) VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

internal val LETTER_MIN = 14.dp
internal val LETTER_MAX = 27.dp

/** Each rail entry's height: an equal share of [available], between [LETTER_MIN] and [LETTER_MAX]. */
internal fun letterEntryHeight(available: Dp, count: Int): Dp =
    if (available == Dp.Infinity || count <= 0) LETTER_MAX else (available / count).coerceIn(LETTER_MIN, LETTER_MAX)

/** BROWSE-05: after a letter jump, the grid scrolls to the letter's first title and focuses it. */
@Composable
internal fun LibraryJumpEffect(state: DesktopState, c: DesktopController, scrollTo: suspend (Int) -> Unit) {
    val target = state.catalog.jumpTarget
    LaunchedEffect(target, state.items.size) {
        if (target == null) return@LaunchedEffect
        val index = state.items.indexOfFirst { it.id == target }
        if (index < 0) return@LaunchedEffect
        scrollTo(index); withFrameNanos { }; delay(16)
        DesktopUiProbe.requestFocus["grid:$target"]?.requestFocus()
        c.jumpDone()
    }
}

/** HOME-06: the list form of a library page; it keeps the grid's tags so focus and jumps work in both. */
@Composable
internal fun LibraryListRow(item: MediaItem, account: Account, c: DesktopController) {
    val shape = RoundedCornerShape(10.dp)
    Row(Modifier.fillMaxWidth().controlFocus(shape, insetRing = true).probe("grid:${item.id}").clip(shape).clickable(role = Role.Button) { c.open(item) }
        .semantics(mergeDescendants = true) { contentDescription = catalogAnnouncement(item) }.padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(44.dp).height(66.dp).clip(RoundedCornerShape(5.dp))) { CatalogArtwork(item, account, false, Modifier.fillMaxSize()) }
        Column(Modifier.weight(1f).clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(item.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(item.productionYear?.toString(), item.officialRating, item.communityRating?.takeIf { it > 0 }?.let { "★ ${decimal(it.toDouble(), 1, fixed = true)}" }, resumeProgress(item)?.remaining ?: runtimeLabel(item.runTimeTicks).takeIf(String::isNotBlank),
                item.childCount?.takeIf { item.isFolder }?.let { titleCountLabel(it) }).joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        DesktopWatchedMark(item)
    }
}

/** BROWSE-07: the count says what it counts. */
internal fun libraryCountLabel(library: MediaItem, total: Int): String {
    val n = "n" to counted(total)
    return when (library.kindTypes?.singleOrNull() ?: library.collectionType) {
        "movies", "Movie" -> trn(total, "{n} movie", "{n} movies", n)
        "tvshows", "Series" -> trn(total, "{n} show", "{n} shows", n)
        "boxsets", "BoxSet" -> trn(total, "{n} collection", "{n} collections", n)
        "playlists", "Playlist" -> trn(total, "{n} playlist", "{n} playlists", n)
        "Season" -> trn(total, "{n} season", "{n} seasons", n)
        "Episode" -> trn(total, "{n} episode", "{n} episodes", n)
        // For translators: counts what is on a page that mixes films, folders, photos and more.
        "homevideos", "photos", "folders" -> trn(total, "{n} item", "{n} items", n)
        // For translators: counts films and shows.
        else -> trn(total, "{n} title", "{n} titles", n)
    }
}

/** The empty line: a filtered library names the filters, others say the library is empty. */
internal fun libraryEmptyLine(state: DesktopState): String =
    if (state.catalog.filters.active) filteredEmptyLabel(state.library?.collectionType) else tr("This library is empty.")

// ---------------------------------------------------------------- Title discovery (CAT-30..32)

/** A card without a picture: a dim colour that is always the same for the same card, dark enough for white on it. */
private fun namedTint(name: String): androidx.compose.ui.graphics.Brush {
    val hue = ((name.hashCode() and 0x7FFFFFFF) % 360).toFloat()
    return androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color.hsl(hue, .28f, .22f), Color.hsl((hue + 24f) % 360f, .30f, .14f)))
}

@Composable
internal fun DetailDiscoveryRows(state: DesktopState, c: DesktopController, page: Dp) {
    val account = state.account ?: return
    val item = state.detail ?: return
    if (state.catalog.discoveryFor != item.id) return
    Column(verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
        if (state.catalog.trailers.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(HEADING_GAP)) {
            ShelfHeading(if (state.catalog.trailers.size == 1) tr("Trailer") else tr("Trailers"))
            state.catalog.trailerMessage?.let { Text(it, Modifier.padding(horizontal = LocalPageInset.current).semantics { liveRegion = LiveRegionMode.Polite }.probe("trailer-message")) }
            CatalogLane("trailers", state.catalog.trailers.firstOrNull()?.key) {
                DesktopLane {
                    items(state.catalog.trailers, key = { it.key }) { t ->
                        val local = t.item
                        val tile = Modifier.width(WideLook.wideCardWidth).catalogLaneItem(t.key).probe("trailer:${t.key}")
                        if (local != null) DesktopCard(local, account, true, { c.openTrailer(t) }, tile, announcement = commas(listOf(t.title, trailerLine(t))), tag = "trailer:${t.key}", subtitle = trailerLine(t))
                        else {
                            val opens = tr("opens in your browser")
                            DesktopTile({ c.openTrailer(t) }, commas(listOf(t.title, trailerLine(t), opens)), "trailer:${t.key}", RoundedCornerShape(8.dp), 16f / 9f, tile, art = {
                                // CAT-30a: nobody else is asked for a picture. The title's second backdrop, never the one behind the page, or its named tint.
                                Box(Modifier.fillMaxSize().background(namedTint(t.key)))
                                app.pictureshow.core.secondBackdropUrl(account.server, item, 720)?.let { coil3.compose.AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
                                Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = .34f)))
                                Icon(app.pictureshow.touchActionIcon("play"), null, Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = .55f), androidx.compose.foundation.shape.CircleShape).padding(10.dp).size(24.dp), tint = Color.White)
                            }) {
                                Text(t.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(listOf(trailerLine(t), opens).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        if (state.catalog.extras.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(HEADING_GAP)) {
            // For translators: a heading: deleted scenes, interviews and other videos that come with a film.
            ShelfHeading(tr("Extras"))
            CatalogLane("extras", state.catalog.extras.firstOrNull()?.id) {
                DesktopLane {
                    items(state.catalog.extras, key = { it.id }) { extra ->
                        DesktopCard(extra, account, true, { c.playExtra(extra) }, Modifier.width(WideLook.wideCardWidth).catalogLaneItem(extra.id).probe("extra:${extra.id}"),
                            announcement = commas(listOf(extra.name, extraLine(extra))), tag = "extra:${extra.id}", subtitle = extraLine(extra))
                    }
                }
            }
        }
        if (state.catalog.similar.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(HEADING_GAP)) {
            ShelfHeading(tr("More like this"))
            CatalogLane("similar", state.catalog.similar.firstOrNull()?.id) {
                DesktopLane {
                    items(state.catalog.similar, key = { it.id }) { other ->
                        DesktopCard(other, account, false, { c.open(other) }, Modifier.width(WideLook.posterWidth).catalogLaneItem(other.id).probe("similar:${other.id}"),
                            announcement = catalogAnnouncement(other), tag = "similar:${other.id}")
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Photo viewer (PHOTO-01/02)

@Composable
internal fun PhotoViewerPage(state: DesktopState, c: DesktopController) {
    val account = state.account ?: return
    val photos = state.catalog.photos
    val photo = photos.getOrNull(state.catalog.photoIndex) ?: return
    var slideshow by remember { mutableStateOf(false) }
    var seconds by remember { mutableStateOf(SLIDESHOW_SECONDS[1]) }
    var controls by remember { mutableStateOf(true) }
    var touched by remember { mutableStateOf(0) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { focus.requestFocus() } }
    LaunchedEffect(slideshow, seconds, state.catalog.photoIndex) {
        if (!slideshow) return@LaunchedEffect
        delay(seconds * 1000L)
        if (!c.stepPhoto(forward = true, slideshow = true)) slideshow = false
    }
    LaunchedEffect(touched, slideshow) { controls = true; delay(if (slideshow) 2500 else 5000); controls = false }
    // A pressed button takes the keyboard away with it when it goes.
    LaunchedEffect(controls) { if (!controls) { withFrameNanos { }; runCatching { focus.requestFocus() } } }
    var view by remember(photo.id) { mutableStateOf(PhotoView()) }
    var shape by remember(photo.id) { mutableStateOf<IntSize?>(null) }
    var missing by remember(photo.id) { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)
        // A mouse that moves brings the buttons back, as in the player; the first place it is seen at is no move.
        .pointerInput(Unit) {
            awaitPointerEventScope {
                var last: Offset? = null
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    val at = e.changes.first().position
                    if (last != null && at != last || e.type == PointerEventType.Press) touched++
                    last = at
                }
            }
        }
        .focusRequester(focus).probe("photo-viewer")
        .onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            touched++
            when (e.key) {
                Key.DirectionRight -> { c.stepPhoto(true, false); true }
                Key.DirectionLeft -> { c.stepPhoto(false, false); true }
                Key.Spacebar -> { slideshow = !slideshow; true }
                Key.Plus, Key.Equals, Key.NumPadAdd -> { slideshow = false; view = view.zoomed(1.5f); true }
                Key.Minus, Key.NumPadSubtract -> { view = view.zoomed(1 / 1.5f); true }
                Key.Zero, Key.NumPad0 -> { view = PhotoView(); true }
                Key.Escape -> (view.scale > 1f).also { if (it) view = PhotoView() }
                else -> false
            }
        }.focusable()
        .semantics { contentDescription = tr("{name}, photo {n} of {total}", "name" to photo.name, "n" to counted(state.catalog.photoIndex + 1), "total" to counted(photos.size)) }) {
        val px = with(androidx.compose.ui.platform.LocalDensity.current) { (maxWidth.toPx().toInt() to maxHeight.toPx().toInt()) }
        val url = photoImageUrl(account.server, photo, px.first, px.second)
        val area = IntSize(px.first, px.second)
        // What the photo itself takes of the window: nobody pulls it into the black beside it.
        val filled = shape?.let { fittedIn(it, area) } ?: area
        // After a key or another window size, too.
        val held = view.moved(Offset.Zero, area, filled)
        if (held != view) SideEffect { view = held }
        val larger by remember(photo.id) { derivedStateOf { view.scale > 1.2f } }
        Box(Modifier.fillMaxSize()
            // The wheel zooms where the pointer is, a held button moves the picture, a double click goes in and out.
            .pointerInput(photo.id, area, filled) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent()
                        val c1 = e.changes.first()
                        if (e.type == PointerEventType.Scroll && c1.scrollDelta.y != 0f) {
                            slideshow = false; view = view.zoomed(kotlin.math.exp(-c1.scrollDelta.y.coerceIn(-3f, 3f) * .15f), c1.position, area, filled); c1.consume()
                        }
                    }
                }
            }
            .pointerInput(photo.id, area, filled) { detectDragGestures { change, by -> change.consume(); view = view.moved(by, area, filled) } }
            .pointerInput(photo.id, area, filled) { detectTapGestures(onDoubleTap = { at -> slideshow = false; view = if (view.scale > 1f) PhotoView() else view.zoomed(2.5f, at, area, filled) }) }
            .then(if (view.scale > 1f) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .graphicsLayer { scaleX = view.scale; scaleY = view.scale; translationX = view.offset.x; translationY = view.offset.y }) {
            if (missing) CatalogArtwork(photo, account, true, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, artworkUrl = url)
            else coil3.compose.AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, onError = { missing = true },
                onSuccess = { shape = IntSize(it.result.image.width, it.result.image.height) })
            // Close up, the photo itself in up to three times the window's size, over the smaller one until it is there.
            if (larger) coil3.compose.AsyncImage(coil3.request.ImageRequest.Builder(coil3.compose.LocalPlatformContext.current)
                .data(photoImageUrl(account.server, photo, px.first * 3, px.second * 3)).size(px.first * 3, px.second * 3).build(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
        if (controls) Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.6f)).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(photoPosition(state.catalog.photoIndex, photos.size, slideshow, seconds), Modifier.weight(1f).probe("photo-position"), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            QuietButton(onClick = { touched++; c.stepPhoto(false, false) }, enabled = state.catalog.photoIndex > 0, modifier = Modifier.controlFocus().probe("photo-previous")) { Text(tr("Previous")) }
            QuietButton(onClick = { touched++; c.stepPhoto(true, false) }, enabled = state.catalog.photoIndex < photos.lastIndex, modifier = Modifier.controlFocus().probe("photo-next")) { Text(tr("Next")) }
            Button(onClick = { touched++; slideshow = !slideshow }, enabled = photos.size > 1, modifier = Modifier.controlFocus().probe("photo-slideshow")) { Text(if (slideshow) tr("Pause slideshow") else tr("Start slideshow")) }
            QuietButton(onClick = { touched++; seconds = SLIDESHOW_SECONDS[(SLIDESHOW_SECONDS.indexOf(seconds) + 1) % SLIDESHOW_SECONDS.size] }, modifier = Modifier.controlFocus().probe("photo-speed")
                .semantics { contentDescription = trn(seconds, "Slideshow speed, every {n} second", "Slideshow speed, every {n} seconds") }) {
                // For translators: slideshow interval on a small button: "Every 5 s". s is seconds.
                Text(tr("Every {n} s", "n" to seconds))
            }
            QuietButton(onClick = c::back, modifier = Modifier.controlFocus().probe("photo-close")) { Text(tr("Close")) }
        }
    }
}

internal fun fittedIn(picture: IntSize, area: IntSize): IntSize {
    if (picture.width <= 0 || picture.height <= 0) return area
    val by = minOf(area.width / picture.width.toFloat(), area.height / picture.height.toFloat())
    return IntSize((picture.width * by).toInt(), (picture.height * by).toInt())
}

/** PHOTO-01 with a mouse: how close the photo is and where, measured from the middle of the window. */
internal data class PhotoView(val scale: Float = 1f, val offset: Offset = Offset.Zero) {
    /** What lies under [at] stays there. Without a place it zooms on the middle. */
    fun zoomed(by: Float, at: Offset? = null, area: IntSize = IntSize.Zero, filled: IntSize = area): PhotoView {
        val to = (scale * by).coerceIn(1f, 8f)
        if (to <= 1.01f) return PhotoView()
        val from = at?.let { it - Offset(area.width / 2f, area.height / 2f) } ?: Offset.Zero
        val next = PhotoView(to, from - (from - offset) * (to / scale))
        return if (at == null) next else next.moved(Offset.Zero, area, filled)
    }
    /** Never further than the photo's own edge. */
    fun moved(by: Offset, area: IntSize, filled: IntSize = area): PhotoView {
        val x = ((filled.width * scale - area.width) / 2).coerceAtLeast(0f); val y = ((filled.height * scale - area.height) / 2).coerceAtLeast(0f)
        return copy(offset = Offset((offset.x + by.x).coerceIn(-x, x), (offset.y + by.y).coerceIn(-y, y)))
    }
}

/** "3 of 12", plus the slideshow's pace while it runs (PHOTO-02). */
internal fun photoPosition(index: Int, count: Int, slideshow: Boolean, seconds: Int): String = listOfNotNull(
    // For translators: which photo of how many: "3 of 27".
    tr("{n} of {total}", "n" to counted(index + 1), "total" to counted(count)),
    trn(seconds, "Slideshow, every {n} second", "Slideshow, every {n} seconds").takeIf { slideshow }
).joinToString(" · ")
