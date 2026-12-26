/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ItemUserData(
    @SerialName("PlaybackPositionTicks") val playbackPositionTicks: Long = 0,
    @SerialName("Played") val played: Boolean = false,
    @SerialName("IsFavorite") val isFavorite: Boolean = false,
    @SerialName("PlayCount") val playCount: Int = 0,
    @SerialName("UnplayedItemCount") val unplayedItemCount: Int? = null,
    @SerialName("PlayedPercentage") val playedPercentage: Double? = null,
    /** When this user last played the item; PLAY-31 reads it to find a series' latest choice. */
    @SerialName("LastPlayedDate") val lastPlayedDate: String? = null,
    /** The server's own rating by this user: liked, disliked, or neither. */
    @SerialName("Likes") val likes: Boolean? = null
)

/** A person's credit on an item; Type describes the credit, not the navigable item type. */
@Serializable
data class MediaPerson(
    @SerialName("Id") val id: String = "",
    @SerialName("Name") @Serializable(with = ServerTextSerializer::class) val name: String = tr("Unknown person"),
    @SerialName("Role") @Serializable(with = OptionalServerTextSerializer::class) val role: String? = null,
    @SerialName("Type") val type: String? = null,
    @SerialName("PrimaryImageTag") val primaryImageTag: String? = null
)

/** A name with the server's item identity, as album artist and artist credits arrive. */
@Serializable
data class NamedItem(@SerialName("Id") val id: String = "", @SerialName("Name") val name: String = "")

