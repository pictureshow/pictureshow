/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import app.pictureshow.core.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.selects.select

/** The rows of a library's Recommended tab, for whom and which library they were read. */
data class DesktopRecommended(val account: String, val library: String, val rows: List<HomeRow>)

/**
 * Stream C1 (catalog) state: what the Home layout, a library's filters and letter rail, a title's discovery rows and
 * the photo viewer show. It rides on [DesktopState], so Back restores a page with the filters and rows it had.
 */
data class DesktopCatalogState(
    /** HOME-01..13: this viewer's layout; null until the server or local copy has resolved (editor stays closed). */
    val preferences: HomePreferences? = null,
    val preferenceStatus: String? = null,
    val retrySave: Boolean = false,
    val saving: Boolean = false,
    /** Every row Home could show before customization (empty ones omitted), for the editor and its pin labels. */
    val availableRows: List<HomeRow> = emptyList(),
    val homeOwner: String? = null,
    val watchingEvidence: HomeWatchingEvidence = HomeWatchingEvidence(),
    val showDatesRevision: Long = 0,
    val pendingWatching: DesktopWatchingChange? = null,
    val homeSettling: Boolean = false,
    /** Home was asked for while it was already on screen: it goes back to its top. */
    val homeTop: Int = 0,
    /** The viewer's libraries in server order, independent of the customizable Libraries row (HOME-08). */
    val libraries: List<MediaItem> = emptyList(),
    /** HOME-09: the line above Home when the server is out of reach and the page keeps what it showed. */
    val homeNotice: String? = null,
    /** CAT-30..32 for [discoveryFor]: rows are dropped when their read fails. */
    val discoveryFor: String? = null,
    val trailers: List<TrailerChoice> = emptyList(),
    val extras: List<MediaItem> = emptyList(),
    val similar: List<MediaItem> = emptyList(),
    val trailerMessage: String? = null,
    /** BROWSE-01..03: the current library's filters, carried by every page read. */
    val filters: LibraryFilters = LibraryFilters(),
    /** HOME-06: list rows instead of the poster grid. */
    val listView: Boolean = false,
    /** The place in a playlist a viewing was started from, and after it the place it had got to. */
    val listAt: Int? = null,
    /** The viewer may change the playlist that is open. */
    val listMine: Boolean = false,
    /** A library's Recommended tab, kept with its page: Back shows it at once, and its cards follow what is watched. */
    val recommended: DesktopRecommended? = null,
    /** BROWSE-11: wide pictures instead of posters, and how large. */
    val wideView: Boolean = false,
    val posterSize: PosterSize = PosterSize.Medium,
    val facets: LibraryFacets? = null,
    val facetsError: String? = null,
    val people: List<MediaItem> = emptyList(),
    val peopleError: String? = null,
    /** BROWSE-05: ids and sort names of every title in the grid's order; null while not loaded or not title-sorted. */
    val railIds: List<String>? = null,
    val railNames: List<String> = emptyList(),
    /** A title the grid scrolls to and focuses once (letter jump). */
    val jumpTarget: String? = null,
    /** BROWSE-06. */
    val queueBusy: Boolean = false,
    val queueMessage: String? = null,
    /** PHOTO-01/02. */
    val photos: List<MediaItem> = emptyList(),
    val photoIndex: Int = 0
)

/** Non-UI session data for the stream: owned by [DesktopController.catalogSession]. */
internal class DesktopCatalogSession(val preferences: HomePreferencesStore) {
    /** A Back-stack snapshot can outlive a play or a manual refresh. Check its dates on every Home load. */
    val showDatesRevision = AtomicLong()
    /** BROWSE-06: the titles a Play or Shuffle queued; empty for an ordinary viewing. */
    @Volatile var queue: List<MediaItem> = emptyList()
    /** Where the queue stands: a title listed twice is found from here on. */
    @Volatile var queueAt = 0
    /** Reads the rest of a long list while its first titles play. */
    @Volatile var queueRest: Job? = null
    /** The server never gave the rest, so the list ends before its real end; until the viewer has been told. */
    @Volatile var queueCut = false
    /** The playlist or collection it came from; null for a queue that is a show's own episodes. */
    @Volatile var queueName: String? = null
    /** Stop returns to the page that started the viewing (queues, trailers, extras). */
    @Volatile var returnToOpener = false
    /** HOME-05: the account whose landing view this app session already applied. */
    @Volatile var landingAppliedFor: String? = null
    /** BROWSE-01: filters remembered per viewer and library for this app session. */
    val filters = ConcurrentHashMap<String, LibraryFilters>()
    @Volatile var homeVisible: Pair<String, Set<String>>? = null
    /** The viewer changed Continue watching themselves, so the next read may move it even while it is on screen (HOME-32). */
    @Volatile var settleWatching = false
    @Volatile var sideJob: Job? = null
    @Volatile var railJob: Job? = null
    @Volatile var pickerJob: Job? = null
    @Volatile var saveJob: Job? = null
}

/** Libraries for the sidebar and library-name lookups: the full list, falling back to the Libraries row. */
internal fun DesktopState.sidebarLibraries(): List<MediaItem> =
    catalog.libraries.ifEmpty { homeRows.filter { it.library }.flatMap { it.items } }

