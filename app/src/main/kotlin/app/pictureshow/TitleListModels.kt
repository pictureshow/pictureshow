/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pictureshow.core.Account
import app.pictureshow.core.BrowseQuery
import app.pictureshow.core.ClientResult
import app.pictureshow.core.LibraryDisplay
import app.pictureshow.core.ListReader
import app.pictureshow.core.MediaItem
import app.pictureshow.core.QUEUE_LIMIT
import app.pictureshow.core.collectionPlayScope
import app.pictureshow.core.listPlace
import app.pictureshow.core.listQueue
import app.pictureshow.core.tr
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * BROWSE-06: a playlist or collection being played. The player asks it what comes after the title on screen, so the list
 * goes on in its own order instead of on to the next episode of whatever show a title belongs to.
 */
internal class PlayingList(titles: List<MediaItem>, val name: String? = null) {
    /** What it started with, by which its page knows it again. */
    val began = titles

    /** Grows at its end while a long list is still being read ([grow]). */
    var titles by mutableStateOf(titles)
        private set

    /** The server never gave the rest, so the list ends before its real end; true until the player has said so. */
    var cutShort by mutableStateOf(false)

    /** More of it is still being read, or asked for again. */
    var unread = false
    private var ids = titles.map(MediaItem::id)

    /** [all] begins with what is here already; anything else would move the place under the viewer, so it is ignored. */
    fun grow(all: List<MediaItem>) {
        val longer = all.map(MediaItem::id)
        if (longer.size <= ids.size || longer.subList(0, ids.size) != ids) return
        ids = longer
        cutShort = false
        titles = all
    }

    private var at = 0
    private var chosen: Int? = null

    /** The title after [playing]; null after the last, where the viewing ends. */
    fun after(playing: String): MediaItem? = titles.getOrNull(placeOf(playing) + 1)

    /** Where [playing] stands in the list. */
    fun placeOf(playing: String): Int {
        val picked = chosen?.takeIf { ids.getOrNull(it) == playing }
        if (picked != null) chosen = null
        at = picked ?: listPlace(ids, at, playing)
        return at
    }

    /** The viewer picked the title at [place], also an earlier one; the list goes on from there once it is on screen. */
    fun choose(place: Int) {
        chosen = place
    }
}

/** The list the player was opened with; null for a title played by itself. */
internal val LocalPlayingList = staticCompositionLocalOf<PlayingList?> { null }

/** Hands a list to the player's route, which carries only its key: hundreds of titles don't fit in an address. */
internal object PlayingLists {
    private var newest = 0
    private var held: PlayingList? = null

    fun hold(list: PlayingList): Int {
        held = list
        return ++newest
    }

    /** The list being played that began as [first] now goes on to [all], with [more] still to read. */
    fun grow(first: List<MediaItem>, all: List<MediaItem>, more: Boolean) {
        val list = held?.takeIf { it.began === first } ?: return
        list.unread = more
        list.grow(all)
    }

    /** What follows in the list that began as [first] can't be read. */
    fun cutShort(first: List<MediaItem>) {
        val list = held?.takeIf { it.began === first } ?: return
        list.unread = false
        list.cutShort = true
    }

    fun find(key: Int): PlayingList? = held?.takeIf { key == newest && key > 0 }
}

/** What the player calls the title coming up: a film after a film isn't an episode. */
internal fun nextTitleWord(next: MediaItem?): String =
    if (next?.type in setOf("Movie", "Video", "MusicVideo")) tr("Next title") else tr("Next episode")

/** The show of an episode coming up in a list, where it needn't be the one on screen. */
@Composable
internal fun nextShowName(next: MediaItem): String? =
    next.seriesName?.takeIf { LocalPlayingList.current != null && next.type == "Episode" && it.isNotBlank() }

/** Plays [titles] in order. The first goes on from where the viewer left it, except in a shuffle. */
internal fun listPlayerRoute(titles: List<MediaItem>, shuffled: Boolean = false, name: String? = null): String {
    val first = titles.first()
    return playerRoute(first, !shuffled && resumesOnPress(first)) + "&list=${PlayingLists.hold(PlayingList(titles, name))}"
}

/** The list with its first title as this device last left it ([CatalogSession.newest]); a page kept open can be older. */
internal fun List<MediaItem>.newestFirst(catalog: CatalogSession): List<MediaItem> = take(1).map(catalog::newest) + drop(1)

/** A playlist or collection of videos has a page of its own; music keeps the music pages. */
internal fun isTitleList(item: MediaItem): Boolean = item.type in setOf("Playlist", "BoxSet") && !item.isMusic()

internal data class TitleListState(
    val account: Account,
    val parent: MediaItem,
    val items: List<MediaItem> = emptyList(),
    val total: Int = 0,
    val loading: Boolean = true,
    val error: String? = null,
    /** Blank is the list's own order. */
    val sortBy: String = "",
    val descending: Boolean = false,
    /** Play or Shuffle was pressed and its titles are still being read. */
    val starting: String? = null
) {
    val length: Long get() = items.sumOf { it.runTimeTicks ?: 0L }

    /** Read, and with no titles to show: the page offers nothing to play or put in order. */
    val empty: Boolean get() = items.isEmpty() && !loading
}

