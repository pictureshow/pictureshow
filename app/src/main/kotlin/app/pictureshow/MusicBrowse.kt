/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientResult
import app.pictureshow.core.JUMP_LETTERS
import app.pictureshow.core.LETTER_RAIL_MIN_TITLES
import app.pictureshow.core.MediaItem
import app.pictureshow.core.music.MUSIC_PAGE
import app.pictureshow.core.music.MusicFilter
import app.pictureshow.core.music.MusicRequest
import app.pictureshow.core.music.MusicSection
import app.pictureshow.core.music.MusicService
import app.pictureshow.core.music.MusicSort
import app.pictureshow.core.music.musicBrowseRequest
import app.pictureshow.core.music.musicHasLetters
import app.pictureshow.core.music.musicLetterRequest
import app.pictureshow.core.music.musicLetterStarts
import app.pictureshow.core.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The tabs of a phone's music library, in their order. Favorites is a filter on each, not a tab of its own. */
internal enum class MusicTab(val section: MusicSection?) {
    FOR_YOU(null),
    ALBUMS(MusicSection.ALBUMS),
    ARTISTS(MusicSection.ALBUM_ARTISTS),
    SONGS(MusicSection.SONGS),
    PLAYLISTS(MusicSection.PLAYLISTS),
    GENRES(MusicSection.GENRES);

    val title: String get() = when (this) {
        FOR_YOU -> tr("For you")
        ALBUMS -> tr("Albums")
        ARTISTS -> tr("Artists")
        SONGS -> tr("Songs")
        PLAYLISTS -> tr("Playlists")
        GENRES -> tr("Genres")
    }
}

internal data class MusicShelfState(
    val section: MusicSection,
    val sort: MusicSort = MusicSort.TITLE,
    val filter: MusicFilter = MusicFilter(),
    /** Every title in the list, known from the first answer; null until then. */
    val total: Int? = null,
    val pages: Map<Int, List<MediaItem>> = emptyMap(),
    /** Where each letter starts, once counted. */
    val letters: Map<String, Int> = emptyMap(),
    val error: ClientError? = null,
    /** Moves when the list is a different one, so the screen goes back to its top. */
    val generation: Int = 0
) {
    fun item(index: Int): MediaItem? = pages[index / MUSIC_PAGE]?.getOrNull(index % MUSIC_PAGE)

    /** The strip's room is kept from the first answer, so letters arriving move nothing. */
    val hasRail: Boolean get() = musicHasLetters(section, sort) && (total ?: 0) >= LETTER_RAIL_MIN_TITLES
}

/**
 * One list of a music library, of any length, open at any place. The whole length is there from the first answer, so a
 * letter moves the list at once and only the covers on screen are read (MUS-01). Pages are kept by position and the
 * list is drawn by position: a library that changes mid-scroll can repeat a row, never lose the viewer's place.
 */
