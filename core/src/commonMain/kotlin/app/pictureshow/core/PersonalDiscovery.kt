/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One category returned by Jellyfin's `/Movies/Recommendations` endpoint. */
@Serializable
data class MovieRecommendation(
    @SerialName("Items") val items: List<MediaItem> = emptyList(),
    @SerialName("RecommendationType") val recommendationType: String = "",
    @SerialName("BaselineItemName") val baselineItemName: String? = null,
    @SerialName("CategoryId") val categoryId: String = ""
)

/**
 * HOME-15: optional personalized Home rows, off by default in the Home editor. Each row loads on its own via HOME-14
 * only when the viewer turns it on in Edit Home.
 */
val OPTIONAL_HOME_ROWS: List<Pair<String, String>>
    get() = listOf(
        "personal:because-you-watched" to tr("Because you watched"),
        "personal:top-genres" to tr("Unwatched in your top genres"),
        "personal:continue-series" to tr("Continue this series"),
        "personal:people" to tr("Cast you watch")
    )

val OPTIONAL_HOME_ROW_KEYS: Set<String> = OPTIONAL_HOME_ROWS.map { it.first }.toSet()

/** Built-in rows are visible unless hidden; optional personal rows are off by default until enabled in [HomePreferences.optionalRows]. */
fun isHomeRowVisible(key: String, preferences: HomePreferences): Boolean = if (key in OPTIONAL_HOME_ROW_KEYS) {
    key in preferences.optionalRows && key !in preferences.hidden
} else {
    key !in preferences.hidden
}

/** Toggles a row's visibility in the Home editor, handling both built-in rows and off-by-default optional rows. */
fun toggleHomeRowVisibility(preferences: HomePreferences, key: String): HomePreferences = if (key in OPTIONAL_HOME_ROW_KEYS) {
    if (isHomeRowVisible(key, preferences)) {
        preferences.copy(optionalRows = preferences.optionalRows - key, hidden = preferences.hidden + key)
    } else {
        preferences.copy(optionalRows = preferences.optionalRows + key, hidden = preferences.hidden - key)
    }
} else {
    preferences.copy(hidden = if (key in preferences.hidden) preferences.hidden - key else preferences.hidden + key)
}

/** Human-readable shelf heading for one `/Movies/Recommendations` category. */
fun movieRecommendationTitle(type: String, baselineName: String?): String {
    val baseline = baselineName?.trim().orEmpty()
    if (baseline.isEmpty()) return tr("Recommended for you")
    return when (type) {
        "SimilarToRecentlyPlayed" -> tr("Because you watched {title}", "title" to baseline)
        "SimilarToLikedItem" -> tr("Because you liked {title}", "title" to baseline)
        "HasDirectorFromRecentlyPlayed", "HasLikedDirector" -> tr("Directed by {names}", "names" to baseline)
        "HasActorFromRecentlyPlayed", "HasLikedActor" -> tr("Starring {name}", "name" to baseline)
        else -> tr("Because you watched {title}", "title" to baseline)
    }
}

/**
 * Converts Jellyfin `/Movies/Recommendations` categories into deduplicated shelves. Missing items and repeats across
 * categories are dropped; empty categories are omitted.
 */
fun movieRecommendationRows(
    recommendations: List<MovieRecommendation>,
    keyPrefix: String = "rec:because",
    maxRows: Int = 2,
    maxItems: Int = 12
): List<HomeRow> {
    if (maxRows <= 0 || maxItems <= 0) return emptyList()
    val seen = mutableSetOf<String>()
    val result = mutableListOf<HomeRow>()
    for (category in recommendations) {
        if (result.size >= maxRows) break
        val items = category.items
            .filterNot { it.isMissing }
            .distinctBy(MediaItem::id)
            .filter { seen.add(it.id) }
            .take(maxItems)
        if (items.isEmpty()) continue
        val key = if (maxRows == 1) keyPrefix else "$keyPrefix:${result.size}"
        result += HomeRow(key, movieRecommendationTitle(category.recommendationType, category.baselineItemName), items)
    }
    return result
}

/** Builds a "Because you watched/liked <Title>" row from a seed item and its `/Similar` candidates. */
fun becauseYouWatchedRow(key: String, seed: MediaItem, similar: List<MediaItem>, liked: Boolean = false, limit: Int = 12): HomeRow? {
    val picked = moreLikeThis(seed, similar, limit = limit)
    if (picked.isEmpty()) return null
    val title = if (liked) {
        tr("Because you liked {title}", "title" to seed.name)
    } else {
        tr("Because you watched {title}", "title" to seed.name)
    }
    return HomeRow(key, title, picked)
}

/**
 * Viewer's top genres from watched, resumed, favorite or next-up titles. Ranks by count across distinct titles,
 * breaking ties by first appearance.
 */