@Serializable
data class MediaItem(
    @SerialName("Id") val id: String,
    @SerialName("Name") @Serializable(with = ServerTextSerializer::class) val name: String = tr("Untitled"),
    @SerialName("Type") val type: String = "",
    @SerialName("CollectionType") val collectionType: String? = null,
    @SerialName("IsFolder") val isFolder: Boolean = false,
    @SerialName("ChildCount") val childCount: Int? = null,
    @SerialName("MediaSourceCount") val mediaSourceCount: Int? = null,
    @SerialName("RecursiveItemCount") val recursiveItemCount: Int? = null,
    @SerialName("Overview") @Serializable(with = OptionalServerTextSerializer::class) val overview: String? = null,
    /** Present on the single-item detail read; the first non-blank one is the Detail tagline (CAT-05a). */
    @SerialName("Taglines") @Serializable(with = ServerTextListSerializer::class) val taglines: List<String> = emptyList(),
    @SerialName("ProductionYear") val productionYear: Int? = null,
    @SerialName("OfficialRating") val officialRating: String? = null,
    @SerialName("CommunityRating") val communityRating: Double? = null,
    @SerialName("RunTimeTicks") val runTimeTicks: Long? = null,
    @SerialName("Genres") val genres: List<String> = emptyList(),
    @SerialName("SeriesName") @Serializable(with = OptionalServerTextSerializer::class) val seriesName: String? = null,
    @SerialName("SeriesId") val seriesId: String? = null,
    @SerialName("SeasonId") val seasonId: String? = null,
    @SerialName("IndexNumber") val indexNumber: Int? = null,
    @SerialName("IndexNumberEnd") val indexNumberEnd: Int? = null,
    @SerialName("ParentIndexNumber") val parentIndexNumber: Int? = null,
    @SerialName("ImageTags") val imageTags: Map<String, String> = emptyMap(),
    @SerialName("BackdropImageTags") val backdropImageTags: List<String> = emptyList(),
    @SerialName("ParentBackdropItemId") val parentBackdropItemId: String? = null,
    @SerialName("ParentBackdropImageTags") val parentBackdropImageTags: List<String> = emptyList(),
    @SerialName("SeriesPrimaryImageTag") val seriesPrimaryImageTag: String? = null,
    @SerialName("ParentThumbItemId") val parentThumbItemId: String? = null,
    @SerialName("ParentThumbImageTag") val parentThumbImageTag: String? = null,
    /** An episode's or season's series logo (HOME-20); the item's own logo is in [imageTags]["Logo"]. */
    @SerialName("ParentLogoItemId") val parentLogoItemId: String? = null,
    @SerialName("ParentLogoImageTag") val parentLogoImageTag: String? = null,
    /** Image type to tag to BlurHash, sent by default on item reads; drawn while the image loads (HOME-23). */
    @SerialName("ImageBlurHashes") val imageBlurHashes: Map<String, Map<String, String>> = emptyMap(),
    @SerialName("Chapters") val chapters: List<Chapter> = emptyList(),
    @SerialName("Trickplay") val trickplay: Map<String, Map<String, TrickplayInfo>> = emptyMap(),
    @SerialName("People") val people: List<MediaPerson> = emptyList(),
    @SerialName("UserData") val userData: ItemUserData = ItemUserData(),
    @SerialName("SortName") val sortName: String? = null,
    @SerialName("MediaType") val mediaType: String? = null,
    @SerialName("LocationType") val locationType: String? = null,
    @SerialName("Album") val album: String? = null,
    @SerialName("AlbumId") val albumId: String? = null,
    @SerialName("AlbumPrimaryImageTag") val albumPrimaryImageTag: String? = null,
    @SerialName("AlbumArtist") val albumArtist: String? = null,
    @SerialName("AlbumArtists") val albumArtists: List<NamedItem> = emptyList(),
    @SerialName("ArtistItems") val artistItems: List<NamedItem> = emptyList(),
    @SerialName("PlaylistItemId") val playlistItemId: String? = null,
    @SerialName("HasLyrics") val hasLyrics: Boolean? = null,
    @SerialName("CanDownload") val canDownload: Boolean? = null,
    @SerialName("CanDelete") val canDelete: Boolean? = null,
    @SerialName("IsInProgress") val isInProgress: Boolean = false,
    /** What is recording this. The server names a running recording's channel only there. */
    @SerialName("TimerId") val timerId: String? = null,
    @SerialName("Status") val recordingStatus: String? = null,
    @SerialName("PremiereDate") val premiereDate: String? = null,
    @SerialName("EpisodeTitle") val episodeTitle: String? = null,
    @SerialName("StartDate") val recordingStartDate: String? = null,
    @SerialName("EndDate") val recordingEndDate: String? = null,
    @SerialName("CompletionPercentage") val recordingCompletionPercentage: Double? = null,
    @SerialName("MediaStreams") val mediaStreams: List<app.pictureshow.core.playback.MediaStream> = emptyList(),
    /** Present on the single-item detail read; catalog lists don't request it. Feeds [mediaBadges]. */
    @SerialName("MediaSources") val mediaSources: List<app.pictureshow.core.playback.MediaSourceInfo> = emptyList(),
    @SerialName("ParentId") val parentId: String? = null,
    @SerialName("ProviderIds") val providerIds: Map<String, String> = emptyMap(),
    /** Set on special features and local trailers: what kind of extra this is (CAT-31). */
    @SerialName("ExtraType") val extraType: String? = null,
    /** Present on the single-item detail read (CAT-30). */
    @SerialName("RemoteTrailers") val remoteTrailers: List<RemoteTrailer> = emptyList(),
    /** A series' network or a film's studios, on the single-item detail read (CAT-06a). */
    @SerialName("Studios") val studios: List<NamedItem> = emptyList(),
    /** A person's birthplace, on the single-item detail read (CAT-17a). */
    @SerialName("ProductionLocations") val productionLocations: List<String> = emptyList(),
    /**
     * ACCESS-01: present on single-item detail reads and list queries that request `Settings`. Jellyfin's
     * `CollectionImageProvider` only generates unfiltered child collages for locked BoxSets (`LockData == true`), so
     * BoxSet art is shown only when the server explicitly reports `LockData == false`.
     */
    @SerialName("LockData") val lockData: Boolean? = null
)

