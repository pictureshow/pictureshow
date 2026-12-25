/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
enum class HomePinKind { COLLECTION, PLAYLIST, FAVORITES, GENRE, STUDIO }

/** Container pins store an id, never a cached title or cached contents. */
@Serializable
data class HomePin(val kind: HomePinKind, val value: String = "") {
    val key: String get() = "pin:${kind.name}:$value"
    fun query(): BrowseQuery = BrowseQuery(
        parentId = if (kind in listOf(HomePinKind.COLLECTION, HomePinKind.PLAYLIST)) value else "",
        recursive = kind !in listOf(HomePinKind.COLLECTION, HomePinKind.PLAYLIST),
        includeItemTypes = if (kind in listOf(HomePinKind.COLLECTION, HomePinKind.PLAYLIST)) null else "Movie,Series",
        limit = 24,
        filters = LibraryFilters(
            favorite = kind == HomePinKind.FAVORITES,
            genre = value.takeIf { kind == HomePinKind.GENRE },
            studio = value.takeIf { kind == HomePinKind.STUDIO }
        )
    )
}

@Serializable
data class LibraryDisplay(
    val sortBy: String = "SortName",
    val descending: Boolean = false,
    val list: Boolean = false,
    /** Wide pictures instead of posters; a list ignores it. */
    val wide: Boolean = false,
    val size: PosterSize = PosterSize.Medium
)

/** How large a library draws its pictures. */
@Serializable
enum class PosterSize { Small, Medium, Large }

@Serializable
data class HomePreferences(
    val order: List<String> = emptyList(),
    val hidden: Set<String> = emptySet(),
    val pins: List<HomePin> = emptyList(),
    /** HOME-12: one "Continue watching" row by default (operator 2026-11-16); Settings turns Next up back into its own row. */
    val mergeWatching: Boolean = true,
    val hiddenSeries: Set<String> = emptySet(),
    val landing: String = "home",
    val libraries: Map<String, LibraryDisplay> = emptyMap(),
    /** HOME-15: optional personal Home rows the viewer enabled in the Home editor (off by default). */
    val optionalRows: Set<String> = emptySet(),
    /** SET-29: which episodes Next up offers. */
    val nextUp: NextUpRule = NextUpRule(),
    /** HOME-32: shows taken out of Continue watching, by series id, with the date each had last been watched by then. */
    val putAway: Map<String, String> = emptyMap()
)

/**
 * SET-29: [days] drops a show nobody has watched for longer than that, null keeps every show; [rewatches] also offers the
 * next episode of a show watched before and started again.
 */
@Serializable
data class NextUpRule(val days: Int? = null, val rewatches: Boolean = false) {
    /** What Jellyfin's Next up is asked for on top of the usual; nothing when both are as they always were. */
    fun parameters(now: Instant): Map<String, String?> = buildMap {
        days?.takeIf { it > 0 }?.let { put("nextUpDateCutoff", (now - it.days).toString()) }
        if (rewatches) put("enableRewatching", "true")
    }

    companion object {
        val DAYS = listOf(null, 30, 90, 180, 365)
    }
}

/** Null waits or preserves an already consumed landing; "home" consumes a safe fallback. */
fun homeLanding(ready: Boolean, applied: Boolean, selection: String, libraryIds: Set<String>): String? {
    if (!ready || applied) return null
    return when {
        selection == "libraries" -> selection
        selection.startsWith("library:") && selection.removePrefix("library:") in libraryIds -> selection
        else -> "home"
    }
}

/** Empty or unavailable saved pins remain removable without redisplaying their saved metadata. */
fun homeEditorPinLabel(pin: HomePin, rows: List<HomeRow>): String =
    rows.firstOrNull { it.key == pin.key && it.items.isNotEmpty() }?.title ?: when (pin.kind) {
        HomePinKind.COLLECTION -> tr("Pinned collection")
        HomePinKind.PLAYLIST -> tr("Pinned playlist")
        HomePinKind.FAVORITES -> tr("Pinned favorites")
        HomePinKind.GENRE -> tr("Pinned genre")
        HomePinKind.STUDIO -> tr("Pinned studio")
    }

