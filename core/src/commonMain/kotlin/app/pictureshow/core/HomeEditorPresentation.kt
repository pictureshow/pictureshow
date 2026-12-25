/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

/** The visible row state complements the eye icon and reader description on every platform. */
fun homeRowEditHint(shown: Boolean, moving: Boolean, tv: Boolean): String? = buildList {
    if (!shown) add(tr("Hidden"))
    if (moving) add(if (tv) tr("Moving · Up/Down · OK to drop") else tr("Moving · Release to drop"))
}.joinToString(" · ").ifBlank { null }

/** The editor presents only rows that can actually appear in the current watching mode. */
fun editableHomeKeys(keys: List<String>, preferences: HomePreferences): List<String> {
    val inactive = if (preferences.mergeWatching) setOf("resume", "nextup") else setOf("watching")
    // The same slots Home sorts by, so after Combine is switched the editor lists the rows where Home shows them, and
    // a move saves that order rather than dropping Continue watching and Next up below every Latest row.
    return keys.distinct().filterNot { it in inactive }
        .sortedWith(compareBy({ homeRowSlot(it, preferences.order).first }, { homeRowSlot(it, preferences.order).second }))
}

/** Reorder the visible rows while retaining dormant mode rows in the saved order. */
fun moveHomeRow(order: List<String>, visible: List<String>, key: String, delta: Int): List<String> {
    val active = visible.distinct().toMutableList()
    val from = active.indexOf(key)
    if (from < 0) return order
    val to = (from + delta).coerceIn(active.indices)
    if (from == to) return order
    active.add(to, active.removeAt(from))
    val complete = (order + visible).distinct()
    val moved = active.iterator()
    return complete.map { if (it in visible) moved.next() else it }
}

/** Each independent constraint counts once, including a width range's two wire parameters. */
fun LibraryFilters.constraintKeys(): List<String> = buildList {
    if (!genre.isNullOrBlank()) add("genre")
    if (year != null) add("year")
    if (!officialRating.isNullOrBlank()) add("rating")
    if (unwatched) add("unwatched")
    if (inProgress) add("in-progress")
    if (watched) add("watched")
    if (favorite) add("favorite")
    if (resolution != VideoResolution.ANY) add("resolution")
    if (!personId.isNullOrBlank()) add("person")
    if (!studio.isNullOrBlank()) add("studio")
    if (!tag.isNullOrBlank()) add("tag")
    if (audio != null) add("audio")
    if (subtitles != null) add("subtitles")
    if (hasSubtitles) add("has-subtitles")
    if (hasTrailer) add("has-trailer")
    if (hasExtras) add("has-extras")
    if (videoType != null) add("disc")
    if (status != null) add("status")
}

fun LibraryFilters.withoutConstraint(key: String): LibraryFilters = when (key) {
    "genre" -> copy(genre = null)
    "year" -> copy(year = null)
    "rating" -> copy(officialRating = null)
    "unwatched" -> copy(unwatched = false)
    "favorite" -> copy(favorite = false)
    "resolution" -> copy(resolution = VideoResolution.ANY)
    "person" -> copy(personId = null, personName = null)
    "studio" -> copy(studio = null)
    "in-progress" -> copy(inProgress = false)
    "watched" -> copy(watched = false)
    "tag" -> copy(tag = null)
    "audio" -> copy(audio = null)
    "subtitles" -> copy(subtitles = null)
    "has-subtitles" -> copy(hasSubtitles = false)
    "has-trailer" -> copy(hasTrailer = false)
    "has-extras" -> copy(hasExtras = false)
    "disc" -> copy(videoType = null)
    "status" -> copy(status = null)
    else -> this
}

fun filteredEmptyLabel(collectionType: String?): String = when (collectionType) {
    "movies" -> tr("No movies match these filters")
    "tvshows" -> tr("No shows match these filters")
    "music" -> tr("No music matches these filters")
    else -> tr("No titles match these filters")
}

/** Already authorized current choices are visible on the first unsearched page only. */
fun namedPickerChoices(current: List<MediaItem>, page: List<MediaItem>, term: String, offset: Int): List<MediaItem> =
    (if (term.isBlank() && offset == 0) current + page else page).distinctBy(MediaItem::id)

