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
import app.pictureshow.core.MediaItem
import app.pictureshow.core.QUEUE_LIMIT
import app.pictureshow.core.collectionPlayScope
import app.pictureshow.core.isMissing
import app.pictureshow.core.listPlace
import app.pictureshow.core.listQueue
import app.pictureshow.core.playsInList
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * BROWSE-06: a playlist or collection being played. The player asks it what comes after the title on screen, so the list
 * goes on in its own order instead of on to the next episode of whatever show a title belongs to.
 */
internal class PlayingList(titles: List<MediaItem>, val name: String? = null) {
    /** Grows at its end while a long list is still being read ([grow]). */
    var titles by mutableStateOf(titles)
        private set
    private var ids = titles.map(MediaItem::id)

    /** [all] begins with what is here already; anything else would move the place under the viewer, so it is ignored. */
    fun grow(all: List<MediaItem>) {
        val longer = all.map(MediaItem::id)
        if (longer.size <= ids.size || longer.subList(0, ids.size) != ids) return
        ids = longer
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

    /** The list being played that began as [first] now goes on to [all]. */
    fun grow(first: List<MediaItem>, all: List<MediaItem>) {
        held?.takeIf { it.titles === first }?.grow(all)
    }

    fun find(key: Int): PlayingList? = held?.takeIf { key == newest && key > 0 }
}

/** What the player calls the title coming up: a film after a film isn't an episode. */
internal fun nextTitleWord(next: MediaItem?): String =
    if (next?.type in setOf("Movie", "Video", "MusicVideo")) "Next title" else "Next episode"

/** The show of an episode coming up in a list, where it needn't be the one on screen. */
@Composable
internal fun nextShowName(next: MediaItem): String? =
    next.seriesName?.takeIf { LocalPlayingList.current != null && next.type == "Episode" && it.isNotBlank() }

/** Plays [titles] in order. The first goes on from where the viewer left it, except in a shuffle. */
internal fun listPlayerRoute(titles: List<MediaItem>, shuffled: Boolean = false, name: String? = null): String {
    val first = titles.first()
    return playerRoute(first, !shuffled && resumesOnPress(first)) + "&list=${PlayingLists.hold(PlayingList(titles, name))}"
}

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

/** A playlist's own orders on its page; the first is how its owner made it. */
internal val PLAYLIST_SORTS = listOf(
    "" to "Playlist order",
    "SortName" to "Title",
    "PremiereDate" to "Release date",
    "Runtime" to "Length",
    "DateCreated" to "Date added"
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

    init {
        viewModelScope.launch {
            session.homePreferences.read(account).preferences.libraries[preferenceKey]?.let { saved ->
                mutableState.update { it.copy(sortBy = saved.sortBy, descending = saved.descending) }
            }
            load()
        }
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
            val asked = state.value
            val revision = session.changes.value.revision
            var read = 0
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
                    return@launch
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
                if (!more) break
            }
        }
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
            if (answer is ClientResult.Success) session.changed(before.copy(userData = data))
        }
    }

    /** Everything from [from] (a place in the list as it is shown) to its end; [onNothing] when none of it can play. */
    fun play(from: Int = 0, onReady: (List<MediaItem>) -> Unit, onNothing: () -> Unit) {
        lateinit var reader: ListReader
        start("play", onReady, onNothing, rest = { first ->
            // The first titles are playing; the list goes on past them, however long a show inside it is.
            if (!reader.finished) PlayingLists.grow(first, listQueue(reader.read(LIST_LONGEST), limit = LIST_LONGEST))
        }) {
            reader = ListReader(state.value.items.drop(from))
            listQueue(reader.read(QUEUE_LIMIT))
        }
    }

    fun shuffle(onReady: (List<MediaItem>) -> Unit, onNothing: () -> Unit) = start("shuffle", onReady, onNothing) {
        val scope = collectionPlayScope(original.type, original.collectionType)
        if (scope == null) {
            listQueue(state.value.items.shuffled())
        } else {
            // A collection's shows are many episodes the page hasn't read, so the server picks among all of them.
            val picked = session.call(account) {
                items(account, BrowseQuery(original.id, scope.includeItemTypes, scope.recursive, sortBy = "Random", limit = LIST_PAGE))
            }
            listQueue((picked as? ClientResult.Success)?.value?.items.orEmpty())
        }
    }

    private fun start(
        what: String,
        onReady: (List<MediaItem>) -> Unit,
        onNothing: () -> Unit,
        rest: suspend (List<MediaItem>) -> Unit = {},
        titles: suspend () -> List<MediaItem>
    ) {
        if (starting?.isActive == true) return
        growing?.cancel()
        starting = viewModelScope.launch {
            mutableState.update { it.copy(starting = what) }
            try {
                // Pressed before the whole list was read: it plays as the page shows it, so wait for the rest.
                job?.join()
                val queue = titles()
                if (queue.isEmpty()) {
                    onNothing()
                } else {
                    onReady(queue)
                    growing = viewModelScope.launch { rest(queue) }
                }
            } finally {
                mutableState.update { it.copy(starting = null) }
            }
        }
    }

    /**
     * Reads a list as it plays, a part at a time: a show, season or collection inside it plays as its episodes and titles,
     * in its place, all of them.
     */
    private inner class ListReader(private val titles: List<MediaItem>) {
        private val out = mutableListOf<MediaItem>()
        private var next = 0
        private var offset = 0
        private var specials = emptyList<MediaItem>()
        private var begun = false
        val finished: Boolean get() = next >= titles.size

        /** Everything read so far, once [count] titles that can play are in it or the list has ended. */
        suspend fun read(count: Int): List<MediaItem> {
            while (!finished && out.count { it.playsInList } < count) {
                val title = titles[next]
                if (title.isFolder) {
                    part(title)
                } else {
                    out += title
                    next++
                }
            }
            return out.toList()
        }

        private suspend fun part(title: MediaItem) {
            val shows = title.type in setOf("Series", "Season")
            val query = BrowseQuery(
                title.id,
                if (shows) "Episode" else "Movie,Episode,Video",
                recursive = true,
                sortBy = if (shows) "ParentIndexNumber,IndexNumber,SortName" else "",
                startIndex = offset,
                limit = LIST_PAGE
            )
            val page = (session.call(account) { items(account, query) } as? ClientResult.Success)?.value
            if (page == null && offset > 0) {
                // Lost halfway through a show: ending there is better than jumping over the rest of it.
                next = titles.size
                return
            }
            val found = page?.items.orEmpty()
            offset += found.size
            // Specials would come first, before a show has begun; a show of nothing else still plays them.
            val (early, own) = found.filterNot { it.isMissing }.partition { title.type == "Series" && it.parentIndexNumber == 0 }
            specials = specials + early
            begun = begun || own.isNotEmpty()
            out += own
            if (found.isEmpty() || offset >= (page?.totalRecordCount ?: 0)) {
                if (!begun) out += specials
                next++
                offset = 0
                specials = emptyList()
                begun = false
            }
        }
    }

    private companion object {
        const val LIST_PAGE = 200
        const val LIST_MOST = 2_000

        /** Months of watching; only so that a broken answer can't be read for ever. */
        const val LIST_LONGEST = 10_000
    }
}