/** Unknown fields and other clients' custom values survive every save. */
/**
 * HOME-32: beside the layout, not in it. An app that doesn't know these shows (an older one, another platform's) writes the
 * whole layout back without them, and leaves a key it doesn't know alone.
 */
private const val PUT_AWAY_KEY = "pictureshow.putAway.v1"

fun homePreferencesDocument(before: JsonObject, preferences: HomePreferences): JsonObject {
    val custom = (before["CustomPrefs"] as? JsonObject).orEmpty()
    val layout = mapOf("pictureshow.home.v1" to JsonPrimitive(Json.encodeToString(preferences.copy(putAway = emptyMap()))))
    val shows = if (preferences.putAway.isEmpty() && PUT_AWAY_KEY !in custom) {
        emptyMap()
    } else {
        mapOf(PUT_AWAY_KEY to JsonPrimitive(Json.encodeToString(preferences.putAway)))
    }
    return JsonObject(
        before + mapOf(
            "CustomPrefs" to JsonObject(custom + layout + shows),
            "Client" to JsonPrimitive("pictureshow")
        )
    )
}

fun readHomePreferences(document: JsonObject): HomePreferences? = try {
    val value = document["CustomPrefs"]?.jsonObject?.get("pictureshow.home.v1")?.jsonPrimitive?.contentOrNull
    val putAway = document["CustomPrefs"]?.jsonObject?.get(PUT_AWAY_KEY)?.jsonPrimitive?.contentOrNull
    value?.let { Json { ignoreUnknownKeys = true }.decodeFromString<HomePreferences>(it) }?.let { home ->
        // An unreadable list only brings shows back; it doesn't cost the viewer their layout.
        val shows = putAway?.let { runCatching { Json.decodeFromString<Map<String, String>>(it) }.getOrNull() }
        if (shows == null) home else home.copy(putAway = shows)
    }
} catch (_: IllegalArgumentException) {
    null
}

/**
 * Optional evidence fetched after Home is shown. An incomplete read leaves the active resume in place.
 * [showWatched] is read before the row is first shown instead (HOME-12): for a next episode's id, when its show was last
 * watched, so the row can place it among what's in progress.
 */
@Serializable
data class HomeWatchingEvidence(
    val series: List<MediaItem> = emptyList(),
    val history: List<MediaItem> = emptyList(),
    val showWatched: Map<String, String> = emptyMap()
)

private fun MediaItem.homeSeriesId(): String? = seriesId?.takeIf { (type == "Episode" || type.isBlank()) && it.isNotBlank() }

private fun MediaItem.activity(): Instant? = userData.lastPlayedDate?.let { runCatching { Instant.parse(it.trim()) }.getOrNull() }

private val seriesProviders = listOf("tvdb", "imdb", "tmdb")
private val imdbSeriesId = Regex("tt[0-9]+")
private val numericSeriesId = Regex("[1-9][0-9]*")

private fun seriesAliases(items: List<MediaItem>): Map<String, String> {
    val series = items.filter { it.type == "Series" }.associate { item ->
        item.id to item.providerIds.mapKeys { it.key.lowercase() }.filter { (provider, value) ->
            when (provider) {
                "imdb" -> imdbSeriesId.matches(value)
                "tvdb", "tmdb" -> numericSeriesId.matches(value)
                else -> false
            }
        }
    }
    return buildMap {
        for (provider in seriesProviders) {
            val groups = series.entries.filter { it.key !in this && provider in it.value }.groupBy { it.value.getValue(provider) }
            for ((id, group) in groups) {
                if (group.size < 2 || seriesProviders.any { key -> group.mapNotNull { it.value[key] }.distinct().size > 1 }) continue
                group.forEach { put(it.key, "$provider:$id") }
            }
        }
    }
}

private fun MediaItem.predecessor(history: List<MediaItem>): MediaItem? {
    val season = parentIndexNumber?.takeIf { it > 0 } ?: return null
    val previous = indexNumber?.takeIf { it > 1 }?.minus(1) ?: return null
    return history.singleOrNull {
        it.homeSeriesId() == homeSeriesId() &&
            it.parentIndexNumber == season &&
            (it.indexNumberEnd ?: it.indexNumber) == previous &&
            it.userData.played &&
            !it.isResumable
    }
}