/** BROWSE-06: the title after [current] in the queue, or null at its end (a queue's last title ends it). */
internal fun desktopQueueNext(queue: List<MediaItem>, current: MediaItem, from: Int = 0): MediaItem? {
    val index = listPlace(queue.map(MediaItem::id), from, current.id)
    return if (queue.getOrNull(index)?.id != current.id) null else queue.getOrNull(index + 1)
}

internal val DESKTOP_SORTS = GridSorts
private val QUEUE_PLAYABLE = setOf("Movie", "Episode", "Video")

/** BROWSE-04 scope plus sort, filters and paging: the one query every library page, refresh and jump uses. */
internal fun libraryQuery(library: MediaItem, sortBy: String, descending: Boolean, filters: LibraryFilters, startIndex: Int = 0, limit: Int = 60): BrowseQuery {
    library.kindTypes?.let { return BrowseQuery(library.id, includeItemTypes = it.joinToString(","), sortBy = sortBy, descending = descending, startIndex = startIndex, limit = limit, filters = filters) }
    val scope = if (library.type in setOf("CollectionFolder", "UserView")) libraryBrowseScope(library.collectionType) else LibraryBrowseScope(false)
    return BrowseQuery(library.id, includeItemTypes = scope.includeItemTypes, recursive = scope.recursive, sortBy = sortBy,
        descending = descending, startIndex = startIndex, limit = limit, filters = filters)
}

/**
 * Whether a library page offers filters: title libraries and plain folders of video, not music, photos or books.
 * "homevideos" is Jellyfin's "Home videos and photos": genre, rating and person filters don't describe it (pilot 172).
 */
internal fun libraryFiltersOffered(library: MediaItem?): Boolean = library != null &&
    library.type in setOf("CollectionFolder", "UserView") &&
    library.collectionType !in setOf("music", "photos", "homevideos", "books", "livetv", "playlists")

private fun filterKey(account: Account, libraryId: String) = "${account.key}:$libraryId"

/** HOME-13 looks at every title row (a 4K and an HD library each have a Latest row), never the Libraries row. */
private fun HomeRow.mixesLibraries() = !library && !key.startsWith("latest:")

// ---------------------------------------------------------------- Home (HOME-01..13)

/** Optional discovery reads may disappear independently, but a rejected session still ends the Home read. */
private suspend fun DesktopController.checkHomeSession(g: Long, account: Account, result: ClientResult<*>) {
    if (result !is ClientResult.Failure || result.error.kind !in setOf(ErrorKind.EXPIRED, ErrorKind.INVALID_CREDENTIALS)) return
    currentCoroutineContext().ensureActive()
    if (mutable.value.account?.accessToken == account.accessToken) attempt<Unit>(g, account) { result }
    // Not shown.
    throw CancellationException("Home session ended")
}