fun topGenresFromHistory(history: List<MediaItem>, limit: Int = 2): List<String> {
    if (limit <= 0) return emptyList()
    val counts = LinkedHashMap<String, Pair<String, Int>>()
    history.filterNot { it.isMissing }.distinctBy(MediaItem::id).forEach { item ->
        item.genres.map(String::trim).filter(String::isNotEmpty).distinctBy(String::lowercase).forEach { genre ->
            val key = genre.lowercase()
            val prev = counts[key]
            counts[key] = (prev?.first ?: genre) to ((prev?.second ?: 0) + 1)
        }
    }
    return counts.values
        .withIndex()
        .sortedWith(compareByDescending<IndexedValue<Pair<String, Int>>> { it.value.second }.thenBy { it.index })
        .take(limit)
        .map { it.value.first }
}

/** Filters candidate picks in a top genre down to genuinely unwatched, non-resumable, available titles. */
fun unwatchedGenrePicks(items: List<MediaItem>, excludeIds: Set<String> = emptySet(), limit: Int = 16): List<MediaItem> = items
    .asSequence()
    .filterNot { it.isMissing || it.isWatched || it.userData.played || it.isResumable || it.id in excludeIds }
    .distinctBy(MediaItem::id)
    .take(limit.coerceAtLeast(0))
    .toList()

/**
 * Series IDs the viewer started and left: derived from Next Up (including older shows) and recently played episodes,
 * excluding any series currently mid-episode in Resume and any series removed from Next Up ([hiddenSeries]).
 */
fun continueSeriesIds(
    nextUp: List<MediaItem>,
    playedEpisodes: List<MediaItem>,
    resume: List<MediaItem>,
    hiddenSeries: Set<String> = emptySet(),
    limit: Int = 20
): List<String> {
    if (limit <= 0) return emptyList()
    val activeResumeSeries = resume.mapNotNull { it.seriesId?.takeIf(String::isNotBlank) }.toSet()
    val excluded = activeResumeSeries + hiddenSeries
    return (nextUp.asSequence() + playedEpisodes.asSequence())
        .filterNot { it.isMissing }
        .mapNotNull { it.seriesId?.takeIf(String::isNotBlank) }
        .filterNot { it in excluded }
        .distinct()
        .take(limit)
        .toList()
}

/**
 * Filters hydrated series for "Continue this series": keeps unfinished available Series not currently in Resume,
 * placing shows with recorded watch progress ahead of zero-progress ones while preserving recency within each tier.
 */
fun continueSeriesItems(series: List<MediaItem>, activeResumeSeriesIds: Set<String> = emptySet(), limit: Int = 16): List<MediaItem> = series
    .filter {
        it.type == "Series" &&
            !it.isMissing &&
            !it.isWatched &&
            it.id !in activeResumeSeriesIds &&
            (it.userData.unplayedItemCount == null || it.userData.unplayedItemCount > 0)
    }
    .distinctBy(MediaItem::id)
    .withIndex()
    .sortedWith(
        compareByDescending<IndexedValue<MediaItem>> { (it.value.userData.playedPercentage ?: 0.0) > 0.0 }
            .thenBy { it.index }
    )
    .take(limit.coerceAtLeast(0))
    .map { it.value }

private fun castRolePriority(type: String?): Int = when (type) {
    "Actor" -> 0
    "Director" -> 1
    "GuestStar" -> 2
    "Writer" -> 3
    else -> 4
}

/** The "Cast you watch" row: people, each one's caption, and the title the hero shows while their face has focus. */
data class TopCast(val people: List<MediaItem>, val captions: Map<String, String>, val heroTitles: Map<String, MediaItem>)

/**
 * Cast of what the viewer watches most, as navigable `Person` items with headshot tags and a short caption map
 * ("3 titles" when credited in multiple watched titles, or "In <Title>" for one). Ranks by distinct watched titles,
 * then whether a headshot image is present, then Actor/Director priority, then first appearance. At most [perTitle]
 * people whose caption names the same one title, so the row spans what the viewer watches instead of one film's cast
 * list. Each person's hero title is the first watched title they appear in.
 */