private fun nextSupersedesResume(resume: MediaItem, next: MediaItem, history: List<MediaItem>): Boolean {
    if (resume.id == next.id) return false
    val resumeDate = resume.activity() ?: return false
    val activity = if (next.isResumable) next else next.predecessor(history) ?: return false
    if (activity.id == resume.id) return false
    // Copies of the same episode can have different item IDs. An unstarted suggestion must never replace that resume.
    if (!next.isResumable &&
        activity.parentIndexNumber == resume.parentIndexNumber &&
        activity.indexNumber == resume.indexNumber
    ) {
        return false
    }
    return activity.activity()?.let { it > resumeDate } == true
}

/** Reads only evidence that can affect a collision. Call after publishing the first Home rows. */
suspend fun readHomeWatchingEvidence(
    rows: List<HomeRow>,
    preferences: HomePreferences,
    read: suspend (BrowseQuery) -> List<MediaItem>
): HomeWatchingEvidence {
    if (!preferences.mergeWatching || !isHomeRowVisible("watching", preferences)) return HomeWatchingEvidence()
    val resumes = rows.firstOrNull { it.key == "resume" }?.items.orEmpty()
    val next = rows.firstOrNull { it.key == "nextup" }?.items.orEmpty().filterNot { it.seriesId in preferences.hiddenSeries }
    val watching = resumes + next
    // Names only select lookups. A common provider ID on the returned series records establishes identity.
    val possibleCopies = watching.filter { it.homeSeriesId() != null && !it.seriesName.isNullOrBlank() }
        .groupBy { it.seriesName?.trim()?.lowercase() }.values
        .flatMap { group -> group.mapNotNull(MediaItem::homeSeriesId).distinct().takeIf { it.size > 1 }.orEmpty() }
        .distinct().take(24)
    val candidates = next.filter { !it.isResumable && (it.parentIndexNumber ?: 0) > 0 && (it.indexNumber ?: 0) > 1 }
    return coroutineScope {
        val metadata = if (possibleCopies.isEmpty()) {
            emptyList()
        } else {
            withTimeoutOrNull(850) {
                read(BrowseQuery("", ids = possibleCopies, limit = possibleCopies.size, fields = "ProviderIds"))
            }.orEmpty()
        }
        val aliases = seriesAliases(metadata)
        val resumeKeys = resumes.filter { it.activity() != null }.mapNotNull {
            it.homeSeriesId()?.let { id -> aliases[id] ?: id }
        }.toSet()
        val historyIds = candidates.filter { item ->
            item.homeSeriesId()?.let { aliases[it] ?: it } in resumeKeys &&
                resumes.none { it.id == item.id }
        }.mapNotNull(MediaItem::homeSeriesId).distinct().take(4)
        val history = historyIds.map { id ->
            async {
                withTimeoutOrNull(850) {
                    read(BrowseQuery(id, "Episode", recursive = true, sortBy = "DatePlayed", descending = true, limit = 12, fields = ""))
                }.orEmpty()
            }
        }.awaitAll().flatten()
        HomeWatchingEvidence(metadata, history)
    }
}

private fun latestBySeries(items: List<MediaItem>, preferResumable: Boolean = false, key: (MediaItem) -> String?): List<MediaItem> {
    val winners = mutableMapOf<String, Int>()
    val dates = items.map(MediaItem::activity)
    items.forEachIndexed { index, item ->
        val series = key(item) ?: return@forEachIndexed
        val winner = winners[series]
        val wins = when {
            winner == null -> true
            preferResumable && item.isResumable != items[winner].isResumable -> item.isResumable
            else -> dates[index]?.let { date -> dates[winner]?.let { date > it } } == true
        }
        if (wins) winners[series] = index
    }
    return items.filterIndexed { index, item -> key(item)?.let { winners[it] == index } ?: true }
}

/**
 * Each joining item goes in front of the first item last watched before it; an undated one goes last. What is already
 * in the row keeps its order, so a missing date never demotes anything (the server's order stands).
 */