internal suspend fun DesktopController.loadCatalogHome(g: Long) = coroutineScope {
    val a = mutable.value.account ?: return@coroutineScope
    publish(g) { s ->
        val revision = catalogSession.showDatesRevision.get()
        val sameOwner = s.catalog.homeOwner == a.key
        val catalog = when {
            !sameOwner -> DesktopCatalogState(homeOwner = a.key, showDatesRevision = revision)
            s.catalog.showDatesRevision != revision -> s.catalog.copy(showDatesRevision = revision,
                watchingEvidence = s.catalog.watchingEvidence.copy(showWatched = emptyMap()))
            else -> s.catalog
        }
        s.copy(route = DesktopRoute.Home, root = DESKTOP_ROOT_HOME, homeRows = if (sameOwner) s.homeRows else emptyList(), catalog = catalog)
    }
    if (mutable.value.homeRows.isEmpty()) openKeptHome(g, a, kept.read(a))
    val start = mutable.value
    val progressive = start.homeRows.isEmpty() || start.catalog.homeSettling
    /** Null when the read failed, which says nothing about the show's date. */
    suspend fun answeredItems(query: BrowseQuery): List<MediaItem>? {
        val answer = client.items(a, query)
        checkHomeSession(g, a, answer)
        return (answer as? ClientResult.Success)?.value?.items
    }
    suspend fun watchingItems(query: BrowseQuery): List<MediaItem> = answeredItems(query).orEmpty()
    val prefsRead = async { catalogSession.preferences.read(a) }
    val configuration = async { client.configuration(a) }
    val viewsRead = async { client.views(a) }
    val resume = async { client.resume(a) }
    val next = async {
        // SET-29: by the rule just read, not the one this computer had.
        client.nextUpRow(a, prefsRead.await().preferences.nextUp).also { page ->
            val known = start.catalog.watchingEvidence.showWatched
            val undated = (page as? ClientResult.Success)?.value?.items.orEmpty().filterNot { it.id in known }
            val dates = readShowsLastWatched(undated, read = ::answeredItems)
            if (dates.isNotEmpty()) publish(g) { s ->
                val evidence = s.catalog.watchingEvidence
                s.copy(catalog = s.catalog.copy(watchingEvidence = evidence.copy(showWatched = evidence.showWatched + dates)))
            }
        }
    }
    val latestRead = async {
        (viewsRead.await() as? ClientResult.Success)?.value?.items.orEmpty()
            .filter { it.collectionType in listOf("movies", "tvshows") }
            .associate { lib -> lib.id to this@coroutineScope.async { client.latest(a, lib.id) } }
    }
    val read = prefsRead.await()
    val prefs = read.preferences
    val personal = DesktopPersonalHome(a, client, prefs, this, resume, next) { checkHomeSession(g, a, it) }
    val sources = linkedMapOf<String, Deferred<ClientResult<HomeRow?>>>()
    for (pin in prefs.pins.distinctBy { it.key }) sources[pin.key] = async {
        val (row, error) = pinRow(a, pin)
        error ?: ClientResult.Success(row)
    }
    for (key in OPTIONAL_HOME_ROW_KEYS.filter { isHomeRowVisible(it, prefs) }) sources[key] = async { personal.row(key) }

    val views = viewsRead.await()
    val libraries = (views as? ClientResult.Success)?.value?.items.orEmpty()
    val latest = latestRead.await()
    val reads: List<Deferred<*>> = listOf(configuration, resume, next) + latest.values + sources.values
    suspend fun <T> Deferred<ClientResult<T>>.answer(): T? = if (isCompleted) (await() as? ClientResult.Success)?.value else null
    suspend fun answered(): Pair<List<HomeRow>, Set<String>> {
        val pending = buildSet {
            if (!resume.isCompleted) add("resume")
            if (!next.isCompleted) add("nextup")
            if (!configuration.isCompleted) add("libraries")
            for ((id, latestRow) in latest) if (!configuration.isCompleted || !latestRow.isCompleted) add("latest:$id")
            for ((key, source) in sources) if (!source.isCompleted) add(key)
        }
        val built = configuredHome(libraries, resume.answer()?.items.orEmpty(), next.answer()?.items.orEmpty(),
            latest.mapValues { (_, row) -> row.answer().orEmpty() }, configuration.answer()?.fields).associateBy { it.key }
        val keys = listOf("resume", "nextup") + latest.keys.map { "latest:$it" } + "libraries" + sources.keys
        val raw = keys.mapNotNull { key -> if (key in pending) HomeRow(key, "", emptyList()) else built[key] ?: sources[key]?.answer() }
        return raw to pending
    }
    if (progressive) {
        // Register outstanding reads first. Even a completion between two coroutine turns must publish its row.
        var waiting = reads.filterNot { it.isCompleted }
        while (true) {
            val (raw, pending) = answered()
            val ready = homeRowsSoFar(raw, pending, prefs, mutable.value.catalog.watchingEvidence)
            if (ready.isNotEmpty()) publish(g) { s ->
                val added = ready.filter { row -> s.homeRows.none { it.key == row.key } }
                if (added.isEmpty() || s.account?.key != a.key) s else s.copy(homeRows = s.homeRows + added,
                    catalog = s.catalog.copy(homeSettling = true, preferences = prefs, libraries = libraries))
            }
            if (waiting.isEmpty()) break
            select<Unit> { waiting.forEach { it.onAwait { } } }
            waiting = waiting.filterNot { it.isCompleted }
        }
    }
    reads.forEach { it.await() }
    val failures = (listOf<ClientResult<*>>(views, resume.await(), next.await()) + latest.values.map { it.await() } +
        sources.values.map { it.await() }).filterIsInstance<ClientResult.Failure>()
    (failures + listOfNotNull(configuration.await() as? ClientResult.Failure)).firstOrNull {
        it.error.kind in setOf(ErrorKind.EXPIRED, ErrorKind.INVALID_CREDENTIALS)
    }?.let { failure -> attempt<Unit>(g, a) { failure }; return@coroutineScope }
    val raw = answered().first
    val unreachable = failures.any { it.error.kind == ErrorKind.NETWORK }
    val keep = unreachable && raw.none { it.items.isNotEmpty() } && start.homeRows.isNotEmpty()
    val evidence = mutable.value.catalog.watchingEvidence
    val complete = homeWithLibraryNames(g, a, customizedHome(raw, prefs, evidence), libraries)
    currentCoroutineContext().ensureActive()
    if (!unreachable) failures.firstOrNull()?.let { failure -> attempt<Unit>(g, a) { failure } }
    val notice = homeNotice(unreachable, failures.firstOrNull { it.error.kind == ErrorKind.NETWORK }?.error?.message,
        keep || complete.isNotEmpty(), offline.state.value.hasReady, a.server.name, DesktopWhoAnswers.reach(a.server), THIS_COMPUTER)
    publish(g) { s ->
        val visible = catalogSession.homeVisible?.takeIf { it.first == a.key }?.second.orEmpty().let { if (catalogSession.settleWatching) it - WATCHING_ROWS else it }
        catalogSession.settleWatching = false
        val settled = if (keep) s else s.settleDesktopHome(complete, visible, progressive, prefs)
        settled.copy(busy = false, catalog = settled.catalog.copy(homeSettling = false, preferences = prefs,
            preferenceStatus = read.status, retrySave = read.retrySave, availableRows = if (keep) s.catalog.availableRows else raw,
            libraries = if (unreachable && views is ClientResult.Failure) s.catalog.libraries else libraries,
            homeNotice = notice.text.takeIf { unreachable }))
    }
    if (catalogSession.landingAppliedFor != a.key && generation.get() == g) {
        catalogSession.landingAppliedFor = a.key
        val landing = homeLanding(true, false, prefs.landing, libraries.map { it.id }.toSet())
        libraries.firstOrNull { landing == "library:${it.id}" }?.let { library ->
            // Not shown.
            events.log("home landing=library")
            browseRoot(library)
            return@coroutineScope
        }
    }
    if (!unreachable && generation.get() == g) {
        keepHome(a, prefs.landing)
        // HOME-32: a show watched again is an ordinary show from then on.
        val back = showsWatchedAgain(raw, prefs, evidence)
        if (back.isNotEmpty()) catalogSession.preferences.change(a) { it.copy(putAway = it.putAway - back) }
        val fresh = readHomeWatchingEvidence(raw, prefs, read = ::watchingItems).copy(showWatched = evidence.showWatched)
        if (fresh.series.isNotEmpty() || fresh.history.isNotEmpty()) publish(g) { s ->
            if (s.account?.key != a.key || s.catalog.preferences != prefs || s.catalog.availableRows != raw) return@publish s
            val cached = s.copy(catalog = s.catalog.copy(watchingEvidence = fresh))
            val row = customizedHome(raw, prefs, fresh).firstOrNull { it.key == "watching" } ?: return@publish cached
            val shown = s.homeRows.firstOrNull { it.key == "watching" } ?: return@publish cached
            val matched = row.items.mapTo(mutableSetOf()) { it.id }
            val revised = row.copy(libraryNames = complete.firstOrNull { it.key == "watching" }?.libraryNames.orEmpty().filterKeys { it in matched })
            val held = catalogSession.homeVisible?.let { it.first == a.key && "watching" in it.second } == true
            cached.copy(homeRows = if (held) cached.homeRows else cached.homeRows.map { if (it == shown) revised else it },
                catalog = cached.catalog.copy(pendingWatching = if (held && shown != revised) DesktopWatchingChange(shown, revised) else null))
        }
        keepHome(a, prefs.landing)
    }
}

