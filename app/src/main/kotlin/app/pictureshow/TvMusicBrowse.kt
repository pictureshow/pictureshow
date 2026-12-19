/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientResult
import app.pictureshow.core.MediaItem
import app.pictureshow.core.music.MUSIC_LETTER_BOUNDS
import app.pictureshow.core.music.MUSIC_LETTER_SECTIONS
import app.pictureshow.core.music.MUSIC_PAGE
import app.pictureshow.core.music.MusicLetter
import app.pictureshow.core.music.MusicSection
import app.pictureshow.core.music.MusicService
import app.pictureshow.core.music.musicFavoriteArtistsRequest
import app.pictureshow.core.music.musicLetterRequest
import app.pictureshow.core.music.musicLetters
import app.pictureshow.core.music.musicSectionRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** An order for one tab, with the words the Sort button shows. */
internal data class TvMusicSort(val label: String, val by: String, val descending: Boolean = false) {
    val byName: Boolean get() = this == MusicSortName || this == MusicSortSongName
}

internal val MusicSortName = TvMusicSort("Name", "SortName")

/** A song's sort name begins with its disc and track number, so a list of songs by name has to ask for the name itself. */
internal val MusicSortSongName = TvMusicSort("Name", "Name")
private val SortAdded = TvMusicSort("Newest added", "DateCreated,SortName", descending = true)

internal fun musicSorts(section: MusicSection): List<TvMusicSort> = when (section) {
    MusicSection.ALBUMS -> listOf(
        MusicSortName,
        TvMusicSort("Artist", "AlbumArtist,SortName"),
        SortAdded,
        TvMusicSort("Newest released", "ProductionYear,PremiereDate,SortName", descending = true),
        TvMusicSort("Recently played", "DatePlayed,SortName", descending = true)
    )
    MusicSection.SONGS -> listOf(
        MusicSortSongName,
        TvMusicSort("Artist", "Artist,Album,ParentIndexNumber,IndexNumber"),
        SortAdded,
        TvMusicSort("Most played", "PlayCount,SortName", descending = true)
    )
    MusicSection.ALBUM_ARTISTS, MusicSection.ARTISTS, MusicSection.PLAYLISTS -> listOf(MusicSortName, SortAdded)
    MusicSection.GENRES, MusicSection.FAVORITES -> listOf(MusicSortName)
}

/**
 * One tab of a music library on TV. The whole list has its length from the first answer, and a page is read when its
 * place comes on screen, so a letter or a long press of Down lands anywhere in 3,800 albums without reading the ones between.
 */
internal class TvMusicShelf(val section: MusicSection) {
    val sorts = musicSorts(section)
    var sort by mutableStateOf(sorts.first())
    var total by mutableStateOf<Int?>(null)
    var error by mutableStateOf<ClientError?>(null)
    var letters by mutableStateOf<List<MusicLetter>>(emptyList())
    val rows = mutableStateMapOf<Int, MediaItem>()

    /** Where the viewer was, so a page opened from here comes back to its card. */
    var place by mutableStateOf(-1)

    /** Moves with each new order, so the grid starts over. */
    var order by mutableStateOf(0)
    val reading = mutableMapOf<Int, Job>()
    val done = mutableSetOf<Int>()
    var lettersRead = false
    var pinned: List<MediaItem> = emptyList()
}

