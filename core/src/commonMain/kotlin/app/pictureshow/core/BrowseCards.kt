/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import app.pictureshow.core.music.MusicRequest

/** CAT-02a: the one corner mark a poster carries. Executed by `browse-cards.json` (`card-badge`). */
sealed interface CardBadge {
    /** Every episode or the title itself is played. */
    data object Watched : CardBadge

    /** A series, season or folder with episodes left; [label] is the count, "999+" past three digits. */
    data class Unplayed(override val label: String) : Counted

    /** A collection: how many titles its page holds. */
    data class Titles(override val label: String) : Counted

    /** A badge that is a number. */
    sealed interface Counted : CardBadge {
        val label: String
    }
}

/**
 * Watched wins over a count, an empty container wears nothing (its played flag is vacuous), and an unknown or zero count
 * says nothing rather than "0".
 */
fun cardBadge(item: MediaItem): CardBadge? {
    if (item.isEmptyContainer) return null
    if (item.isWatched) return CardBadge.Watched
    // The server's unplayed count for a collection counts every episode of the shows in it, which its page doesn't.
    if (item.type == "BoxSet") return item.childCount?.takeIf { it > 0 }?.let { CardBadge.Titles(if (it > 999) "999+" else "$it") }
    val count = item.userData.unplayedItemCount ?: return null
    return if (count > 0) CardBadge.Unplayed(if (count > 999) "999+" else count.toString()) else null
}

/**
 * CAT-02a: the progress line under a poster, as a 0..1 fraction, or null for none. [override] is a caller's own fraction
 * (a recording's completion), which shows even on a watched title.
 */
fun cardProgress(item: MediaItem, override: Float? = null): Float? {
    if (item.isEmptyContainer) return null
    val fraction = (override ?: progress(item)).coerceIn(0f, 1f)
    if (fraction <= 0f) return null
    if (override == null && item.isWatched) return null
    return fraction
}

/**
 * CAT-02a: the quiet line under a card's title when the caller has none of its own: an episode's series, number (a dated
 * episode's air date) and length; a movie's or video's year and how many versions there are; a show's years; nothing for anything else, a collection included.
 */
fun cardCaption(item: MediaItem): String? = when (item.type) {
    "Episode" -> listOfNotNull(episodeMarker(item), item.seriesName, runtimeLabel(item.runTimeTicks).takeIf(String::isNotBlank))
        .joinToString(" · ")
    "Series" -> seriesYears(item)
    // A collection's year is its oldest film's, which says nothing about the collection (design review, Round 4).
    "Movie", "Video", "MusicVideo", "Trailer" ->
        listOfNotNull(item.productionYear?.toString(), versionsLabel(item)).joinToString(" · ").ifEmpty { null }
    else -> null
}

/** CAT-02a: "2 versions" where the server keeps a title in more than one, so the choice is known before its page opens. */
fun versionsLabel(item: MediaItem): String? = item.mediaSourceCount?.takeIf { it > 1 && item.type != "Episode" }?.let {
    // For translators: a film kept in more than one version, in 1080p and in 4K for example. Stands after its year.
    trn(it, "{n} version", "{n} versions")
}

/** BROWSE-08: the tabs across the top of a library's page. */
enum class LibraryTab {
    RECOMMENDED,
    LIBRARY,
    COLLECTIONS,
    GENRES;

    val label: String
        get() = when (this) {
            RECOMMENDED -> tr("Recommended")
            // For translators: a library's tab that holds everything in it.
            LIBRARY -> tr("Library")
            COLLECTIONS -> tr("Collections")
            GENRES -> tr("Genres")
        }
}

/**
 * BROWSE-08: Movies and Shows libraries get tabs: Recommended and Library always lead, and Collections and Genres
 * follow once the server has said it holds some (a count still loading or a failed read shows no tab that might open
 * empty). Any other library has no tabs.
 */
fun libraryTabs(collectionType: String?, collections: Int?, genres: Int?): List<LibraryTab> {
    if (collectionType !in setOf("movies", "tvshows")) return emptyList()
    return buildList {
        add(LibraryTab.RECOMMENDED)
        add(LibraryTab.LIBRARY)
        if ((collections ?: 0) > 0) add(LibraryTab.COLLECTIONS)
        if ((genres ?: 0) > 0) add(LibraryTab.GENRES)
    }
}