/** A title the server sent no name for. */
internal fun isUntitled(name: String): Boolean = name.isBlank() || name == "Untitled" || name == tr("Untitled")

/** Counts are nullable: older/partial responses without cardinality do not establish emptiness. */
val MediaItem.isEmptyContainer: Boolean
    get() {
        val container = isFolder || type in setOf("BoxSet", "Playlist", "Folder", "CollectionFolder", "Series", "Season")
        if (!container || childCount?.let { it > 0 } == true || recursiveItemCount?.let { it > 0 } == true) return false
        return childCount == 0 || recursiveItemCount == 0
    }

/** Jellyfin marks an empty folder played because all of its zero children are played. */
val MediaItem.isWatched: Boolean get() = userData.played && !isEmptyContainer

@Serializable
data class ItemPage(
    @SerialName("Items") val items: List<MediaItem> = emptyList(),
    @SerialName("TotalRecordCount") val totalRecordCount: Int = 0,
    @SerialName("StartIndex") val startIndex: Int = 0
)

data class BrowseQuery(
    val parentId: String,
    val includeItemTypes: String? = null,
    val recursive: Boolean = false,
    val sortBy: String = "SortName",
    val descending: Boolean = false,
    val startIndex: Int = 0,
    val limit: Int = 60,
    val ids: List<String> = emptyList(),
    val filters: LibraryFilters = LibraryFilters(),
    val fields: String? = null
)

@Serializable
data class HomeRow(
    val key: String,
    val title: String,
    val items: List<MediaItem>,
    val library: Boolean = false,
    val wide: Boolean = false,
    /** Item id to the words that replace its "S1 E2" line, e.g. "Next · S1 E2" in the merged row (HOME-12). */
    val captions: Map<String, String> = emptyMap(),
    /** Item id to the library it is in, set only for titles also on Home from another library (HOME-13). */
    val libraryNames: Map<String, String> = emptyMap(),
    /** Item id to the title the hero shows while that card has focus: a face's "In 2046" shows 2046 (HOME-15). */
    val heroItems: Map<String, MediaItem> = emptyMap()
)

/**
 * Server view order is meaningful; unavailable or empty sections do not remove other rows. HOME-27: the Latest rows come
 * before Libraries, so content starts right under the hero (the libraries are also in the TV rail).
 */
fun assembleHome(
    views: List<MediaItem>,
    resume: List<MediaItem>,
    nextUp: List<MediaItem>,
    latest: Map<String, List<MediaItem>>
): List<HomeRow> = buildList {
    if (resume.isNotEmpty()) add(HomeRow("resume", tr("Continue watching"), resume, wide = true))
    if (nextUp.isNotEmpty()) add(HomeRow("nextup", tr("Next up"), nextUp, wide = true))
    views.filter { it.collectionType in listOf("movies", "tvshows") }.forEach { view ->
        val items = latest[view.id].orEmpty()
        if (items.isNotEmpty()) add(HomeRow("latest:${view.id}", tr("Latest in {library}", "library" to view.name), items))
    }
    if (views.isNotEmpty()) add(HomeRow("libraries", tr("Libraries"), views, library = true))
}

fun resumeLabel(ticks: Long): String {
    val seconds = ticks.coerceAtLeast(0) / 10_000_000
    val hours = seconds / 3600
    val minutes = seconds % 3600 / 60
    val remainder = (seconds % 60).toString().padStart(2, '0')
    val time = if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:$remainder" else "$minutes:$remainder"
    return tr("Resume from {time}", "time" to time)
}

/** Unknown or implausible totals are omitted without changing the server's playback timeline. */
fun displayRuntimeMillis(milliseconds: Long): Long? = milliseconds.takeIf { it in 1..86_400_000L }