fun topCastFromHistory(history: List<MediaItem>, limit: Int = 16, perTitle: Int = 2): TopCast {
    if (limit <= 0) return TopCast(emptyList(), emptyMap(), emptyMap())
    data class Acc(
        val id: String,
        val name: String,
        var imageTag: String?,
        var rolePriority: Int,
        val titles: LinkedHashMap<String, MediaItem>,
        val firstOrder: Int
    )
    val byId = LinkedHashMap<String, Acc>()
    var order = 0
    history.filterNot { it.isMissing }.distinctBy(MediaItem::id).forEach { item ->
        val seenInItem = mutableSetOf<String>()
        item.people.forEach { person ->
            val pid = person.id.trim()
            val pname = person.name.trim()
            if (pid.isEmpty() || pname.isEmpty() || !seenInItem.add(pid)) return@forEach
            val prio = castRolePriority(person.type)
            val tag = person.primaryImageTag?.takeIf(String::isNotBlank)
            val existing = byId[pid]
            if (existing == null) {
                byId[pid] = Acc(pid, pname, tag, prio, linkedMapOf(item.name to item), order++)
            } else {
                if (existing.imageTag == null && tag != null) existing.imageTag = tag
                if (prio < existing.rolePriority) existing.rolePriority = prio
                existing.titles.putIfAbsent(item.name, item)
            }
        }
    }
    val perSingleTitle = mutableMapOf<String, Int>()
    val ranked = byId.values
        .sortedWith(
            compareByDescending<Acc> { it.titles.size }
                .thenByDescending { it.imageTag != null }
                .thenBy { it.rolePriority }
                .thenBy { it.firstOrder }
        )
        .filter { acc ->
            if (acc.titles.size > 1) return@filter true
            val title = acc.titles.keys.first()
            val count = perSingleTitle[title] ?: 0
            (count < perTitle.coerceAtLeast(1)).also { if (it) perSingleTitle[title] = count + 1 }
        }
        .take(limit)
    val items = ranked.map { acc ->
        MediaItem(
            id = acc.id,
            name = acc.name,
            type = "Person",
            imageTags = acc.imageTag?.let { mapOf("Primary" to it) }.orEmpty()
        )
    }
    val captions = ranked.associate { acc ->
        acc.id to if (acc.titles.size > 1) {
            trn(acc.titles.size, "{n} title", "{n} titles")
        } else {
            // For translators: under an actor's face, the one title they are in.
            tr("In {title}", "title" to acc.titles.keys.first())
        }
    }
    return TopCast(items, captions, ranked.associate { acc -> acc.id to acc.titles.values.first() })
}

/**
 * Suggestions shown on Search before the viewer types: viewer-scoped server suggestions first, then popular unwatched
 * picks, then Next Up fallback if both are empty. Missing items and duplicate titles are dropped.
 */
fun searchSuggestionItems(
    suggestions: List<MediaItem>,
    popularUnwatched: List<MediaItem>,
    nextUp: List<MediaItem> = emptyList(),
    limit: Int = 16
): List<MediaItem> {
    if (limit <= 0) return emptyList()
    val primary = (suggestions.asSequence() + popularUnwatched.asSequence())
        .filterNot { it.isMissing || it.isWatched }
        .distinctBy(MediaItem::id)
        .distinctBy { it.type to it.name.trim().lowercase() }
        .take(limit)
        .toList()
    if (primary.isNotEmpty()) return primary
    return nextUp.asSequence()
        .filterNot { it.isMissing }
        .distinctBy(MediaItem::id)
        .take(limit)
        .toList()
}

/**
 * Music Recommended: top album IDs ranked by total track play count from the viewer's played songs. Jellyfin stores
 * PlayCount on Audio tracks rather than MusicAlbum, so aggregating played songs gives the listener's true top albums.
 */
fun musicMostPlayedAlbumIds(playedTracks: List<MediaItem>, limit: Int = 16): List<String> {
    if (limit <= 0) return emptyList()
    val totals = LinkedHashMap<String, Int>()
    playedTracks.filter { it.type == "Audio" && !it.isMissing }.distinctBy(MediaItem::id).forEach { track ->
        val albumId = track.albumId?.trim().orEmpty()
        if (albumId.isEmpty()) return@forEach
        val weight = track.userData.playCount.coerceAtLeast(1)
        totals[albumId] = (totals[albumId] ?: 0) + weight
    }
    return totals.entries
        .withIndex()
        .sortedWith(compareByDescending<IndexedValue<Map.Entry<String, Int>>> { it.value.value }.thenBy { it.index })
        .take(limit)
        .map { it.value.key }
}

/**
 * Music Recommended: top artist IDs ranked by total track play count from the viewer's played songs. Uses
 * albumArtists first (falls back to artistItems when albumArtists is absent).
 */
fun musicMostPlayedArtistIds(playedTracks: List<MediaItem>, limit: Int = 16): List<String> {
    if (limit <= 0) return emptyList()
    val totals = LinkedHashMap<String, Int>()
    playedTracks.filter { it.type == "Audio" && !it.isMissing }.distinctBy(MediaItem::id).forEach { track ->
        val credits = track.albumArtists.ifEmpty { track.artistItems }
        val weight = track.userData.playCount.coerceAtLeast(1)
        credits.map { it.id.trim() }.filter(String::isNotEmpty).distinct().forEach { artistId ->
            totals[artistId] = (totals[artistId] ?: 0) + weight
        }
    }
    return totals.entries
        .withIndex()
        .sortedWith(compareByDescending<IndexedValue<Map.Entry<String, Int>>> { it.value.value }.thenBy { it.index })
        .take(limit)
        .map { it.value.key }
}

/** Picks the best seed item for a Music Recommended instant mix: most-played track, else favorite, else recent album. */
fun musicInstantMixSeed(playedTracks: List<MediaItem>, favorites: List<MediaItem>, recentAlbums: List<MediaItem>): MediaItem? =
    playedTracks.firstOrNull { !it.isMissing && it.id.isNotBlank() }
        ?: favorites.firstOrNull { !it.isMissing && it.id.isNotBlank() }
        ?: recentAlbums.firstOrNull { !it.isMissing && it.id.isNotBlank() }