/**
 * Distinct rail icon kind per library type (View 03). Online-video / YouTube libraries configured as `tvshows` on a
 * server still get the play-square `"videos"` icon so YouTube and TV Shows never share one monitor mark.
 */
fun libraryRailIconKind(collectionType: String?, name: String? = null): String {
    val loweredName = name?.trim()?.lowercase().orEmpty()
    if (loweredName.contains("youtube")) return "videos"
    return when (collectionType?.lowercase()) {
        "movies" -> "movies"
        "tvshows" -> "shows"
        "music" -> "music"
        "homevideos", "musicvideos" -> "videos"
        "boxsets" -> "collection"
        "playlists" -> "playlist"
        "photos" -> "photos"
        "books" -> "books"
        "livetv" -> "live-tv"
        else -> "folder"
    }
}

/**
 * BROWSE-08: the count a tab passes to [libraryTabs]. Once a read of the tab has found something ([heldAny]) the tab
 * stays, through a sort, a filter that matches nothing or a failed reload, so the viewer can clear or retry it where it
 * is; before that, only a [settled] read (finished, no error) counts.
 */
fun libraryTabCount(heldAny: Boolean, total: Int, settled: Boolean): Int? = if (heldAny) {
    total.coerceAtLeast(1)
} else {
    total.takeIf { settled }
}

/**
 * BROWSE-05: the letter rail shows only under Title sort (either direction), only when the titles fall under at least
 * two entries, and only when there are at least [LETTER_RAIL_MIN_TITLES] titles ([total], when known): a short grid fits
 * on a screen or two and the rail would be 27 letters beside a dozen cards. [available] is `letterJump(names, "").available`.
 */
fun letterRailShown(sortBy: String, available: List<String>, total: Int? = null): Boolean =
    sortBy == "SortName" && available.size >= 2 && (total == null || total >= LETTER_RAIL_MIN_TITLES)

/** BROWSE-05: below this many titles a grid has no letter rail (judgement r6 item 9). */
const val LETTER_RAIL_MIN_TITLES = 30

/**
 * CAT-02c: the trickplay tile at a title's resume point, for Continue watching cards and the Season strip.
 * Null when the title has no resume position, is watched, has no trickplay metadata, or has ambiguous
 * multi-version trickplay without a key matching [MediaItem.id]. Executed by `browse-cards.json` (`resume-trickplay`).
 */
data class ResumeTrickplayTarget(val sourceId: String, val tile: TrickplayTile, val positionMs: Long)

fun resumeTrickplayTarget(item: MediaItem, preferredWidth: Int = 320): ResumeTrickplayTarget? {
    if (item.isEmptyContainer || item.isWatched) return null
    val positionMs = item.userData.playbackPositionTicks / 10_000L
    if (positionMs <= 0L) return null
    val sourceId = item.trickplay.keys.firstOrNull { it == item.id }
        ?: item.trickplay.keys.singleOrNull()
        ?: return null
    val info = chooseTrickplay(item, sourceId, preferredWidth) ?: return null
    val tile = trickplayTile(info, positionMs) ?: return null
    return ResumeTrickplayTarget(sourceId, tile, positionMs)
}

/**
 * BROWSE-09: the art a playlist's card is drawn from: the poster art of its first entries, the first four distinct
 * pictures (five episodes of one show give one tile, not five copies). One picture fills the tile, two or three split
 * it, four make a 2x2 grid; none leaves the neutral surface. The entries come from the viewer's own read of the
 * playlist, so the collage holds only titles this viewer may see; the server's own Primary for a playlist is usually
 * its generated collage of every entry and stays withheld ([artworkWithheld], ACCESS-01). Executed by
 * `browse-cards.json` (`playlist-collage`).
 */
fun playlistCollage(children: List<MediaItem>): List<ImageRef> =
    children.asSequence().mapNotNull(::collageArt).distinct().take(PLAYLIST_COLLAGE_TILES).toList()