/** A pinned row from fresh, viewer-authorized reads only; a failed read leaves the row out (HOME-02). */
private suspend fun DesktopController.pinRow(a: Account, pin: HomePin): Pair<HomeRow?, ClientResult.Failure?> {
    val container = if (pin.kind == HomePinKind.COLLECTION || pin.kind == HomePinKind.PLAYLIST) {
        when (val r = client.item(a, pin.value)) {
            is ClientResult.Success -> r.value
            is ClientResult.Failure -> return null to r.takeIf { it.error.kind != ErrorKind.SERVER }
        }
    } else null
    return when (val r = client.items(a, pin.query())) {
        is ClientResult.Failure -> null to r
        is ClientResult.Success -> HomeRow(pin.key, container?.name ?: if (pin.kind == HomePinKind.FAVORITES) tr("Favorites") else pin.value, r.value.items) to null
    }
}

/** HOME-13: rows that mix libraries name the library of a title that also appears from another one. */
private suspend fun DesktopController.homeWithLibraryNames(g: Long, a: Account, rows: List<HomeRow>, libraries: List<MediaItem>): List<HomeRow> = coroutineScope {
    val mixed = rows.filter { it.mixesLibraries() }
    val duplicateIds = homeDuplicateIds(rows)
    val duplicates = mixed.flatMap { row -> row.items.map { it.id } }.filter { it in duplicateIds }.distinct().take(40)
    if (duplicates.isEmpty()) return@coroutineScope rows
    val names = duplicates.map { id -> async {
        val answer = client.searchAncestors(a, id)
        checkHomeSession(g, a, answer)
        id to (answer as? ClientResult.Success)?.value?.let { searchLibraryName(it, libraries) }
    } }
        .awaitAll().mapNotNull { (id, name) -> name?.let { id to it } }.toMap()
    rows.map { row -> if (!row.mixesLibraries()) row else row.copy(libraryNames = row.items.mapNotNull { item -> names[item.id]?.let { item.id to it } }.toMap()) }
}

/** The editor's row list: every key the active watching mode can show, hidden ones included. */
internal fun homeEditorKeys(state: DesktopState): List<String> {
    val prefs = state.catalog.preferences ?: return emptyList()
    val keys = buildList {
        add("watching"); add("resume"); add("nextup"); add("libraries")
        state.sidebarLibraries().filter { it.collectionType in listOf("movies", "tvshows") }.forEach { add("latest:${it.id}") }
        addAll(OPTIONAL_HOME_ROWS.map { it.first })
        prefs.pins.forEach { add(it.key) }
    }
    return editableHomeKeys(keys, prefs)
}

internal fun homeEditorLabel(key: String, state: DesktopState): String {
    val prefs = state.catalog.preferences
    return when {
        key == "watching" || key == "resume" -> tr("Continue watching")
        key == "nextup" -> tr("Next up")
        key == "libraries" -> tr("Libraries")
        key.startsWith("latest:") -> state.sidebarLibraries().firstOrNull { it.id == key.removePrefix("latest:") }?.let { tr("Latest in {library}", "library" to it.name) } ?: tr("Latest")
        key.startsWith("pin:") -> prefs?.pins?.firstOrNull { it.key == key }?.let { homeEditorPinLabel(it, state.catalog.availableRows) } ?: tr("Pinned row")
        else -> OPTIONAL_HOME_ROWS.firstOrNull { it.first == key }?.second ?: key
    }
}