/** A display safety ceiling, not a correction to the server's playback timeline. */
fun runtimeLabel(ticks: Long?): String {
    // A generous 24-hour display ceiling rejects overflow-derived DVD runtimes. Neither chapters
    // (start positions) nor an EOF playhead after a seek establishes a replacement total. Omit it.
    if (ticks == null || ticks !in 1..864_000_000_000L) return ""
    // Seconds matter on short clips. Round once so 59.99 s becomes 1m and nothing reads 0 s.
    if (ticks < 6_000_000_000L) {
        val seconds = ((ticks + 5_000_000) / 10_000_000).coerceAtLeast(1)
        val minutes = seconds / 60
        val remainder = seconds % 60
        return when {
            // For translators: a length in seconds, as short as it can be.
            minutes == 0L -> tr("{s} s", "s" to seconds)
            remainder == 0L -> hoursMinutes(0, minutes)
            // For translators: a length in minutes and seconds, as short as it can be.
            else -> tr("{m}m {s}s", "m" to minutes, "s" to remainder)
        }
    }
    val minutes = ticks / 600_000_000
    val hours = minutes / 60
    return if (hours > 0) hoursMinutes(hours, minutes % 60, whole = true) else hoursMinutes(0, minutes)
}

/** A length in few letters: "1h 53m", "53m", and "2h", or "2h 0m" when [whole]. */
internal fun hoursMinutes(hours: Long, minutes: Long, whole: Boolean = false): String = when {
    // For translators: a length of time, h for hours, m for minutes and s for seconds, as short as it can be.
    hours == 0L -> tr("{m}m", "m" to minutes)
    // For translators: a length in hours, as short as it can be.
    minutes == 0L && !whole -> tr("{h}h", "h" to hours)
    // For translators: a length in hours and minutes, as short as it can be.
    else -> tr("{h}h {m}m", "h" to hours, "m" to minutes)
}

/**
 * CAT-02b: an episode's one code, "S1 E2", on every card, row, hero and player line. A special is "Special E3". Numbers
 * that are a date in disguise (a season that is a year, or an episode of five digits or more, as date-numbered video
 * libraries get) mean nothing to a viewer, so they give no code. Executed by `browse-cards.json` (`episode-code`).
 */
fun episodeCode(item: MediaItem): String? = episodeCode(item.parentIndexNumber, item.indexNumber)

/** [episodeCode] from the numbers alone, for a line that has no [MediaItem] (a download's saved labels). */
fun episodeCode(season: Int?, episode: Int?): String? {
    if ((season != null && season >= DATED_SEASON) || (episode != null && episode >= DATED_EPISODE)) return null
    return when {
        // For translators: an episode that belongs to no season, such as a Christmas special; E is for episode.
        season == 0 && episode != null -> tr("Special E{episode}", "episode" to episode)
        // For translators: an episode that belongs to no season, such as a Christmas special.
        season == 0 -> tr("Special")
        // For translators: season and episode on a card, as short as it can be.
        season != null && episode != null -> tr("S{season} E{episode}", "season" to season, "episode" to episode)
        // For translators: a season on a card, as short as it can be.
        season != null -> tr("S{season}", "season" to season)
        // For translators: an episode on a card, as short as it can be.
        episode != null -> tr("E{episode}", "episode" to episode)
        else -> null
    }
}

private const val DATED_SEASON = 1900
private const val DATED_EPISODE = 10_000

/** [episodeCode], or "Episode" where a line needs a word (a dated or unnumbered episode). */
// For translators: stands for an episode with no number.
fun episodeLabel(item: MediaItem): String = episodeCode(item) ?: tr("Episode")

/** Fraction in 0..1, with a tick-based fallback when the server omits PlayedPercentage. */
fun progress(item: MediaItem): Float {
    val percentage = item.userData.playedPercentage
    if (percentage != null && percentage.isFinite()) return (percentage / 100).coerceIn(0.0, 1.0).toFloat()
    val duration = item.runTimeTicks ?: return 0f
    if (duration <= 0) return 0f
    return (item.userData.playbackPositionTicks.toDouble() / duration).coerceIn(0.0, 1.0).toFloat()
}

