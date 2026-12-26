/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.LibraryFilters
import app.pictureshow.core.LibraryTab
import app.pictureshow.core.MediaItem
import app.pictureshow.core.constraintKeys
import app.pictureshow.core.constraintLabel
import app.pictureshow.core.filteredEmptyLabel
import java.text.NumberFormat
import java.util.Locale

internal fun communityRatingLabel(rating: Double, locale: Locale = Locale.getDefault()): String {
    val formatter = NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = 1
        maximumFractionDigits = 1
        isGroupingUsed = false
    }
    return "★ ${formatter.format(rating)}"
}

/**
 * A grid's count, the same on TV and touch: "titles" for a library or collection of films and shows, "items" only where
 * the list mixes kinds (folders, a playlist, photos and home videos). A page of genres, collections or playlists ([kind] is the
 * library's tab) counts those.
 */
internal fun itemCountLabel(total: Int, parent: MediaItem? = null, shown: String = total.toString(), kind: LibraryTab? = null): String {
    val mixed = parent != null &&
        (
            parent.collectionType in setOf("photos", "homevideos", "folders") ||
                parent.type in setOf("Folder", "Playlist", "PhotoAlbum")
            )
    val noun = when {
        kind == LibraryTab.GENRES -> "genre"
        kind == LibraryTab.COLLECTIONS || parent?.collectionType == "boxsets" -> "collection"
        parent?.collectionType == "playlists" -> "playlist"
        mixed -> "item"
        else -> "title"
    }
    return if (total == 1) "1 $noun" else "$shown ${noun}s"
}

internal fun emptyGridLabel(parent: MediaItem, filters: LibraryFilters = LibraryFilters()): String = if (filters.active) {
    filteredEmptyLabel(parent.collectionType)
} else {
    when (parent.type) {
        "CollectionFolder", "UserView" -> "This library is empty. Items appear here when your server adds them."
        "BoxSet" -> "This collection is empty."
        "Playlist" -> "This playlist is empty."
        "Folder" -> "This folder is empty."
        else -> "Nothing here yet."
    }
}

/** The picture over [emptyGridLabel]; the names [tvIcon] knows. */
internal fun emptyGridIcon(parent: MediaItem): String = when {
    parent.type == "Playlist" -> "playlist"
    parent.type == "BoxSet" -> "collection"
    parent.collectionType == "movies" -> "movies"
    parent.collectionType == "tvshows" -> "shows"
    parent.collectionType == "music" -> "music"
    else -> "libraries"
}

internal fun filterChipLabel(filters: LibraryFilters): String = filters.constraintKeys().size.let {
    if (it ==
        0
    ) {
        "Filter"
    } else {
        "Filter ($it)"
    }
}

/** What is filtered, in the library's own strip: the first two choices by name, then how many more. */
internal fun filterSummary(filters: LibraryFilters): String? {
    val keys = filters.constraintKeys()
    if (keys.isEmpty()) return null
    val named = keys.take(2).joinToString(" · ") { filters.constraintLabel(it) }
    return if (keys.size > 2) "$named +${keys.size - 2}" else named
}

internal fun filterConstraintLabel(filters: LibraryFilters, key: String): String = filters.constraintLabel(key)