internal class MusicShelf(
    section: MusicSection,
    private val library: String,
    private val scope: CoroutineScope,
    private val read: suspend (MusicRequest) -> ClientResult<app.pictureshow.core.ItemPage>
) {
    private val mutable = MutableStateFlow(MusicShelfState(section))
    val state: StateFlow<MusicShelfState> = mutable.asStateFlow()
    private val loading = mutableMapOf<Int, Job>()
    private var letters: Job? = null
    private var wanted: Job? = null

    /** The rows on screen. What a fling only passes is never asked for. */
    fun show(first: Int, last: Int) {
        wanted?.cancel()
        wanted = scope.launch {
            val now = state.value
            val from = (first / MUSIC_PAGE).coerceAtLeast(0)
            val to = last.coerceAtLeast(0) / MUSIC_PAGE
            if ((from..to).any { it !in now.pages } && now.total != null) delay(SETTLE_MILLIS)
            (from..to).forEach(::load)
            // The next screen's worth, once this one is in hand.
            (from..to).mapNotNull(loading::get).forEach { it.join() }
            load((last + MUSIC_PAGE / 2) / MUSIC_PAGE)
            if (from > 0) load((first - MUSIC_PAGE / 2).coerceAtLeast(0) / MUSIC_PAGE)
        }
    }

    fun start() = load(0)

    fun retry() {
        mutable.update { it.copy(error = null) }
        load(0)
    }

    fun sort(sort: MusicSort) = change(sort, state.value.filter, state.value.section)

    fun filter(filter: MusicFilter, section: MusicSection = state.value.section) = change(state.value.sort, filter, section)

    private fun change(sort: MusicSort, filter: MusicFilter, section: MusicSection) {
        val now = state.value
        if (now.sort == sort && now.filter == filter && now.section == section) return
        wanted?.cancel()
        letters?.cancel()
        letters = null
        loading.values.forEach(Job::cancel)
        loading.clear()
        mutable.value = MusicShelfState(section, sort, filter, generation = now.generation + 1)
        load(0)
    }

    private fun load(page: Int) {
        val before = state.value
        if (page in before.pages || loading[page]?.isActive == true) return
        before.total?.let { if (page > 0 && page * MUSIC_PAGE >= it) return }
        loading[page] = scope.launch {
            val request = musicBrowseRequest(before.section, library, before.sort, before.filter, page * MUSIC_PAGE)
            val answer = read(request)
            if (state.value.generation != before.generation) return@launch
            when (answer) {
                is ClientResult.Failure -> mutable.update { it.copy(error = answer.error) }
                is ClientResult.Success -> {
                    mutable.update {
                        it.copy(
                            total = answer.value.totalRecordCount,
                            pages = it.pages + (page to answer.value.items),
                            error = null
                        )
                    }
                    countLetters()
                }
            }
        }
    }

    /** Once per list, after its first answer. A failed count leaves the strip out; the next page that lands asks again. */
    private fun countLetters() {
        val now = state.value
        if (!now.hasRail || now.letters.isNotEmpty() || letters?.isActive == true) return
        letters = scope.launch {
            val counts = coroutineScope {
                JUMP_LETTERS.drop(1).map { letter ->
                    async { read(musicLetterRequest(now.section, library, now.filter, letter)) }
                }.awaitAll()
            }.map { (it as? ClientResult.Success)?.value?.totalRecordCount ?: return@launch }
            if (state.value.generation != now.generation) return@launch
            mutable.update { it.copy(letters = musicLetterStarts(counts, it.total ?: 0)) }
        }
    }

    private companion object {
        const val SETTLE_MILLIS = 90L
    }
}

internal data class MusicFound(
    val query: String = "",
    val loading: Boolean = false,
    val artists: List<MediaItem> = emptyList(),
    val albums: List<MediaItem> = emptyList(),
    val songs: List<MediaItem> = emptyList(),
    val error: ClientError? = null
) {
    val none: Boolean get() = artists.isEmpty() && albums.isEmpty() && songs.isEmpty()
}

/** A phone's music library: its lists, each kept as it was left, and a search of this library alone. */
internal class MusicBrowse(
    account: Account,
    private val library: String,
    private val music: MusicService,
    private val accounts: AccountStore,
    private val scope: CoroutineScope
) {
    private val read: suspend (MusicRequest) -> ClientResult<app.pictureshow.core.ItemPage> = { music.read(account, accounts, it) }
    private val shelves = mutableMapOf<MusicTab, MusicShelf>()
    var tab: MusicTab = MusicTab.ALBUMS

    fun shelf(tab: MusicTab): MusicShelf = shelves.getOrPut(tab) {
        MusicShelf(requireNotNull(tab.section), library, scope, read).also { it.start() }
    }

    private val mutableFound = MutableStateFlow(MusicFound())
    val found: StateFlow<MusicFound> = mutableFound.asStateFlow()
    private var searching: Job? = null

    fun search(text: String) {
        searching?.cancel()
        val query = text.trim()
        if (query.isEmpty()) {
            mutableFound.value = MusicFound()
            return
        }
        // What was found stays up while the next letters are typed, so the list doesn't blink.
        mutableFound.update { it.copy(query = query, loading = true, error = null) }
        searching = scope.launch {
            delay(TYPING_MILLIS)
            val answers = coroutineScope {
                listOf(MusicSection.ALBUM_ARTISTS to 12, MusicSection.ALBUMS to 12, MusicSection.SONGS to 40).map { (section, limit) ->
                    async {
                        val request = musicBrowseRequest(section, library, limit = limit)
                        read(request.copy(parameters = request.parameters + ("searchTerm" to query)))
                    }
                }.awaitAll()
            }
            fun items(at: Int) = (answers[at] as? ClientResult.Success)?.value?.items.orEmpty()
            mutableFound.value = MusicFound(
                query,
                false,
                items(0),
                items(1),
                items(2),
                answers.filterIsInstance<ClientResult.Failure>().firstOrNull()?.error
            )
        }
    }

    private companion object {
        const val TYPING_MILLIS = 250L
    }
}