private fun mergeByActivity(
    row: List<MediaItem>,
    joining: List<MediaItem>,
    date: (MediaItem) -> Instant? = MediaItem::activity
): List<MediaItem> {
    val dates = (row + joining).associate { it.id to date(it) }
    val (dated, undated) = joining.partition { dates[it.id] != null }
    return row.toMutableList().apply {
        dated.forEach { item ->
            val at = dates[item.id] ?: return@forEach
            val older = indexOfFirst { current -> dates[current.id]?.let { it < at } == true }
            add(if (older < 0) size else older, item)
        }
        addAll(undated)
    }
}

/**
 * HOME-12 (operator menu 2026-12-17, "Last watched first"): an unstarted next episode is dated by when its show was
 * last watched, since Jellyfin gives it no date of its own. Its own date counts too, if it has a later one.
 */
private fun MediaItem.nextActivity(evidence: HomeWatchingEvidence): Instant? = listOfNotNull(
    activity(),
    evidence.showWatched[id]?.let { runCatching { Instant.parse(it.trim()) }.getOrNull() }
).maxOrNull()

/**
 * HOME-12: when the viewer last watched the show of each unstarted next episode in [next], keyed by that episode's id;
 * blank when the show has no such date, so nobody asks or waits for it again. One small read per show (its most
 * recently played episode), all at once. A show whose read fails ([read] gives null) or outlasts [timeoutMs] is left
 * out. Without a date an episode keeps its place after the dated ones.
 */
suspend fun readShowsLastWatched(
    next: List<MediaItem>,
    timeoutMs: Long = 1_200,
    read: suspend (BrowseQuery) -> List<MediaItem>?
): Map<String, String> = coroutineScope {
    // One read per show: the same show can appear twice (copies in two libraries), and each copy takes its date.
    val shows = next.filter { !it.isResumable && it.homeSeriesId() != null }.distinctBy { it.id }
        .groupBy { it.homeSeriesId().orEmpty() }.entries.take(24)
    shows.map { (series, episodes) ->
        async {
            val newest = BrowseQuery(
                series,
                "Episode",
                recursive = true,
                sortBy = "DatePlayed",
                descending = true,
                limit = 1,
                fields = ""
            )
            withTimeoutOrNull(timeoutMs) { read(newest) }?.let { answer ->
                val date = answer.firstOrNull()?.userData?.lastPlayedDate?.trim().orEmpty()
                episodes.map { it.id to date }
            }
        }
    }.awaitAll().filterNotNull().flatten().toMap()
}

/**
 * HOME-32: a show taken out of Continue watching stays out, its next episode and its other started episodes included, until
 * something of it is watched after that. Both dates are the server's, so no clock of ours can bring it back or lose it.
 */
private fun MediaItem.isPutAway(preferences: HomePreferences, evidence: HomeWatchingEvidence): Boolean {
    val since = preferences.putAway[homeSeriesId() ?: return false] ?: return false
    val watched = (if (isResumable) activity() else nextActivity(evidence)) ?: return true
    return runCatching { Instant.parse(since.trim()) }.getOrNull()?.let { watched <= it } == true
}

/** The put-away shows something has been watched of since, which Home then forgets. */
fun showsWatchedAgain(rows: List<HomeRow>, preferences: HomePreferences, evidence: HomeWatchingEvidence): Set<String> =
    rows.filter { it.key == "resume" || it.key == "nextup" }.flatMap { it.items }
        .filterNot { it.isPutAway(preferences, evidence) }.mapNotNull { it.homeSeriesId() }.filter { it in preferences.putAway }.toSet()

/** What "Remove from Continue watching" writes (HOME-32). Neither part touches played, the play count or the favorite. */
@Serializable
data class WatchingRemoval(
    /** The new resume point, or null when the title hadn't been started (a next episode). */
    val positionTicks: Long? = null,
    /** The show that stays out, and when it was last watched. */
    val seriesId: String? = null,
    val lastWatched: String? = null
)

/** [showLastWatched] is the date of the show's most recently played episode; blank when it has none. */
fun watchingRemoval(item: MediaItem, showLastWatched: String? = null): WatchingRemoval {
    val series = item.homeSeriesId()
    val newest = listOfNotNull(item.userData.lastPlayedDate, showLastWatched).map(String::trim)
        .mapNotNull { text -> runCatching { Instant.parse(text) }.getOrNull()?.let { it to text } }.maxByOrNull { it.first }?.second
    return WatchingRemoval(0L.takeIf { item.isResumable }, series, newest.orEmpty().takeIf { series != null })
}