internal val LIST_START_FAILED get() = tr("Couldn't reach the server to play this. Try again.")
internal val LIST_CUT_SHORT get() = tr("Couldn't reach the server to play the rest of this list.")
internal val LIST_NOTHING get() = tr("Couldn't find anything here to play.")

/** A playlist's own orders on its page; the first is how its owner made it. */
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

/** The page of a playlist or a collection: all of its titles, in its own order until the viewer picks another. */
internal class TitleListViewModel(private val account: Account, private val original: MediaItem, private val session: CatalogSession) :
    ViewModel() {
    private val mutableState = MutableStateFlow(TitleListState(account, original))
    val state = mutableState.asStateFlow()
    private val preferenceKey = "${original.id}:order"
    private var job: Job? = null
    private var starting: Job? = null
    private var growing: Job? = null
    private var marking: Job? = null
    private val readLifecycle = app.pictureshow.core.DetailReadLifecycle()
    private val refresher = CatalogCardRefresher(
        viewModelScope,
        account,
        session,
        { state.value.items },
        { users -> mutableState.update { it.copy(items = it.items.withUserData(users)) } },
        { }
    )

    /** The saved order is read first; the page's reading starts after it. */
    private val opening = viewModelScope.launch {
        session.homePreferences.read(account).preferences.libraries[preferenceKey]?.let { saved ->
            mutableState.update { it.copy(sortBy = saved.sortBy, descending = saved.descending) }
        }
        load()
    }

    init {
        viewModelScope.launch {
            var revision = session.changes.value.revision
            session.changes.collect { changes ->
                val users = changes.usersAfter(revision)
                mutableState.update { it.copy(items = it.items.withUserData(users)) }
                if (changes.revision != revision) {
                    revision = changes.revision
                    refresher.refresh()
                }
            }
        }
    }

    /** Back on the page: what was watched meanwhile shows on its rows. */
    fun resumed() {
        // The player is closed, so nothing waits for the rest of its list.
        growing?.cancel()
        if (readLifecycle.resumed()) refresher.refresh()
    }

    fun retry() = load()

    fun sort(sortBy: String, descending: Boolean) {
        if (sortBy == state.value.sortBy && descending == state.value.descending) return
        mutableState.update { it.copy(sortBy = sortBy, descending = descending) }
        load()
        viewModelScope.launch {
            session.homePreferences.change(account) {
                // Its own order isn't a choice to keep: it follows the playlist when its owner moves things.
                val kept = it.libraries - preferenceKey
                it.copy(libraries = if (sortBy.isBlank()) kept else kept + (preferenceKey to LibraryDisplay(sortBy, descending)))
            }
        }
    }

    private fun load() {
        job?.cancel()
        refresher.cancel()
        mutableState.update { it.copy(items = emptyList(), total = 0, loading = true, error = null) }
        job = viewModelScope.launch {
            launch {
                val parent = session.call(account) { item(account, original.id) }
                if (parent is ClientResult.Success) mutableState.update { it.copy(parent = parent.value) }
            }
            readPages()
        }
    }

    /** The list's titles from the first one not read yet. */
    private suspend fun readPages() {
        val asked = state.value
        val revision = session.changes.value.revision
        var read = asked.items.size
        while (true) {
            val page = session.call(account) {
                items(
                    account,
                    BrowseQuery(
                        original.id,
                        sortBy = asked.sortBy,
                        descending = asked.descending,
                        startIndex = read,
                        limit = LIST_PAGE
                    )
                )
            }
            if (page is ClientResult.Failure) {
                mutableState.update { it.copy(loading = false, error = page.error.message) }
                return
            }
            val found = (page as ClientResult.Success).value
            read += found.items.size
            val more = found.items.isNotEmpty() && read < found.totalRecordCount && read < LIST_MOST
            mutableState.update {
                it.copy(
                    items = it.items + found.items.withUserData(session.changes.value.usersAfter(revision)),
                    total = found.totalRecordCount,
                    loading = more
                )
            }
            if (!more) return
        }
    }

    /** Waits for the page's reading, also for the one another order started meanwhile. */
    private suspend fun settle() {
        opening.join()
        do {
            val reading = job
            reading?.join()
        } while (reading !== job)
    }

    /** A page whose reading failed part way asks for the rest again; false while the server still can't give it. */
    private suspend fun readWhole(): Boolean {
        if (state.value.error != null) {
            mutableState.update { it.copy(loading = true, error = null) }
            job = viewModelScope.launch { readPages() }
            settle()
        }
        return state.value.error == null
    }

    fun favorite() {
        if (marking?.isActive == true) return
        val before = state.value.parent
        val wanted = !before.userData.isFavorite
        mutableState.update { it.copy(parent = before.copy(userData = before.userData.copy(isFavorite = wanted))) }
        marking = viewModelScope.launch {
            val answer = session.call(account) { favorite(account, before.id, wanted) }
            val data = (answer as? ClientResult.Success)?.value ?: before.userData
            mutableState.update { it.copy(parent = it.parent.copy(userData = data)) }
            if (answer is ClientResult.Success) session.changed(before.copy(userData = data), placeStands = true)
        }
    }

    /** Everything from [from] (a place in the list as it is shown) to its end; [onFailure] gets what to say when it can't start. */
    fun play(from: Int = 0, onReady: (List<MediaItem>) -> Unit, onFailure: (String) -> Unit, wanted: () -> Boolean = { true }) {
        lateinit var reader: ListReader
        // Another order can be chosen while this waits; the title pressed is still the one meant. Zero is the list's start.
        val pressed = state.value.items.getOrNull(from)?.id?.takeIf { from > 0 }
        start("play", onReady, onFailure, wanted, rest = { first ->
            // The first titles are playing; the list goes on past them, however long a show inside it is.
            goOn(reader, first)
        }) {
            if (!readWhole()) return@start null
            val items = state.value.items
            val place = if (pressed == null || items.getOrNull(from)?.id == pressed) from else items.indexOfFirst { it.id == pressed }
            // The title pressed has left the list: no other plays in its place.
            if (place < 0) return@start null
            reader = listReader(items.drop(place))
            val first = listQueue(reader.read(QUEUE_LIMIT))
            // Another title than the one chosen never starts in place of one the server couldn't give.
            if (reader.failed) null else first
        }
    }

    /** Reads the rest of a list being played. A server away for a moment is asked again, from where the reading stopped. */
    private suspend fun goOn(reader: ListReader, first: List<MediaItem>) {
        var had = 0
        var tries = 0
        PlayingLists.grow(first, first, more = !reader.finished)
        while (true) {
            val all = reader.read(LIST_LONGEST)
            PlayingLists.grow(first, listQueue(all, limit = LIST_LONGEST), more = reader.stalled)
            if (!reader.stalled) return
            if (all.size > had) tries = 0
            had = all.size
            delay(LIST_PAUSES.getOrNull(tries++) ?: return PlayingLists.cutShort(first))
        }
    }

    fun shuffle(onReady: (List<MediaItem>) -> Unit, onFailure: (String) -> Unit, wanted: () -> Boolean = { true }) =
        start("shuffle", onReady, onFailure, wanted) {
            val scope = collectionPlayScope(original.type, original.collectionType)
            if (scope == null) {
                if (readWhole()) listQueue(state.value.items.shuffled()) else null
            } else {
                // A collection's shows are many episodes the page hasn't read, so the server picks among all of them.
                val picked = session.call(account) {
                    items(account, BrowseQuery(original.id, scope.includeItemTypes, scope.recursive, sortBy = "Random", limit = LIST_PAGE))
                }
                (picked as? ClientResult.Success)?.value?.let { listQueue(it.items) }
            }
        }

    private fun start(
        what: String,
        onReady: (List<MediaItem>) -> Unit,
        onFailure: (String) -> Unit,
        /** False once the viewer has gone to another page: then nothing opens, nothing is said, and the rest isn't read. */
        wanted: () -> Boolean,
        rest: suspend (List<MediaItem>) -> Unit = {},
        /** Null when the server couldn't say what plays. */
        titles: suspend () -> List<MediaItem>?
    ) {
        if (starting?.isActive == true) return
        growing?.cancel()
        starting = viewModelScope.launch {
            mutableState.update { it.copy(starting = what) }
            try {
                // Pressed before the whole list was read: it plays as the page shows it, so wait for the rest.
                settle()
                val queue = titles()
                when {
                    !wanted() -> Unit
                    queue == null -> onFailure(LIST_START_FAILED)
                    queue.isEmpty() -> onFailure(LIST_NOTHING)
                    else -> {
                        onReady(queue)
                        growing = viewModelScope.launch { rest(queue) }
                    }
                }
            } finally {
                mutableState.update { it.copy(starting = null) }
            }
        }
    }

    /** The parts of a show, season or collection inside this list, in the order they play. */
    private fun listReader(titles: List<MediaItem>) = ListReader(titles) { title, offset ->
        val shows = title.type in setOf("Series", "Season")
        val query = BrowseQuery(
            title.id,
            if (shows) "Episode" else "Movie,Episode,Video",
            recursive = true,
            sortBy = if (shows) "ParentIndexNumber,IndexNumber,SortName" else "",
            startIndex = offset,
            limit = LIST_PAGE
        )
        (session.call(account) { items(account, query) } as? ClientResult.Success)?.value
    }

    private companion object {
        const val LIST_PAGE = 200
        const val LIST_MOST = 2_000

        /** Before each new try at a part of a list the server couldn't give while it plays. */
        val LIST_PAUSES = listOf(3_000L, 10_000L, 30_000L, 60_000L)

        /** Months of watching; only so that a broken answer can't be read for ever. */
        const val LIST_LONGEST = 10_000
    }
}