fun DesktopController.openHomeEditor() {
    val s = mutable.value
    if (!canOpenHomeEditor(s.catalog.preferences != null) || s.account == null) return
    page(DesktopRoute.HomeEditor, remember = s.route != DesktopRoute.HomeEditor) { _ ->
        val c = mutable.value.catalog
        if (retryHomeSaveOnOpen(c.preferences != null, c.retrySave, c.saving)) changeHome { it }
    }
}

/** One serialized change: local commit first, then the server (HomePreferencesStore). Rows rebuild after it. */
fun DesktopController.changeHome(transform: (HomePreferences) -> HomePreferences) {
    val a = mutable.value.account ?: return
    if (mutable.value.catalog.preferences == null) return
    updateState { it.copy(catalog = it.catalog.copy(saving = true)) }
    // Started in place, so that changes queue in the order they were made: on two threads the older one could be saved last.
    catalogSession.saveJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        val read = try { catalogSession.preferences.change(a, transform) } catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
        updateState { s ->
            if (s.account?.key != a.key) s
            else if (read == null) s.copy(catalog = s.catalog.copy(saving = false, preferenceStatus = tr("Could not save the layout. Try again."), retrySave = true))
            else s.copy(homeRows = if (s.route == DesktopRoute.Home) s.homeRows else customizedHome(s.catalog.availableRows, read.preferences, s.catalog.watchingEvidence),
                catalog = s.catalog.copy(saving = false, preferences = read.preferences, preferenceStatus = read.status, retrySave = read.retrySave))
        }
        if (read != null && mutable.value.account?.key == a.key) {
            if (mutable.value.route == DesktopRoute.Home) home() else refreshHomeRowsQuietly(a)
        }
    }
}

/** After a layout change: rebuild Home's rows (pins need fresh reads) without moving the viewer. */
private suspend fun DesktopController.refreshHomeRowsQuietly(a: Account) = coroutineScope {
    val g = generation.get()
    val before = mutable.value
    val prefs = before.catalog.preferences ?: return@coroutineScope
    val base = before.catalog.availableRows.filterNot { it.key.startsWith("pin:") || it.key in OPTIONAL_HOME_ROW_KEYS }
    val viewItems = { key: String -> CompletableDeferred<ClientResult<ItemPage>>(ClientResult.Success(ItemPage(base.firstOrNull { it.key == key }?.items.orEmpty()))) }
    val personal = DesktopPersonalHome(a, client, prefs, this, viewItems("resume"), viewItems("nextup")) { checkHomeSession(g, a, it) }
    val optional = OPTIONAL_HOME_ROW_KEYS.filter { isHomeRowVisible(it, prefs) }.map { key ->
        async { (personal.row(key) as? ClientResult.Success)?.value }
    }
    val pins = prefs.pins.distinctBy { it.key }.map { pin -> async {
        val (row, failure) = pinRow(a, pin)
        if (failure != null) checkHomeSession(g, a, failure)
        row
    } }.awaitAll().filterNotNull()
    val raw = base + pins + optional.awaitAll().filterNotNull()
    val rows = homeWithLibraryNames(g, a, customizedHome(raw, prefs, before.catalog.watchingEvidence), before.sidebarLibraries())
    updateState { s ->
        if (s.account?.key != a.key || s.catalog.preferences != prefs || s.catalog.availableRows !== before.catalog.availableRows ||
            s.route == DesktopRoute.Home) s
        else s.copy(homeRows = rows, catalog = s.catalog.copy(availableRows = raw, pendingWatching = null))
    }
}

/** HOME-02 picker: one bounded, searchable page read as the viewer. */
fun DesktopController.loadPinChoices(kind: HomePinKind, term: String) {
    val a = mutable.value.account ?: return
    catalogSession.pickerJob?.cancel()
    updateState { it.copy(catalog = it.catalog.copy(people = emptyList(), peopleError = null)) }
    val wire = when (kind) { HomePinKind.COLLECTION -> "BoxSet"; HomePinKind.PLAYLIST -> "Playlist"; HomePinKind.GENRE -> "Genres"; HomePinKind.STUDIO -> "Studios"; HomePinKind.FAVORITES -> return }
    catalogSession.pickerJob = scope.launch {
        if (term.isNotBlank()) delay(300)
        val r = client.namedItems(a, wire, "", term.trim())
        ensureActive()
        updateState { s -> s.copy(catalog = s.catalog.copy(people = (r as? ClientResult.Success)?.value?.items.orEmpty(),
            peopleError = (r as? ClientResult.Failure)?.error?.message)) }
    }
}

fun DesktopController.addPin(pin: HomePin) = changeHome { p -> if (p.pins.any { it.key == pin.key }) p else p.copy(pins = p.pins + pin) }
fun DesktopController.removePin(pin: HomePin) = changeHome { p ->
    p.copy(pins = p.pins.filterNot { it.key == pin.key }, order = p.order.filterNot { it == pin.key }, hidden = p.hidden - pin.key)
}

// ---------------------------------------------------------------- Library (BROWSE-01..06, HOME-06)