/**
 * HOME-32: whether a title was finished between being taken out ([before]) and [now]: it is watched, and newly so. Checked on
 * Jellyfin 12 (2026-12-23): our own write of the place moves none of the three, marking it watched sets only the mark, and a start
 * moves the date and the count but not the mark. So one stopped in its first moments isn't finished; one that was watched
 * before it was taken out looks the same after that as after a whole viewing, and counts as finished.
 */
fun watchedSince(before: ItemUserData, now: ItemUserData): Boolean {
    fun date(data: ItemUserData) = data.lastPlayedDate?.let { text -> runCatching { Instant.parse(text.trim()) }.getOrNull() }
    val then = date(before)
    val latest = date(now)
    return now.played &&
        (!before.played || now.playCount > before.playCount || (latest != null && (then == null || latest > then)))
}

/** Most recent evidenced activity per series wins; hiding Next Up never removes a Resume entry or marks it played. */
fun customizedHome(
    rows: List<HomeRow>,
    preferences: HomePreferences,
    evidence: HomeWatchingEvidence = HomeWatchingEvidence()
): List<HomeRow> {
    val resume = rows.firstOrNull { it.key == "resume" }?.items.orEmpty().filterNot { it.isPutAway(preferences, evidence) }
    val next = rows.firstOrNull { it.key == "nextup" }?.items.orEmpty()
        .filterNot { it.seriesId in preferences.hiddenSeries || it.isPutAway(preferences, evidence) }
    val prepared = if (preferences.mergeWatching) {
        val aliases = seriesAliases(evidence.series)
        fun seriesKey(item: MediaItem) = item.homeSeriesId()?.let { aliases[it] ?: it }
        val nextPerSeries = latestBySeries(next, preferResumable = true, key = ::seriesKey)
        val nextBySeries = nextPerSeries.mapNotNull { item -> seriesKey(item)?.let { it to item } }.toMap()
        val activeResume = latestBySeries(resume, key = ::seriesKey).filterNot { resumed ->
            val upcoming = seriesKey(resumed)?.let(nextBySeries::get)
            upcoming != null && nextSupersedesResume(resumed, upcoming, evidence.history)
        }
        val resumedSeries = activeResume.mapNotNull(::seriesKey).toSet()
        val resumedIds = activeResume.map(MediaItem::id).toSet()
        val candidates = nextPerSeries.filterNot { seriesKey(it) in resumedSeries || it.id in resumedIds }
        val (resumable, upcoming) = candidates.partition(MediaItem::isResumable)
        val upcomingIds = upcoming.map(MediaItem::id).toSet()
        val combined = mergeByActivity(mergeByActivity(activeResume, resumable), upcoming) { item ->
            if (item.id in upcomingIds) item.nextActivity(evidence) else item.activity()
        }.distinctBy { it.id }
        val captions = upcoming.associate { it.id to nextCaption(it) }
        listOf(HomeRow("watching", tr("Continue watching"), combined, wide = true, captions = captions)) +
            rows.filterNot { it.key in listOf("resume", "nextup") }
    } else {
        rows.map {
            when (it.key) {
                "nextup" -> it.copy(items = next)
                "resume" -> it.copy(items = resume)
                else -> it
            }
        }
    }
    return prepared.filter { isHomeRowVisible(it.key, preferences) && it.items.isNotEmpty() }
        .sortedWith(compareBy({ homeRowSlot(it.key, preferences.order).first }, { homeRowSlot(it.key, preferences.order).second }))
}

/**
 * HOME-03 where the two rows stand apart (a library's Recommended page): [next] without the shows [resume] already holds an
 * episode of. As on Home, a show whose resume is older than a later episode the viewer has started keeps that episode.
 */
fun nextUpBesideResume(resume: List<MediaItem>, next: List<MediaItem>): List<MediaItem> {
    val resumed = latestBySeries(resume, key = MediaItem::homeSeriesId).associateBy(MediaItem::homeSeriesId)
    val ids = resume.map(MediaItem::id).toSet()
    return next.filterNot { item ->
        item.id in ids || item.homeSeriesId()?.let(resumed::get)?.let { !nextSupersedesResume(it, item, emptyList()) } == true
    }
}