/** One returned removed series can be restored by its switch; bulk restore also reaches absent series. */
fun offerRestoreAllSeries(hidden: Set<String>, available: Set<String>): Boolean = hidden.size > 1 || hidden.any { it !in available }

fun nextUpSeriesHint(shown: Boolean): String = if (shown) tr("Shown in Next up") else tr("Removed from Next up")

fun homePinPickerSupport(pinned: Boolean, count: Int?): String? =
    listOfNotNull(if (pinned) tr("On your home") else null, count?.let { titleCountLabel(it) }).joinToString(" · ").ifBlank { null }

/** A confirmed home reset keeps the library display choices, and doesn't bring back what was taken out of Continue watching. */
fun resetHomeLayout(preferences: HomePreferences, confirmed: Boolean): HomePreferences =
    if (confirmed) HomePreferences(libraries = preferences.libraries, putAway = preferences.putAway) else preferences

fun titleCountLabel(count: Int, exact: Boolean = true): String =
    if (exact) trn(count, "{n} title", "{n} titles") else trn(count, "{n}+ titles", "{n}+ titles")

fun VideoResolution.summary(): String = when (this) {
    // For translators: any picture resolution.
    VideoResolution.ANY -> trIn("resolution", "Any")
    VideoResolution.SD -> "SD"
    VideoResolution.HD -> "HD"
    VideoResolution.FULL_HD -> tr("Full HD")
    VideoResolution.UHD -> tr("4K and above")
}

/** A missing selected person never removes the remaining focus escape routes. */
fun namedPickerFocusTarget(hasChoices: Boolean, hasAny: Boolean, hasSelection: Boolean, editing: Boolean = false): String = when {
    editing -> "search-field"
    !hasChoices && !hasAny -> "search"
    hasAny && (!hasSelection || !hasChoices) -> "any"
    else -> "choice"
}

/** Announce the direction once; visual arrows remain decorative. */
fun sortDirectionLabel(descending: Boolean): String = if (descending) tr("Descending") else tr("Ascending")

/** Initial preferences must resolve before an editor can expose or mutate a default layout. */
fun canOpenHomeEditor(preferencesReady: Boolean): Boolean = preferencesReady

/** Commands have no selection state; unselected radio choices still have one. */
fun hasControlSelection(selected: Boolean?): Boolean = selected != null

/** Viewer-facing chips carry values; display-only names never affect server constraints. */
fun LibraryFilters.constraintLabel(key: String): String = when (key) {
    "genre" -> genre ?: tr("Genre")
    "year" -> year?.toString() ?: tr("Year")
    "rating" -> officialRating?.let { tr("Rated {rating}", "rating" to it) } ?: tr("Rating")
    // For translators: a filter: titles not watched yet.
    "unwatched" -> tr("Unwatched")
    "favorite" -> tr("Favorites")
    "resolution" -> resolution.summary()
    "person" -> personName?.takeIf { !personId.isNullOrBlank() && it.isNotBlank() } ?: tr("Selected person")
    "studio" -> studio ?: tr("Studio")
    "in-progress" -> tr("In progress")
    "watched" -> tr("Watched")
    "tag" -> tag ?: tr("Tag")
    "audio" -> tr("{language} audio", "language" to audio?.name)
    "subtitles" -> tr("{language} subtitles", "language" to subtitles?.name)
    "has-subtitles" -> tr("Has subtitles")
    "has-trailer" -> tr("Has a trailer")
    "has-extras" -> tr("Has extras")
    "disc" -> videoType.orEmpty()
    // For translators: whether a show is over or new episodes still come.
    "status" -> if (status == SeriesStatus.Ended) tr("Ended") else tr("Still running")
    // For translators: the name of a filter on a library.
    else -> tr("Filter")
}

/** Touch only interrupts for an actionable failure; TV progress has a compact reserved line. */
fun homeSavePresentation(tv: Boolean, saving: Boolean, retryable: Boolean, hasMessage: Boolean): String = when {
    saving -> if (tv) "progress" else "none"
    retryable && hasMessage -> "failure"
    else -> "none"
}

/** Retry only on an explicit editor opening, after this viewer's preferences have loaded. */
fun retryHomeSaveOnOpen(ready: Boolean, retryable: Boolean, saving: Boolean): Boolean = ready && retryable && !saving