internal fun DesktopController.browseLibrary(item: MediaItem, sortBy: String?, descending: Boolean?) {
    if (isLiveTvView(item)) { openLiveTv(item); return }
    if (isTitleList(item)) { openTitleList(item); return }
    val before = mutable.value
    val display = before.catalog.preferences?.libraries?.get(item.libraryKey) ?: LibraryDisplay()
    val sort = (sortBy ?: display.sortBy).takeIf { s -> DESKTOP_SORTS.any { it.first == s } } ?: "SortName"
    val direction = descending ?: display.descending
    val account = before.account
    val sameLibrary = before.route == DesktopRoute.Library && before.library?.libraryKey == item.libraryKey
    val filters = when {
        sameLibrary -> before.catalog.filters
        account != null -> catalogSession.filters[filterKey(account, item.libraryKey)] ?: LibraryFilters()
        else -> LibraryFilters()
    }
    // HOME-06: an explicit sort change is remembered for this viewer and library. What was saved can be behind what is shown:
    // someone who changes the order straight back does it before the first save has returned.
    val changed = sort != display.sortBy || direction != display.descending || (sameLibrary && (sort != before.sortBy || direction != before.descending))
    if ((sortBy != null || descending != null) && changed) {
        changeHome { p -> p.copy(libraries = p.libraries + (item.libraryKey to (p.libraries[item.libraryKey] ?: LibraryDisplay()).copy(sortBy = sort, descending = direction))) }
    }
    loadLibrary(item, sort, direction, filters, if (sameLibrary) before.catalog.look else display, remember = before.library?.libraryKey != item.libraryKey || before.route != DesktopRoute.Library)
}

/** BROWSE-03: a sort or filter change starts a new result generation (page() cancels the old reads). */
private fun DesktopController.loadLibrary(item: MediaItem, sort: String, descending: Boolean, filters: LibraryFilters, look: LibraryDisplay, remember: Boolean) {
    page(DesktopRoute.Library, remember = remember) { g ->
        val a = mutable.value.account ?: return@page
        catalogSession.filters[filterKey(a, item.libraryKey)] = filters
        publish(g) { it.copy(library = item, sortBy = sort, descending = descending, items = emptyList(), total = 0,
            catalog = it.catalog.copy(filters = filters, listView = look.list, wideView = look.wide, posterSize = look.size, railIds = null, railNames = emptyList(), jumpTarget = null,
                queueMessage = null, facets = if (it.library?.id == item.id) it.catalog.facets else null, facetsError = null)) }
        if (isLiveTvView(item)) return@page
        loadRail(g, a, item, sort, descending, filters)
        val p = attempt(g, a) { client.items(a, libraryQuery(item, sort, descending, filters)) } ?: return@page
        if (generation.get() == g) setNextPage(p.startIndex + p.items.size)
        publish(g) { it.copy(items = p.items.distinctBy(MediaItem::id), total = p.totalRecordCount) }
    }
}

private fun DesktopController.loadRail(g: Long, a: Account, item: MediaItem, sort: String, descending: Boolean, filters: LibraryFilters) {
    catalogSession.railJob?.cancel()
    if (sort != "SortName") return
    catalogSession.railJob = scope.launch {
        val r = client.sortNames(a, libraryQuery(item, sort, descending, filters))
        if (r is ClientResult.Success) publish(g) { it.copy(catalog = it.catalog.copy(railIds = r.value.items.map(MediaItem::id),
            railNames = r.value.items.map { i -> i.sortName ?: i.name })) }
    }
}

fun DesktopController.setLibraryFilters(filters: LibraryFilters) {
    val s = mutable.value
    val library = s.library ?: return
    if (s.route != DesktopRoute.Library) return
    loadLibrary(library, s.sortBy, s.descending, filters, s.catalog.look, remember = false)
}

/** What the View button changes. The sort in it is not this look's to say. */
internal val DesktopCatalogState.look get() = LibraryDisplay(list = listView, wide = wideView, size = posterSize)

/** BROWSE-06, BROWSE-11: how this library is drawn; it stays that way, here and on the viewer's other devices. */
internal fun DesktopController.setLibraryLook(look: LibraryDisplay) {
    val library = mutable.value.library ?: return
    updateState { it.copy(catalog = it.catalog.copy(listView = look.list, wideView = look.wide, posterSize = look.size)) }
    changeHome { p -> p.copy(libraries = p.libraries + (library.libraryKey to (p.libraries[library.libraryKey] ?: LibraryDisplay()).copy(list = look.list, wide = look.wide, size = look.size))) }
}

/** BROWSE-01 choices: user/library-scoped facets, authorized through the library item first (core). */
fun DesktopController.loadFacets() {
    val s = mutable.value; val a = s.account ?: return; val library = s.library ?: return
    if (s.catalog.facets != null) return
    catalogSession.sideJob = scope.launch {
        when (val r = client.facets(a, library.id)) {
            is ClientResult.Success -> updateState { if (it.library?.id == library.id) it.copy(catalog = it.catalog.copy(facets = r.value, facetsError = null)) else it }
            is ClientResult.Failure -> updateState { if (it.library?.id == library.id) it.copy(catalog = it.catalog.copy(facetsError = tr("Filter choices could not load. {reason}", "reason" to r.error.message))) else it }
        }
    }
}