internal class TvMusicBrowse(
    private val account: Account,
    private val library: String,
    private val music: MusicService,
    private val accounts: AccountStore,
    private val scope: CoroutineScope
) {
    private val shelves = MusicSection.entries.associateWith(::TvMusicShelf)

    fun shelf(section: MusicSection): TvMusicShelf = shelves.getValue(section)

    /** The places on screen: whichever of their pages aren't here are read, and one beyond. */
    fun show(shelf: TvMusicShelf, first: Int, last: Int) {
        val total = shelf.total
        if (total == null) {
            read(shelf, 0)
            return
        }
        val from = (first.coerceAtLeast(0)) / MUSIC_PAGE
        val to = (last + MUSIC_PAGE / 3).coerceAtMost(total - 1) / MUSIC_PAGE
        // A fast run down the list leaves pages behind that nobody will look at.
        shelf.reading.filterKeys { it !in (from - 1)..(to + 1) }.forEach { (page, job) ->
            job.cancel()
            shelf.reading.remove(page)
        }
        for (page in from..to) read(shelf, page)
    }

    fun retry(shelf: TvMusicShelf, at: Int) {
        shelf.error = null
        show(shelf, at, at)
    }

    fun sort(shelf: TvMusicShelf, sort: TvMusicSort) {
        if (shelf.sort == sort) return
        shelf.reading.values.forEach(Job::cancel)
        shelf.reading.clear()
        shelf.sort = sort
        shelf.rows.clear()
        shelf.done.clear()
        shelf.place = -1
        shelf.error = null
        shelf.order++
        read(shelf, 0)
    }

    private fun read(shelf: TvMusicShelf, page: Int) {
        val start = page * MUSIC_PAGE
        if (shelf.reading[page]?.isActive == true || page in shelf.done || shelf.error != null) return
        if (shelf.total?.let { start >= it } == true) return
        val order = shelf.order
        shelf.reading[page] = scope.launch {
            // Held Down crosses a page in a moment; only one it stops near is worth asking for.
            if (shelf.total != null) delay(PAGE_REST_MILLIS)
            if (shelf.section == MusicSection.FAVORITES && shelf.total == null) {
                shelf.pinned = (music.read(account, accounts, musicFavoriteArtistsRequest(library, limit = 200)) as? ClientResult.Success)
                    ?.value?.items.orEmpty()
            }
            val lead = shelf.pinned.size
            val request = musicSectionRequest(
                shelf.section,
                library,
                shelf.sort.by,
                shelf.sort.descending,
                (start - lead).coerceAtLeast(0),
                MUSIC_PAGE
            )
            when (val answer = music.read(account, accounts, request)) {
                is ClientResult.Failure -> if (order == shelf.order) shelf.error = answer.error
                is ClientResult.Success -> if (order == shelf.order) {
                    val items = answer.value.items
                    shelf.done += page
                    val at = if (start == 0) lead else start
                    if (start == 0) shelf.pinned.forEachIndexed { index, item -> shelf.rows[index] = item }
                    items.forEachIndexed { index, item -> shelf.rows[at + index] = item }
                    // A server that gives no total still shows the page it gave.
                    shelf.total = maxOf(answer.value.totalRecordCount + lead, at + items.size)
                    if (page == 0) readLetters(shelf)
                }
            }
        }
    }

    private fun readLetters(shelf: TvMusicShelf) {
        val total = shelf.total ?: return
        if (shelf.lettersRead || shelf.section !in MUSIC_LETTER_SECTIONS || total < LETTERS_FROM) return
        shelf.lettersRead = true
        scope.launch {
            val few = Semaphore(LETTER_READS)
            val below = MUSIC_LETTER_BOUNDS.map { bound ->
                async {
                    few.withPermit {
                        (music.read(account, accounts, musicLetterRequest(shelf.section, library, bound)) as? ClientResult.Success)
                            ?.value?.totalRecordCount
                    }
                }
            }.awaitAll()
            shelf.letters = if (below.any { it == null }) emptyList() else musicLetters(total, below.filterNotNull())
            if (below.any { it == null }) shelf.lettersRead = false
        }
    }

    /** The songs from [index] on, as they're listed: OK on one song plays through the list from there. */
    fun songsFrom(shelf: TvMusicShelf, index: Int, onReady: (List<MediaItem>) -> Unit, onFailed: (String) -> Unit) {
        scope.launch {
            val request = musicSectionRequest(shelf.section, library, shelf.sort.by, shelf.sort.descending, index, SONGS_QUEUED)
            when (val answer = music.read(account, accounts, request)) {
                is ClientResult.Failure -> onFailed(answer.error.message)
                is ClientResult.Success -> onReady(answer.value.items)
            }
        }
    }
}

private const val PAGE_REST_MILLIS = 90L
private const val LETTER_READS = 4

/** Fewer than this is a few rows: letters beside it would be longer than the list. */
private const val LETTERS_FROM = 60
private const val SONGS_QUEUED = 200