/**
 * Choose fresh, playable detail content. Callers withhold this while dependent reads or reports are pending.
 * An episode the library doesn't have (CAT-21) is never the target: Play starts the first one it has.
 */
fun detailPlayItem(item: MediaItem?, nextUp: List<MediaItem>, episodes: List<MediaItem>): MediaItem? {
    val available = episodes.filterNot { it.isMissing }
    return when (item?.type) {
        "Series" -> nextUp.firstOrNull { !it.isMissing } ?: available.firstOrNull { !it.userData.played } ?: available.firstOrNull()
        "Season" -> seasonPlayItem(nextUp, available)
        "Movie", "Episode", "Video" -> item.takeUnless { it.isMissing }
        else -> null
    }
}

/**
 * CAT-06b: where the viewer is in a season: the episode their show's Play names when it is in this one, else the one they
 * started and watched last, else the first not watched, else the first.
 */
private fun seasonPlayItem(nextUp: List<MediaItem>, available: List<MediaItem>): MediaItem? {
    val next = nextUp.firstOrNull { !it.isMissing }?.id
    return available.firstOrNull { it.id == next }
        ?: available.filter {
            it.userData.playbackPositionTicks > 0 && !it.userData.played
        }.maxByOrNull { it.userData.lastPlayedDate.orEmpty() }
        ?: available.firstOrNull { !it.userData.played }
        ?: available.firstOrNull()
}

/**
 * CAT-21: Jellyfin lists an episode it knows of but has no file for with `LocationType: "Virtual"` (for a viewer's
 * own session, only when their "Display missing episodes" setting is on; an API-key read always gets them). Nothing can play, download or cast it.
 */
val MediaItem.isMissing: Boolean get() = locationType.equals("Virtual", ignoreCase = true)

/**
 * What a missing episode says in place of its play actions (CAT-21): "Not in your library", with its air date when the
 * server knows it ("Aired Mar 4, 2021", or "Airs" for one still to come). [today] is the viewer's local date,
 * `yyyy-MM-dd`. Null for anything the library has.
 */
fun missingItemLabel(item: MediaItem, today: String): String? {
    if (!item.isMissing) return null
    val date = item.premiereDate?.take(10)?.takeIf { Regex("\\d{4}-\\d{2}-\\d{2}").matches(it) }
    val month = date?.substring(5, 7)?.toIntOrNull()?.takeIf { it in 1..12 }
    val day = date?.substring(8, 10)?.toIntOrNull()?.takeIf { it in 1..31 }
    if (date == null || month == null || day == null) return tr("Not in your library")
    val shown = shortDate(date.take(4).toInt(), month, day)
    val airs = if (date > today) tr("Airs {date}", "date" to shown) else tr("Aired {date}", "date" to shown)
    return tr("Not in your library") + " · " + airs
}

/**
 * What a library-like tile with no art shows instead (CAT-20): the kind of media it holds, never an initial.
 * Null for a title, which keeps the title's own fallback. Platforms map each kind to their own icon.
 */
fun catalogPlaceholderKind(item: MediaItem): String? {
    val library = item.type in setOf("CollectionFolder", "UserView") || (item.type == "Folder" && item.collectionType != null)
    return when {
        library -> when (item.collectionType) {
            "movies" -> "movies"
            "tvshows" -> "shows"
            "music" -> "music"
            "musicvideos", "homevideos" -> "videos"
            "photos" -> "photos"
            "books" -> "books"
            "livetv" -> "livetv"
            "playlists" -> "playlists"
            "boxsets" -> "collections"
            else -> "folder"
        }
        item.type == "BoxSet" -> "collections"
        item.type == "Playlist" -> "playlists"
        item.type == "Folder" -> "folder"
        else -> null
    }
}