/** BROWSE-05: the list stays whole; pages load through the letter's first title, which takes focus. */
fun DesktopController.jumpToLetter(letter: String) {
    val s = mutable.value; val ids = s.catalog.railIds ?: return; val a = s.account ?: return; val library = s.library ?: return
    val index = letterJump(s.catalog.railNames, letter).index
    if (index < 0) return
    val target = ids[index]
    val g = generation.get()
    scope.launch {
        var guard = 0
        while (mutable.value.items.none { it.id == target } && guard++ < 60 && generation.get() == g) {
            val loaded = mutable.value.items.size
            if (loaded >= mutable.value.total && mutable.value.total > 0) break
            val p = attempt(g, a) { client.items(a, libraryQuery(library, s.sortBy, s.descending, s.catalog.filters, startIndex = loaded, limit = 200)) } ?: return@launch
            if (p.items.isEmpty()) break
            setNextPage(loaded + p.items.size)
            publish(g) { it.copy(items = (it.items + p.items).distinctBy(MediaItem::id), total = p.totalRecordCount) }
        }
        publish(g) { it.copy(catalog = it.catalog.copy(jumpTarget = target)) }
    }
}

fun DesktopController.jumpDone() { updateState { it.copy(catalog = it.catalog.copy(jumpTarget = null)) } }

/** BROWSE-06: Play or Shuffle a box set, or a Movies library under its filters. At most [QUEUE_LIMIT] titles. */
fun DesktopController.playCollection(shuffle: Boolean) {
    val s = mutable.value
    val parent = s.library ?: return; val a = s.account ?: return
    if (isTitleList(parent)) { playTitleList(shuffle = shuffle); return }
    val scope = collectionPlayScope(parent.type, parent.collectionType) ?: return
    if (s.catalog.queueBusy || s.busy) return
    updateState { it.copy(catalog = it.catalog.copy(queueBusy = true, queueMessage = null)) }
    val g = generation.get()
    this.scope.launch {
        try {
            val queued = mutableListOf<MediaItem>()
            while (queued.size < QUEUE_LIMIT) {
                val p = attempt(g, a) {
                    client.items(a, BrowseQuery(parent.id, includeItemTypes = scope.includeItemTypes, recursive = scope.recursive,
                        sortBy = if (shuffle) "Random" else s.sortBy, descending = !shuffle && s.descending, startIndex = queued.size,
                        limit = minOf(200, QUEUE_LIMIT - queued.size), filters = if (scope.filtered) s.catalog.filters else LibraryFilters()))
                } ?: return@launch
                queued += p.items
                if (p.items.isEmpty() || queued.size >= p.totalRecordCount) break
            }
            val playable = queued.filter { it.type in QUEUE_PLAYABLE && it.locationType != "Virtual" && !it.isFolder }.distinctBy { it.id }.take(QUEUE_LIMIT)
            if (generation.get() != g) return@launch
            if (playable.isEmpty()) {
                updateState { it.copy(catalog = it.catalog.copy(queueMessage = listNothing())) }
                return@launch
            }
            // Not shown.
            events.log("queue start shuffle=$shuffle size=${playable.size}")
            updateState { it.copy(catalog = it.catalog.copy(queueBusy = false)) }
            play(playable.first(), fromStart = shuffle, queue = playable, returnToOpener = true)
        } finally {
            updateState { it.copy(catalog = it.catalog.copy(queueBusy = false)) }
        }
    }
}

// ---------------------------------------------------------------- Title pages (CAT-30..32)

internal fun DesktopController.loadDetailDiscovery(g: Long, a: Account, item: MediaItem) {
    publish(g) { it.copy(catalog = it.catalog.copy(discoveryFor = item.id, trailers = emptyList(), extras = emptyList(), similar = emptyList(), trailerMessage = null)) }
    val reads = detailDiscoveryReads(item.type)
    if (!reads.any) return
    catalogSession.sideJob = scope.launch {
        // The rows never hold the page: each read publishes on its own and a failed one leaves its row out.
        launch {
            if (!reads.trailers) return@launch
            val local = (client.localTrailers(a, item.id) as? ClientResult.Success)?.value.orEmpty()
            val choices = trailerChoices(local, item.remoteTrailers)
            publish(g) { if (it.catalog.discoveryFor == item.id) it.copy(catalog = it.catalog.copy(trailers = choices)) else it }
        }
        launch {
            if (!reads.extras) return@launch
            val r = client.specialFeatures(a, item.id) as? ClientResult.Success ?: return@launch
            publish(g) { if (it.catalog.discoveryFor == item.id) it.copy(catalog = it.catalog.copy(extras = specialFeatureExtras(r.value))) else it }
        }
        launch {
            if (!reads.similar) return@launch
            val r = client.similar(a, item.id) as? ClientResult.Success ?: return@launch
            publish(g) { if (it.catalog.discoveryFor == item.id) it.copy(catalog = it.catalog.copy(similar = moreLikeThis(item, r.value.items))) else it }
        }
    }
}