/**
 * HOME-14: the rows Home shows while some of its reads are still out. Every row is read on its own; [rows] lists them
 * all in source order, with a stand-in (any items) for each key in [pending]. A row shows once it and every row
 * placed above it have answered, so the first screen paints as soon as its top rows arrive and nothing already on
 * screen is pushed down by a slower row landing above it. A hidden row never holds the rows below it back.
 * With nothing pending this is [customizedHome].
 */
fun homeRowsSoFar(
    rows: List<HomeRow>,
    pending: Set<String>,
    preferences: HomePreferences,
    evidence: HomeWatchingEvidence = HomeWatchingEvidence()
): List<HomeRow> {
    val shown = customizedHome(rows.filter { it.key !in pending }, preferences, evidence)
    if (pending.isEmpty()) return shown
    fun shownAs(key: String) = if (preferences.mergeWatching && key in listOf("resume", "nextup")) "watching" else key
    // customizedHome puts the combined row first and otherwise keeps source order among rows with the same slot.
    val sourceOrder = rows.map { shownAs(it.key) }.distinct().let { keys ->
        if ("watching" in keys && preferences.mergeWatching) listOf("watching") + keys.filter { it != "watching" } else keys
    }
    val placement = compareBy<String>(
        { homeRowSlot(it, preferences.order).first },
        { homeRowSlot(it, preferences.order).second },
        { sourceOrder.indexOf(it) }
    )
    val first = pending.map(::shownAs).filter { isHomeRowVisible(it, preferences) }.minWithOrNull(placement) ?: return shown
    return shown.filter { placement.compare(it.key, first) < 0 }
}

/**
 * Where a row sits in the saved order. A layout saved in one watching mode lacks the other mode's rows, so turning
 * Combine off puts Continue watching then Next up where the combined row was, and turning it on puts the combined
 * row where the first of them was, instead of below every Latest row. Unknown rows keep their order at the end.
 */
internal fun homeRowSlot(key: String, order: List<String>): Pair<Int, Int> {
    val saved = order.distinct()
    fun at(k: String) = saved.indexOf(k).takeIf { it >= 0 }
    at(key)?.let { return it to 0 }
    val borrowed = when (key) {
        "resume" -> at("watching")?.let { it to 0 }
        "nextup" -> at("watching")?.let { it to 1 }
        "watching" -> listOfNotNull(at("resume"), at("nextup")).minOrNull()?.let { it to 0 }
        else -> null
    }
    return borrowed ?: (Int.MAX_VALUE to 0)
}

@Serializable
enum class VideoResolution(val minWidth: Int?, val maxWidth: Int?) {
    ANY(null, null),
    SD(null, 719),
    HD(720, 1919),
    FULL_HD(1920, 3839),
    UHD(3840, null);

    val label: String
        get() = when (this) {
            ANY -> tr("Any resolution")
            SD -> tr("SD (up to 719 px wide)")
            HD -> tr("HD (720–1919 px wide)")
            FULL_HD -> tr("Full HD (1920–3839 px wide)")
            UHD -> tr("4K and above (3840+ px wide)")
        }
}

