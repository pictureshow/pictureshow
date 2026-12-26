/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.music

import app.pictureshow.core.JUMP_LETTERS
import app.pictureshow.core.tr

/** MUS-01: the orders a music list offers. [by] is the server's own sort, always ending in one that can't tie for long. */
enum class MusicSort(val by: String, val descending: Boolean) {
    TITLE("SortName", false),
    ARTIST("AlbumArtist,SortName", false),
    RELEASED("PremiereDate,ProductionYear,SortName", true),
    ADDED("DateCreated,SortName", true),
    PLAYED("DatePlayed,SortName", true),
    MOST_PLAYED("PlayCount,SortName", true);

    /** What the viewer picks it by. */
    val title: String
        get() = when (this) {
            // For translators: an order for a list, by name.
            TITLE -> tr("A to Z")
            // For translators: an order for a list, by the artist's name.
            ARTIST -> tr("Artist")
            // For translators: an order for a list of albums, newest first.
            RELEASED -> tr("Newest release")
            ADDED -> tr("Recently added")
            PLAYED -> tr("Recently played")
            MOST_PLAYED -> tr("Most played")
        }
}

/** An album is never marked played by the server, so only songs offer the two orders that need it. */
fun musicSorts(section: MusicSection): List<MusicSort> = when (section) {
    MusicSection.ALBUMS -> listOf(MusicSort.TITLE, MusicSort.ARTIST, MusicSort.RELEASED, MusicSort.ADDED)
    MusicSection.SONGS -> listOf(MusicSort.TITLE, MusicSort.ARTIST, MusicSort.ADDED, MusicSort.PLAYED, MusicSort.MOST_PLAYED)
    MusicSection.ARTISTS, MusicSection.ALBUM_ARTISTS, MusicSection.PLAYLISTS -> listOf(MusicSort.TITLE, MusicSort.ADDED)
    else -> listOf(MusicSort.TITLE)
}

data class MusicFilter(
    val favorites: Boolean = false,
    val genreId: String? = null,
    val genre: String? = null,
    /** The first year of ten: 1990 for the nineties. */
    val decade: Int? = null
) {
    val count: Int get() = listOf(favorites, genreId != null, decade != null).count { it }
}

/**
 * MUS-01: one window of a music list, anywhere in it. Songs sort by name, not by SortName: the server writes a song's
 * SortName as its disc and track number, which would list every album's first track before any second one.
 */
fun musicBrowseRequest(
    section: MusicSection,
    library: String,
    sort: MusicSort = MusicSort.TITLE,
    filter: MusicFilter = MusicFilter(),
    start: Int = 0,
    limit: Int = MUSIC_PAGE
): MusicRequest {
    val base = musicSectionRequest(section, library, sort.by, sort.descending, start, limit)
    val order = when {
        section != MusicSection.SONGS -> sort.by
        sort == MusicSort.TITLE -> "Name"
        sort == MusicSort.ARTIST -> "AlbumArtist,Album,$TRACK_ORDER"
        else -> sort.by.replace("SortName", "Name")
    }
    return base.copy(
        parameters = base.parameters + ("sortBy" to order) + buildMap {
            // The artist lists have their own flag; /Items takes it among its filters.
            if (filter.favorites) if (base.path == "Items") put("filters", "IsFavorite") else put("isFavorite", "true")
            filter.genreId?.let { put("genreIds", it) }
            filter.decade?.let { first -> put("years", (first..first + 9).joinToString(",")) }
        }
    )
}

/** The lists whose letters the server can count: their sort name is the name a viewer reads. */
fun musicHasLetters(section: MusicSection, sort: MusicSort): Boolean =
    sort == MusicSort.TITLE && section in setOf(MusicSection.ALBUMS, MusicSection.ALBUM_ARTISTS, MusicSection.ARTISTS)

/**
 * How many of a list come before [letter], which is where that letter starts. Twenty-six counts place every letter of a
 * library of any size, and no list of names is read for them. A row is asked for because the artist lists read a limit
 * of none as no limit.
 */
fun musicLetterRequest(section: MusicSection, library: String, filter: MusicFilter, letter: String): MusicRequest {
    val base = musicBrowseRequest(section, library, MusicSort.TITLE, filter, 0, 1)
    return base.copy(
        parameters = base.parameters +
            mapOf("nameLessThan" to letter.lowercase(), "enableImages" to "false", "enableUserData" to "false", "fields" to "SortName")
    )
}

/** Each letter that has titles and the index of its first one, from how many titles come [before] A to Z. */
fun musicLetterStarts(before: List<Int>, total: Int): Map<String, Int> {
    require(before.size == JUMP_LETTERS.size - 1)
    val starts = listOf(0) + before
    return buildMap {
        JUMP_LETTERS.forEachIndexed { at, letter ->
            val end = starts.getOrElse(at + 1) { total }
            if (starts[at] < end) put(letter, starts[at])
        }
    }
}

/** The letter the title at [index] is filed under. */
fun musicLetterAt(starts: Map<String, Int>, index: Int): String? = starts.entries.lastOrNull { it.value <= index }?.key