/** The line under a trailer card (CAT-30): "Trailer · 2m", "YouTube" or the site's host. */
internal fun trailerLine(choice: TrailerChoice): String = when {
    choice.item != null -> listOf(tr("Trailer"), runtimeLabel(choice.item?.runTimeTicks)).filter(String::isNotBlank).joinToString(" · ")
    choice.youTubeId != null -> "YouTube"
    else -> choice.url?.let { runCatching { java.net.URI(it).host?.removePrefix("www.") }.getOrNull() } ?: tr("Online")
}

internal fun extraLine(extra: MediaItem): String =
    listOfNotNull(extraLabel(extra.extraType), runtimeLabel(extra.runTimeTicks).takeIf(String::isNotBlank)).joinToString(" · ")

/** A local trailer plays from its start; a remote one opens in the browser (CAT-30). */
fun DesktopController.openTrailer(choice: TrailerChoice, browse: (String) -> Boolean = ::desktopBrowse) {
    choice.item?.let { play(it, fromStart = true, returnToOpener = true); return }
    val url = choice.url ?: return
    val opened = runCatching { browse(url) }.getOrDefault(false)
    updateState { it.copy(catalog = it.catalog.copy(trailerMessage = if (opened) null else
        tr("This trailer is online. Install a web browser on this computer to watch it."))) }
}

/** An extra plays, resuming where the viewer left it (CAT-31). */
fun DesktopController.playExtra(extra: MediaItem) = play(extra, returnToOpener = true)

internal fun desktopBrowse(url: String): Boolean {
    val uri = java.net.URI(url)
    if (uri.scheme !in setOf("http", "https")) return false
    if (!java.awt.Desktop.isDesktopSupported()) return false
    val desktop = java.awt.Desktop.getDesktop()
    if (!desktop.isSupported(java.awt.Desktop.Action.BROWSE)) return false
    desktop.browse(uri)
    return true
}

/** Stop from a viewing a queue, trailer or extra started returns to that page (BROWSE-06), not to the title played. */
internal fun DesktopController.returnToOpener(): Boolean {
    if (!catalogSession.returnToOpener) return false
    catalogSession.returnToOpener = false
    catalogSession.queue = emptyList()
    val played = mutable.value.playback?.item?.id
    val previous = synchronized(history) { if (history.isEmpty()) null else history.removeAt(history.lastIndex) } ?: return false
    page(previous.route) { g ->
        publish(g) { previous.copy(busy = true, playback = null, settings = it.settings, error = null, errorKind = null,
            search = it.search, catalog = previous.catalog.copy(preferences = it.catalog.preferences, queueBusy = false)) }
        val a = mutable.value.account ?: return@page
        when (previous.route) {
            DesktopRoute.Detail -> previous.detail?.let { loadDetail(g, it, previous.selectedSeason) }
            DesktopRoute.Library -> previous.library?.let { library ->
                if (isTitleList(library)) {
                    publish(g) { it.copy(catalog = it.catalog.copy(listAt = listReturn(it.items, previous.catalog.listAt, played))) }
                    loadTitleList(g, a, library, previous.sortBy, previous.descending)
                    return@let
                }
                val r = attempt(g, a) { client.items(a, libraryQuery(library, previous.sortBy, previous.descending, previous.catalog.filters, limit = maxOf(60, previous.items.size).coerceAtMost(200))) }
                if (r != null) { setNextPage(r.startIndex + r.items.size); publish(g) { it.copy(items = r.items.distinctBy(MediaItem::id), total = r.totalRecordCount) } }
            }
            DesktopRoute.Home -> loadCatalogHome(g)
            else -> Unit
        }
    }
    return true
}

// ---------------------------------------------------------------- Photos (PHOTO-01/02)

/** A photo opens among its folder's photos, in the grid's order; a failed folder read still shows it. */
fun DesktopController.openPhoto(item: MediaItem) {
    val before = mutable.value
    page(DesktopRoute.Photo, remember = true) { g ->
        val a = mutable.value.account ?: return@page
        publish(g) { it.copy(catalog = it.catalog.copy(photos = listOf(item), photoIndex = 0)) }
        // Jellyfin leaves ParentId out of list responses unless asked, so a grid's photo usually lacks it: read the item.
        val parent = item.parentId
            ?: (client.item(a, item.id) as? ClientResult.Success)?.value?.parentId
            ?: return@page
        val fromGrid = before.route == DesktopRoute.Library && before.library?.id == parent
        val r = client.photos(a, parent, if (fromGrid) before.sortBy else "SortName", fromGrid && before.descending)
        val photos = (r as? ClientResult.Success)?.value?.items.orEmpty().filter { it.type == "Photo" }
        if (photos.isEmpty()) return@page
        val list = if (photos.any { it.id == item.id }) photos else listOf(item) + photos
        publish(g) { it.copy(catalog = it.catalog.copy(photos = list, photoIndex = list.indexOfFirst { p -> p.id == item.id }.coerceAtLeast(0))) }
    }
}

/** PHOTO-02: manual moves stop at the ends; a running slideshow wraps. False when there is nowhere to go. */
fun DesktopController.stepPhoto(forward: Boolean, slideshow: Boolean): Boolean {
    val c = mutable.value.catalog
    val next = photoStep(c.photoIndex, c.photos.size, forward, slideshow) ?: return false
    updateState { it.copy(catalog = it.catalog.copy(photoIndex = next)) }
    return true
}