/** Different facets intersect. A facet has a single selected value; blank means no constraint. */
@Serializable
data class LibraryFilters(
    val genre: String? = null,
    val year: Int? = null,
    val officialRating: String? = null,
    val unwatched: Boolean = false,
    val favorite: Boolean = false,
    val resolution: VideoResolution = VideoResolution.ANY,
    val personId: String? = null,
    val studio: String? = null,
    val personName: String? = null,
    val inProgress: Boolean = false,
    val watched: Boolean = false,
    val tag: String? = null,
    val audio: FilterLanguage? = null,
    val subtitles: FilterLanguage? = null,
    val hasSubtitles: Boolean = false,
    val hasTrailer: Boolean = false,
    val hasExtras: Boolean = false,
    val status: SeriesStatus? = null,
    val videoType: String? = null
) {
    val active: Boolean get() = constraintKeys().isNotEmpty()

    /**
     * BROWSE-06: the query for these choices. A [shows] library asks about picture quality differently: a show has no
     * width of its own, so the server is asked whether it holds HD or 4K episodes.
     */
    fun parameters(shows: Boolean = false): Map<String, String?> = widthParameters(shows) + mapOf(
        "genres" to genre?.takeIf { it.isNotBlank() },
        "years" to year?.toString(),
        "officialRatings" to officialRating?.takeIf { it.isNotBlank() },
        "isPlayed" to if (watched) "true" else "false".takeIf { unwatched },
        "filters" to "IsResumable".takeIf { inProgress },
        "isFavorite" to "true".takeIf { favorite },
        "tags" to tag?.takeIf { it.isNotBlank() },
        "audioLanguages" to audio?.codes?.joinToString(","),
        "subtitleLanguages" to subtitles?.codes?.joinToString(","),
        "hasSubtitles" to "true".takeIf { hasSubtitles },
        "hasTrailer" to "true".takeIf { hasTrailer },
        "hasSpecialFeature" to "true".takeIf { hasExtras },
        "seriesStatus" to status?.name,
        "videoTypes" to videoType,
        "personIds" to personId?.takeIf { it.isNotBlank() },
        "studios" to studio?.takeIf { it.isNotBlank() }
    )

    private fun widthParameters(shows: Boolean): Map<String, String?> = when {
        !shows -> mapOf("minWidth" to resolution.minWidth?.toString(), "maxWidth" to resolution.maxWidth?.toString())
        resolution == VideoResolution.ANY -> emptyMap()
        resolution == VideoResolution.UHD -> mapOf("is4K" to "true")
        else -> mapOf("isHd" to (resolution != VideoResolution.SD).toString())
    }
}

/** A title is one of these at a time, so choosing one lets go of the others. */
fun LibraryFilters.withWatchState(key: String, on: Boolean): LibraryFilters = copy(
    unwatched = on && key == "unwatched",
    inProgress = on && key == "in-progress",
    watched = on && key == "watched"
)

/** Whether a show is still being made, by the server's own names. */
@Serializable
enum class SeriesStatus { Continuing, Ended }

/** One language as a viewer knows it, with every code this library's files spell it by ("en" and "eng"). */
@Serializable
data class FilterLanguage(val name: String, val codes: List<String>)

@Serializable
data class LanguageFacet(
    @kotlinx.serialization.SerialName("Name") val name: String = "",
    @kotlinx.serialization.SerialName("Value") val value: String = ""
)

/** One choice per language, by name; [label] names a code, else the server's own words without the code after them. */
fun filterLanguages(facets: List<LanguageFacet>, label: (String) -> String?): List<FilterLanguage> = facets
    .filter { it.value.isNotBlank() }
    .groupBy { label(it.value)?.takeIf(String::isNotBlank) ?: it.name.substringBeforeLast(" (").ifBlank { it.value } }
    .map { (name, spelled) -> FilterLanguage(name, spelled.map(LanguageFacet::value).distinct()) }
    .sortedBy { it.name.lowercase() }

/** The languages of a library's sound and subtitles; a server that can't say sends none and the choices stay away. */
@Serializable
data class LibraryLanguages(
    @kotlinx.serialization.SerialName("AudioLanguages") val audio: List<LanguageFacet> = emptyList(),
    @kotlinx.serialization.SerialName("SubtitleLanguages") val subtitles: List<LanguageFacet> = emptyList()
)

@Serializable
data class LibraryFacets(
    @kotlinx.serialization.SerialName("Genres") val genres: List<String> = emptyList(),
    @kotlinx.serialization.SerialName("Years") val years: List<Int> = emptyList(),
    @kotlinx.serialization.SerialName("OfficialRatings") val ratings: List<String> = emptyList(),
    @kotlinx.serialization.SerialName("Tags") val tags: List<String> = emptyList()
)