/**
 * An entry's poster for a collage tile: an episode shows its show's poster (its own art is a wide still). An entry whose
 * own art is withheld (a nested playlist or folder, ACCESS-01) gives no tile: its server picture is built from entries
 * this viewer may not see.
 */
private fun collageArt(item: MediaItem): ImageRef? {
    if (artworkWithheld(item)) return null
    val series = item.seriesId
    val seriesTag = item.seriesPrimaryImageTag?.takeIf(String::isNotBlank)
    if (item.type == "Episode" && series != null && seriesTag != null) return ImageRef(series, "Primary", seriesTag)
    return cardImage(item, wide = false)
}

/** Whether [item]'s card is composed from its entries ([playlistCollage]): every playlist, whatever the server's Primary. */
fun playlistNeedsCollage(item: MediaItem): Boolean = item.type == "Playlist" && artworkWithheld(item)

const val PLAYLIST_COLLAGE_TILES = 4

/**
 * The read a playlist card's collage comes from: its first [PLAYLIST_COLLAGE_READ] entries with only what [collageArt]
 * needs (image tags come with every item), no media sources, people or user data (review-f1 #6).
 */
fun playlistCollageRequest(playlist: String): MusicRequest = MusicRequest(
    "Playlists/$playlist/Items",
    mapOf(
        "startIndex" to "0",
        "limit" to PLAYLIST_COLLAGE_READ.toString(),
        "fields" to "PrimaryImageAspectRatio",
        "enableImageTypes" to "Primary,Backdrop,Thumb",
        "imageTypeLimit" to "1",
        "enableUserData" to "false",
        "enableTotalRecordCount" to "false"
    )
)

/** How many entries to read for a collage: enough to find four distinct pictures in a playlist of one show's episodes. */
const val PLAYLIST_COLLAGE_READ = 24

/**
 * CAT-20: the read a library's tile takes its picture from: the library's newest titles, as this viewer. The server's own
 * picture of a library is withheld ([artworkWithheld], ACCESS-01: it can be built from titles this viewer may not see).
 * Null for a library whose tile keeps its icon (playlists, photos, Live TV) and for anything that isn't a library.
 */
fun libraryArtQuery(library: MediaItem): BrowseQuery? {
    if (library.type !in setOf("CollectionFolder", "UserView")) return null
    val (types, sort) = when (library.collectionType?.takeIf(String::isNotBlank)) {
        "movies" -> "Movie" to "DateCreated"
        // A show counts as new when it last got an episode.
        "tvshows" -> "Series" to "DateLastContentAdded"
        "music" -> "MusicAlbum" to "DateCreated"
        "boxsets" -> "BoxSet" to "DateCreated"
        "homevideos", "musicvideos" -> "Movie,Video,MusicVideo" to "DateCreated"
        "books" -> "Book" to "DateCreated"
        null -> "Movie,Series" to "DateCreated"
        else -> return null
    }
    // The card fields, not a short list of our own: naming fields turns images off in [CatalogService.items].
    return BrowseQuery(library.id, types, recursive = true, sortBy = sort, descending = true, limit = LIBRARY_ART_READ)
}

/**
 * CAT-20: what a library's tile shows, from [titles] (newest first): the first backdrop, which is wide like the tile and
 * carries no lettering of its own; with none (music, books), the first two different covers side by side. Empty keeps the
 * icon. Executed by `browse-cards.json` (`library-art`).
 */
fun libraryArt(titles: List<MediaItem>): List<ImageRef> {
    val shown = titles.filterNot(::artworkWithheld)
    shown.firstNotNullOfOrNull { title ->
        title.backdropImageTags.firstOrNull()?.takeIf(String::isNotBlank)?.let { ImageRef(title.id, "Backdrop", it) }
    }?.let { return listOf(it) }
    return shown.mapNotNull { title -> title.imageTags["Primary"]?.takeIf(String::isNotBlank)?.let { ImageRef(title.id, "Primary", it) } }
        .distinctBy { it.tag }.take(2)
}

/** How many of a library's newest titles to read: the newest few can lack a backdrop. */
const val LIBRARY_ART_READ = 12