/** User configuration exclusions affect only their respective rows, never the separate library route. */
fun configuredHome(
    libraries: List<MediaItem>,
    resume: List<MediaItem>,
    next: List<MediaItem>,
    latest: Map<String, List<MediaItem>>,
    configuration: JsonObject?
): List<HomeRow> {
    fun excluded(key: String): Set<String> = (configuration?.get(key) as? kotlinx.serialization.json.JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.content }?.toSet().orEmpty()
    val hidePlayed = (configuration?.get("HidePlayedInLatest") as? JsonPrimitive)?.content == "true"
    return assembleHome(
        libraries,
        resume,
        next,
        latest.filterKeys { it !in excluded("LatestItemsExcludes") }.mapValues { (_, items) ->
            items.filterNot { hidePlayed && it.userData.played }
        }
    ).map { row -> if (row.library) row.copy(items = row.items.filterNot { it.id in excluded("MyMediaExcludes") }) else row }
}

/**
 * The server saved a resume point. Jellyfin's own Resume list uses the same test, a rewatch of a played item included;
 * HOME-12 keeps such an item a resume card.
 */
val MediaItem.isResumable: Boolean get() = userData.playbackPositionTicks > 0

/**
 * A next episode in the merged row says so, "Next · S1 E2", so it isn't mistaken for one already started (HOME-12). A dated
 * episode names its air date ("Next · Dec 22, 2010") and one with neither says "Next" alone ([episodeMarker]).
 */
fun nextCaption(item: MediaItem): String = listOfNotNull(
    // For translators: on the card of the episode that comes next: "Next · S1 E2".
    trIn("next episode", "Next"),
    episodeMarker(item).takeIf { item.type == "Episode" }
).joinToString(" · ")

private fun homeTitleKey(text: String?) = (text ?: "").trim().replace(Regex("\\s+"), " ").lowercase()

/**
 * HOME-13: ids of Home cards whose title is also on Home from another library, so the card names its library (two
 * copies of a show in "Shows" and "Open Series", or a 4K and a 1080p library). An episode compares its series: two
 * series ids under one series name. Anything else compares type, name and year across different ids.
 */
fun homeDuplicateIds(rows: List<HomeRow>): Set<String> {
    val items = rows.filterNot { it.library }.flatMap { it.items }.distinctBy { it.id }
    val episodes = items.filter { it.type == "Episode" && it.seriesId != null && homeTitleKey(it.seriesName).isNotEmpty() }
        .groupBy { homeTitleKey(it.seriesName) }
        .values.filter { group -> group.mapNotNull { it.seriesId }.distinct().size > 1 }.flatten()
    val titles = items.filter { it.type != "Episode" && homeTitleKey(it.name).isNotEmpty() }
        .groupBy { Triple(it.type, homeTitleKey(it.name), it.productionYear) }
        .values.filter { group -> group.map { it.id }.distinct().size > 1 }.flatten()
    return (episodes + titles).map { it.id }.toSet()
}

/** Rows of titles the viewer has started: Home's Continue watching, alone or with Next up in it, and a library's. */
private val STARTED_ROWS = setOf("watching", "resume", "rec:resume")

/**
 * HOME-33: the words that stand under a card in place of its own: the row's [caption] ("Next · S1 E2"), else, in a row of
 * started titles, what is left of a film ("1h 51m left"). An episode keeps its code: with the time as well, a phone would
 * cut it off. Executed by `home-browse.json` (`home-card-caption`).
 */
fun homeCardCaption(row: String, item: MediaItem, caption: String?): String? = caption
    ?: detailPillTimeLeft(item)?.takeIf { row in STARTED_ROWS && item.type in setOf("Movie", "Video", "MusicVideo") }

/**
 * The line under a Home card's title. An episode reads "S1 E2 · Series · Library", its library only when
 * [homeDuplicateIds] flagged it and the caption standing in for "S1 E2" in the merged row ("Next · S1 E2").
 * A dated episode shows its air date in place of the code, and one with neither shows no stand-in word ([episodeMarker]).
 * Anything else names only its library, or nothing.
 */
fun homeCardSubtitle(item: MediaItem, caption: String?, library: String?): String? = if (item.type == "Episode") {
    listOfNotNull(caption ?: episodeMarker(item), item.seriesName?.takeIf(String::isNotBlank), library).joinToString(" · ")
        .ifEmpty { null }
} else {
    listOfNotNull(caption, library).joinToString(" · ").takeIf(String::isNotEmpty)
}
